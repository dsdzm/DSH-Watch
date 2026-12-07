package com.dshwatch.net.backend

import com.dshwatch.core.Logx
import com.dshwatch.domain.model.ChatTurn
import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.ReasoningEffort
import com.dshwatch.domain.model.TokenUsage
import com.dshwatch.net.Http
import com.dshwatch.net.SseReader
import com.dshwatch.net.model.OaiModelList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/**
 * OpenAI Responses API（`POST /responses`）。
 *
 * 和 [OpenAiCompatBackend] 并列，而不是在它里面加分支：两者的请求体、
 * 流式事件名、工具往返形状没有一处相同，硬塞进一个类会得到两倍长度的
 * `if (responses)`。共用的是 [Http] 客户端、[SseReader]、[ImagePayload]、
 * [TurnSanitizer] 这些真正的公共件。
 *
 * 覆盖的能力：
 *  - 文本与思维链（`reasoning_summary_text.delta`）
 *  - 函数工具（`function_call` / `function_call_output`，call_id 往返）
 *  - 图片输入（`input_image` + data URL）
 *  - usage（含缓存命中与推理 token）
 *  - 非流式、流式、取消、400 参数降级重试
 */
class OpenAiResponsesBackend(private val json: Json) : ChatBackend {

    @Volatile
    private var activeCall: Call? = null

    override fun cancelActive() {
        runCatching { activeCall?.cancel() }
    }

    override fun streamChat(request: ChatRequest): Flow<ChatEvent> = flow {
        if (request.baseUrl.isBlank()) {
            emit(ChatEvent.Failure(DshError.BadConfig("Base URL 为空，请先在「供应商」里填写")))
            return@flow
        }
        if (request.apiKey.isBlank()) {
            emit(
                ChatEvent.Failure(
                    DshError.Auth(
                        if (request.accountAuth) "还没登录 DeepSeek 账号" else "API Key 为空",
                    ),
                ),
            )
            return@flow
        }

        val endpoint = OpenAiCompatBackend.endpointOf(request.baseUrl, "responses")
        val dropped = LinkedHashSet<String>()
        var streaming = request.stream
        var attempts = 0

        while (true) {
            val client = if (request.brief) Http.brief else Http.client
            val payload = buildResponsesBody(request, dropped, streaming)
            val call = client.newCall(buildHttpRequest(endpoint, request, payload, streaming))
            activeCall = call

            // 协程取消 → 立刻掐断连接，理由同 OpenAiCompatBackend 里的长注释
            val cancel = currentCoroutineContext()[kotlinx.coroutines.Job]
                ?.invokeOnCompletion { runCatching { call.cancel() } }
            var nextDrop: String? = null
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val text = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                        val drop = droppableField(text, dropped, streaming)
                        if (drop == null) {
                            emit(ChatEvent.Failure(httpFailure(resp.code, text)))
                            return@flow
                        }
                        nextDrop = drop
                    } else {
                        if (streaming) emitStreaming(resp) else emitWhole(resp)
                        return@flow
                    }
                }
            } catch (io: IOException) {
                if (currentCoroutineContext().isActive) emit(ChatEvent.Failure(DshError.Network(io)))
                return@flow
            } catch (t: Throwable) {
                emit(ChatEvent.Failure(DshError.from(t)))
                return@flow
            } finally {
                cancel?.dispose()
                activeCall = null
            }

            val drop = nextDrop ?: return@flow
            attempts++
            if (attempts > 3) {
                emit(ChatEvent.Failure(DshError.Server("服务端连续拒绝请求参数，已停止重试")))
                return@flow
            }
            Logx.w(TAG, "服务端不接受 $drop，去掉后重试（第 $attempts 次）")
            dropped += drop
            if (drop == "stream") streaming = false
        }
    }.flowOn(Dispatchers.IO)

    // ------------------------------------------------------------------
    // 请求体
    // ------------------------------------------------------------------

    private fun buildHttpRequest(
        endpoint: String,
        r: ChatRequest,
        payload: String,
        streaming: Boolean,
    ): Request {
        val builder = Request.Builder()
            .url(endpoint)
            .apply {
                authHeader(r.apiKey, r.accountAuth)
                OpencodeSession.userAgent(ClientUa.of(r.provider), endpoint)?.let {
                    header("User-Agent", it)
                }
            }
        OpencodeSession.apply(builder, endpoint, r.sessionKey)
        return builder
            .header("Accept", if (streaming) "text/event-stream" else "application/json")
            .post(payload.toRequestBody(Http.JSON_MEDIA))
            .build()
    }

    private fun Request.Builder.authHeader(credential: String, account: Boolean): Request.Builder =
        if (account) header("x-dsh-auth-token", credential)
        else header("Authorization", "Bearer $credential")

    /**
     * 请求体。
     *
     * 与 Chat Completions 的三处结构性差异：
     *  1. system 提示不是 `messages[0]`，而是顶层 `instructions`；
     *  2. 历史不是「一条消息一个对象」，而是扁平 item 数组：消息、
     *     函数调用、函数结果是同级的三种 item；
     *  3. 工具声明是扁平结构（`name` 直接在 `type=function` 上），
     *     而 Chat Completions 多包一层 `function`。
     *
     * `store=false`：这是手机上的私人对话，不留服务端副本。
     * 副作用是跨轮拿不到服务端缓存的推理状态，所以历史里不带 reasoning item。
     */
    internal fun buildResponsesBody(
        r: ChatRequest,
        dropped: Set<String> = emptySet(),
        streaming: Boolean = r.stream,
    ): String = buildJsonObject {
        put("model", r.model)
        if (r.systemPrompt.isNotBlank()) put("instructions", r.systemPrompt)
        putJsonArray("input") {
            TurnSanitizer.sanitize(r.history).forEach { addTurn(it, r.provider.visionInput) }
        }
        put("max_output_tokens", r.maxTokens)
        put("stream", streaming)
        put("store", false)
        /*
         * 推理模型（o 系 / gpt-5 系）只接受默认 temperature，发过去必 400。
         * 与其先撞一次 400 再降级重试，不如按模型名提前省掉 —— 重试是兜底，
         * 不是常规路径。
         */
        val reasoningModel = isReasoningModel(r.model)
        if ("temperature" !in dropped && !reasoningModel) put("temperature", r.temperature.toDouble())
        if ("top_p" !in dropped && !reasoningModel) put("top_p", r.topP.toDouble())
        if ("reasoning" !in dropped && (r.reasoningEffort.wire != null || reasoningModel)) {
            putJsonObject("reasoning") {
                r.reasoningEffort.wire?.let { put("effort", it) }
                // 不带 summary 就拿不到 reasoning_summary_text.delta，思考过程会是空的
                put("summary", "auto")
            }
        }
        if (r.tools.isNotEmpty()) {
            putJsonArray("tools") { r.tools.forEach { addTool(it) } }
            put("tool_choice", r.toolChoice)
        }
    }.toString()

    /**
     * 工具声明：Chat Completions 的 `{type, function:{name, description, parameters}}`
     * 摊平成 `{type, name, description, parameters}`。
     *
     * 已经是扁平格式的原样透传 —— 调用方（ChatEngine）目前只产出嵌套格式，
     * 但 MCP 桥接那边以后可能直接给扁平结构，摊平时不该把 `name` 丢掉。
     */
    private fun JsonArrayBuilder.addTool(chat: JsonObject) {
        val fn = chat["function"] as? JsonObject
        if (fn == null) {
            add(chat)
            return
        }
        addJsonObject {
            put("type", "function")
            fn.str("name")?.let { put("name", it) }
            fn.str("description")?.takeIf { it.isNotBlank() }?.let { put("description", it) }
            (fn["parameters"] as? JsonObject)?.let { put("parameters", it) }
            // strict 不写：部分兼容网关见到未知字段直接 400，而它只是可选的校验开关
        }
    }

    /**
     * 一条历史 → 一到多个 input item。
     *
     * 工具往返的形状和 Chat Completions 完全不同：
     *  - 助手发起调用 → 独立的 `function_call` item（带 call_id），
     *    而不是挂在 message 上的 `tool_calls` 数组；
     *  - 工具结果 → 独立的 `function_call_output` item，用 `call_id` 对应。
     */
    private fun JsonArrayBuilder.addTurn(turn: ChatTurn, vision: Boolean) {
        when {
            turn.toolCallId.isNotBlank() -> addJsonObject {
                put("type", "function_call_output")
                put("call_id", turn.toolCallId)
                put("output", turn.content)
            }

            turn.toolCalls.isNotEmpty() -> {
                if (turn.content.isNotBlank()) addAssistantText(turn.content)
                turn.toolCalls.forEach { call ->
                    addJsonObject {
                        put("type", "function_call")
                        put("call_id", call.id)
                        put("name", call.name)
                        put("arguments", call.arguments.ifBlank { "{}" })
                    }
                }
            }

            // system 已由 instructions 承载；历史里再出现一次会被当成用户发言
            turn.role == "system" -> Unit

            turn.role == "assistant" -> addAssistantText(turn.content)

            else -> addJsonObject {
                put("type", "message")
                put("role", "user")
                val images = if (vision) turn.images.mapNotNull { ImagePayload.dataUrl(it) } else emptyList()
                if (images.isEmpty()) {
                    put("content", turn.content)
                } else {
                    putJsonArray("content") {
                        if (turn.content.isNotBlank()) {
                            addJsonObject {
                                put("type", "input_text")
                                put("text", turn.content)
                            }
                        }
                        images.forEach { url ->
                            addJsonObject {
                                put("type", "input_image")
                                put("image_url", url)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun JsonArrayBuilder.addAssistantText(text: String) {
        addJsonObject {
            put("type", "message")
            put("role", "assistant")
            putJsonArray("content") {
                addJsonObject {
                    put("type", "output_text")
                    put("text", text)
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 流式 / 非流式
    // ------------------------------------------------------------------

    private suspend fun FlowCollector<ChatEvent>.emitStreaming(resp: Response) {
        val source = resp.body?.source()
        if (source == null) {
            emit(ChatEvent.Failure(DshError.Parse("响应体为空")))
            return
        }
        val reader = SseReader(source)
        val parser = ResponsesStream()
        var sawAny = false
        var sawText = false

        while (true) {
            val ev = reader.read() ?: break
            val data = ev.data.trim()
            if (data.isEmpty()) continue
            if (data == "[DONE]") break

            val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull()
            if (obj == null) {
                Logx.d(TAG, "跳过无法解析的事件: ${data.take(120)}")
                continue
            }
            sawAny = true
            parser.feed(ev.name, obj).forEach { item ->
                if (item is ChatEvent.Text) sawText = true
                emit(item)
            }
        }
        if (!sawAny) {
            emit(ChatEvent.Failure(DshError.Parse("服务端没有返回任何流式数据，可能未正确支持 SSE")))
            return
        }
        /*
         * 兜底：部分网关只发 output_item.done / output_text.done，不发增量。
         * 全文已经在解析器里缓存，这里补一次，避免「连上了但没有正文」。
         */
        if (!sawText) {
            parser.fallbackText()?.takeIf { it.isNotBlank() }?.let { emit(ChatEvent.Text(it)) }
        }
        emit(ChatEvent.Completed)
    }

    private suspend fun FlowCollector<ChatEvent>.emitWhole(resp: Response) {
        val text = resp.body?.string().orEmpty()
        val root = runCatching { json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw DshError.Parse("非 JSON 响应：${text.take(200)}") }
        (root["error"] as? JsonObject)?.let {
            throw DshError.Server(it.str("message") ?: "服务端返回 error 字段")
        }

        var calls = 0
        (root["output"] as? JsonArray).orEmpty().forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            when (item.str("type")) {
                "message" -> messageText(item).takeIf { it.isNotBlank() }
                    ?.let { emit(ChatEvent.Text(it)) }

                "reasoning" -> summaryText(item).takeIf { it.isNotBlank() }
                    ?.let { emit(ChatEvent.Reasoning(it)) }

                "function_call" -> {
                    emit(
                        ChatEvent.ToolCallDelta(
                            index = calls++,
                            id = item.str("call_id") ?: item.str("id"),
                            name = item.str("name"),
                            argsDelta = item.str("arguments")?.ifBlank { "{}" },
                        )
                    )
                }
            }
        }

        usageOf(root["usage"] as? JsonObject)?.let { emit(ChatEvent.Usage(it)) }
        emit(ChatEvent.Finish(finishOf(root, calls)))
        emit(ChatEvent.Completed)
    }

    private fun finishOf(root: JsonObject, calls: Int): String {
        if (root.str("status") == "incomplete") {
            val reason = (root["incomplete_details"] as? JsonObject)?.str("reason")
            return if (reason == "max_output_tokens") "length" else "stop"
        }
        return if (calls > 0) "tool_calls" else "stop"
    }

    // ------------------------------------------------------------------
    // 模型列表 / 诊断（这两项与 Chat Completions 完全一致）
    // ------------------------------------------------------------------

    override suspend fun listModels(
        provider: Provider,
        apiKey: String,
        serverToken: String,
    ): List<String> {
        val (code, body) = rawGet(
            OpenAiCompatBackend.endpointOf(provider.normalizedBaseUrl(), "models"),
            apiKey,
            provider.accountAuth,
            ClientUa.of(provider),
        )
        if (code !in 200..299) throw httpFailure(code, body)
        val list = runCatching { json.decodeFromString(OaiModelList.serializer(), body) }
            .getOrElse { throw DshError.Parse("模型列表无法解析：${body.take(160)}") }
        return list.data.map { it.id }.filter { it.isNotBlank() }.sorted()
    }

    override suspend fun testConnection(
        provider: Provider,
        apiKey: String,
        serverToken: String,
    ): String {
        val steps = diagnose(provider, apiKey, serverToken)
        val failed = steps.firstOrNull { !it.ok } ?: return "4 项全部通过"
        throw DshError.Server("「${failed.name}」失败：\n${failed.detail}")
    }

    override suspend fun diagnose(
        provider: Provider,
        apiKey: String,
        serverToken: String,
    ): List<DiagStep> {
        val base = provider.normalizedBaseUrl()
        val model = provider.defaultModel.ifBlank { provider.models.firstOrNull().orEmpty() }
        val steps = ArrayList<DiagStep>(4)

        val problems = buildList {
            if (base.isBlank()) add("接口地址为空")
            if (apiKey.isBlank()) add("API Key 为空")
            if (model.isBlank()) add("没有选择默认模型")
            if (base.isNotBlank() && !base.startsWith("http://") && !base.startsWith("https://")) {
                add("地址缺少 http(s):// 前缀")
            }
        }
        steps += DiagStep(
            name = OpenAiCompatBackend.STEP_CONFIG,
            ok = problems.isEmpty(),
            detail = if (problems.isEmpty()) "$base · $model · Responses" else problems.joinToString("；"),
        )
        if (base.isBlank() || apiKey.isBlank()) return steps

        steps += runStep(OpenAiCompatBackend.STEP_MODELS) {
            val (code, body) = rawGet(OpenAiCompatBackend.endpointOf(base, "models"), apiKey, provider.accountAuth, ClientUa.of(provider))
            if (code !in 200..299) throw httpFailure(code, body)
            val list = runCatching { json.decodeFromString(OaiModelList.serializer(), body) }
                .getOrElse { throw DshError.Parse("返回的不是模型列表：${body.take(160)}") }
                .data.map { it.id }.filter { it.isNotBlank() }
            if (list.isEmpty()) "接口可用但返回空列表"
            else "${list.size} 个模型（${list.take(3).joinToString(", ")}）"
        }

        if (model.isBlank()) return steps

        steps += runStep(OpenAiCompatBackend.STEP_CHAT) {
            val probe = ChatRequest(
                provider = provider,
                baseUrl = base,
                apiKey = apiKey,
                model = model,
                systemPrompt = "",
                history = listOf(ChatTurn(role = "user", content = "ping")),
                temperature = 0f,
                topP = 1f,
                maxTokens = 16,
                stream = false,
                reasoningEffort = ReasoningEffort.DEFAULT,
                usageInStream = false,
            )
            val payload = buildResponsesBody(probe, streaming = false)
            val (code, body) = rawPost(
                OpenAiCompatBackend.endpointOf(base, "responses"),
                apiKey,
                payload,
                provider.accountAuth,
                ClientUa.of(provider),
            )
            if (code !in 200..299) throw httpFailure(code, body)
            val root = runCatching { json.parseToJsonElement(body).jsonObject }
                .getOrElse { throw DshError.Parse("返回的不是对话结果：${body.take(200)}") }
            val text = buildString {
                (root["output"] as? JsonArray).orEmpty().forEach { el ->
                    val item = el as? JsonObject ?: return@forEach
                    if (item.str("type") == "message") append(messageText(item))
                }
            }
            val usage = usageOf(root["usage"] as? JsonObject)
            buildString {
                if (text.isBlank()) append("接口通了但回复为空") else append("回复「${text.take(30)}」")
                if (usage != null && !usage.isEmpty) append(" · usage ${usage.total} tokens")
                else append(" · 未返回 usage")
            }
        }

        steps += runStep(OpenAiCompatBackend.STEP_STREAM) {
            val probe = ChatRequest(
                provider = provider,
                baseUrl = base,
                apiKey = apiKey,
                model = model,
                systemPrompt = "",
                history = listOf(ChatTurn(role = "user", content = "hi")),
                temperature = 0f,
                topP = 1f,
                maxTokens = 16,
                stream = true,
                reasoningEffort = ReasoningEffort.DEFAULT,
                usageInStream = provider.requestUsageInStream,
            )
            var text = ""
            var usage: TokenUsage? = null
            var failure: DshError? = null
            streamChat(probe).collect { ev ->
                when (ev) {
                    is ChatEvent.Text -> if (text.length < 400) text += ev.delta
                    is ChatEvent.Usage -> usage = ev.usage
                    is ChatEvent.Failure -> failure = ev.error
                    else -> Unit
                }
            }
            failure?.let { throw it }
            if (text.isBlank()) throw DshError.Parse("连接与鉴权都正常，但流式响应里没有文本")
            buildString {
                append("流式正常，首段「${text.take(30)}」")
                if (usage != null && !usage!!.isEmpty) append(" · usage ${usage!!.total} tokens")
                else append(" · 服务端未返回 usage，用量将走本地估算")
            }
        }

        return steps
    }

    private suspend fun runStep(name: String, block: suspend () -> String): DiagStep {
        val t0 = System.currentTimeMillis()
        return try {
            DiagStep(name, true, block(), System.currentTimeMillis() - t0)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            val e = DshError.from(t)
            DiagStep(name, false, e.describeForUser(), System.currentTimeMillis() - t0)
        }
    }

    private suspend fun rawGet(
        url: String,
        apiKey: String,
        accountAuth: Boolean = false,
        ua: String? = null,
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .apply {
                authHeader(apiKey, accountAuth)
                OpencodeSession.userAgent(ua, url)?.let { header("User-Agent", it) }
            }
        OpencodeSession.apply(builder, url, OpencodeSession.FALLBACK)
        val req = builder.header("Accept", "application/json").get().build()
        Http.client.newCall(req).execute().use { r -> r.code to r.body?.string().orEmpty() }
    }

    private suspend fun rawPost(
        url: String,
        apiKey: String,
        body: String,
        accountAuth: Boolean = false,
        ua: String? = null,
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .apply {
                authHeader(apiKey, accountAuth)
                OpencodeSession.userAgent(ua, url)?.let { header("User-Agent", it) }
            }
        OpencodeSession.apply(builder, url, OpencodeSession.FALLBACK)
        val req = builder
            .header("Accept", "application/json")
            .post(body.toRequestBody(Http.JSON_MEDIA))
            .build()
        Http.client.newCall(req).execute().use { r -> r.code to r.body?.string().orEmpty() }
    }

    /**
     * 把 Responses 的错误翻成能照着做的提示。
     *
     * 404 在这里的含义比 Chat Completions 窄得多：地址本身大概率是对的
     * （模型列表那一步已经证明鉴权与主机可用），缺的是 `/responses` 这个端点。
     */
    private fun httpFailure(code: Int, body: String): DshError {
        val hint = when (code) {
            404 -> "这个地址没有 /responses 端点。确认供应商支持 Responses API，" +
                "或把「接口协议」切回 Chat Completions。\n"
            401, 403 -> "检查 API Key 是否有该模型的权限。\n"
            else -> ""
        }
        return DshError.Http(code, hint + body)
    }

    companion object {
        private const val TAG = "Responses"

        /**
         * 是否是「只接受默认 temperature」的推理模型。
         *
         * 判断按模型名前缀，宁可漏判也不误判：漏判只是多一次 400 降级重试，
         * 误判会把一台正常模型限制成不能用温度调节。
         */
        internal fun isReasoningModel(model: String): Boolean {
            val m = model.lowercase().substringAfterLast('/').trim()
            return m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") ||
                m.startsWith("gpt-5") || m.startsWith("codex") || m.contains("-codex")
        }

        /**
         * 400 时判断该去掉哪个字段重试。
         *
         * 推理模型（o 系 / gpt-5 系）只接受默认 temperature，部分网关也不认
         * `reasoning`；这些是「能力差异」而不是「配置错误」，重发一次就能通过，
         * 没必要把 400 原样丢给用户。
         *
         * 只认带 support / unsupported 字样的报错：`temperature must be between…`
         * 属于真的参数非法，去掉它等于掩盖问题。
         */
        internal fun droppableField(body: String, dropped: Set<String>, streaming: Boolean): String? {
            val t = body.lowercase()
            if (!t.contains("not support") && !t.contains("unsupported")) return null
            return when {
                "temperature" !in dropped && t.contains("temperature") -> "temperature"
                "top_p" !in dropped && (t.contains("top_p") || t.contains("top p")) -> "top_p"
                "reasoning" !in dropped && t.contains("reasoning") -> "reasoning"
                "stream" !in dropped && streaming && t.contains("stream") -> "stream"
                else -> null
            }
        }

        internal fun usageOf(obj: JsonObject?): TokenUsage? {
            if (obj == null) return null
            val input = obj.int("input_tokens")
            val output = obj.int("output_tokens")
            if (input == 0 && output == 0) return null
            val cached = (obj["input_tokens_details"] as? JsonObject)?.int("cached_tokens") ?: 0
            return TokenUsage(prompt = input, completion = output, cached = cached)
        }

        internal fun messageText(item: JsonObject): String {
            val raw = item["content"]
            if (raw is JsonPrimitive) return raw.contentOrNull.orEmpty()
            return buildString {
                (raw as? JsonArray).orEmpty().forEach { el ->
                    val part = el as? JsonObject ?: return@forEach
                    when (part.str("type")) {
                        "output_text", "text", "input_text" -> part.str("text")?.let { append(it) }
                        "refusal" -> part.str("refusal")?.let { append(it) }
                    }
                }
            }
        }

        internal fun summaryText(item: JsonObject): String = buildString {
            (item["summary"] as? JsonArray).orEmpty().forEach { el ->
                val part = el as? JsonObject ?: return@forEach
                part.str("text")?.let { append(it) }
            }
        }
    }
}

/**
 * Responses 的流式事件状态机。
 *
 * 与 Chat Completions 最大的不同：工具调用不是「按 index 分片」的匿名增量，
 * 而是有 id 的 item —— 先 `output_item.added` 建 item，再
 * `function_call_arguments.delta` 往里追加，最后 `output_item.done` 收尾。
 * 上层（ChatEngine）只认 index 累积，所以这里维护 item_id → index 的映射，
 * 并且保证「added 里已经给过 id/name，delta 里只补参数」。
 */
internal class ResponsesStream {

    private val indexOf = HashMap<String, Int>()
    private var nextIndex = 0
    private val argsDeltaSeen = HashSet<String>()
    private var sawFunctionCall = false

    /** 只在服务端不发增量时用的兜底全文 */
    private var lastText: String? = null

    fun fallbackText(): String? = lastText

    fun indexFor(itemId: String): Int {
        val existing = indexOf[itemId]
        if (existing != null) return existing
        val fresh = nextIndex++
        indexOf[itemId] = fresh
        return fresh
    }

    fun feed(name: String?, obj: JsonObject): List<ChatEvent> {
        val type = obj.str("type") ?: name ?: return emptyList()
        return when (type) {
            // ---- 文本 ----
            "response.output_text.delta" ->
                obj.str("delta")?.takeIf { it.isNotEmpty() }?.let { listOf(ChatEvent.Text(it)) }
                    ?: emptyList()

            "response.output_text.done" -> {
                obj.str("text")?.let { lastText = it }
                emptyList()
            }

            // 模型拒答同样属于「回答」，吞掉会表现为空回复
            "response.refusal.delta" ->
                obj.str("delta")?.takeIf { it.isNotEmpty() }?.let { listOf(ChatEvent.Text(it)) }
                    ?: emptyList()

            // ---- 思维链摘要 ----
            "response.reasoning_summary_text.delta",
            "response.reasoning_text.delta",
            -> obj.str("delta")?.takeIf { it.isNotEmpty() }?.let { listOf(ChatEvent.Reasoning(it)) }
                ?: emptyList()

            // ---- 工具调用 ----
            "response.output_item.added" -> {
                val item = obj["item"] as? JsonObject ?: return emptyList()
                when (item.str("type")) {
                    "function_call" -> {
                        sawFunctionCall = true
                        val itemId = item.str("id").orEmpty()
                        val index = indexFor(itemId)
                        listOf(
                            ChatEvent.ToolCallDelta(
                                index = index,
                                id = item.str("call_id") ?: itemId,
                                name = item.str("name"),
                                argsDelta = null,
                            )
                        )
                    }
                    // 少数网关把整段文本塞在 added 里，也同样只作兜底
                    "message" -> {
                        messageText(item).takeIf { it.isNotBlank() }?.let { lastText = it }
                        emptyList()
                    }
                    else -> emptyList()
                }
            }

            "response.function_call_arguments.delta" -> {
                val itemId = obj.str("item_id").orEmpty()
                val index = indexFor(itemId)
                argsDeltaSeen += itemId
                obj.str("delta")?.takeIf { it.isNotEmpty() }
                    ?.let { listOf(ChatEvent.ToolCallDelta(index, null, null, it)) }
                    ?: emptyList()
            }

            "response.output_item.done" -> {
                val item = obj["item"] as? JsonObject ?: return emptyList()
                when (item.str("type")) {
                    "message" -> {
                        messageText(item).takeIf { it.isNotBlank() }?.let { lastText = it }
                        emptyList()
                    }
                    "function_call" -> {
                        sawFunctionCall = true
                        val itemId = item.str("id").orEmpty()
                        val index = indexFor(itemId)
                        val out = ArrayList<ChatEvent>(2)
                        // added 里可能没带 call_id / name（只在 done 里给全）
                        if (item.str("call_id") != null || item.str("name") != null) {
                            out += ChatEvent.ToolCallDelta(
                                index = index,
                                id = item.str("call_id"),
                                name = item.str("name"),
                                argsDelta = null,
                            )
                        }
                        // 没收到任何增量参数时补发完整串；收到过就不再重复（会拼出双份 JSON）
                        if (itemId !in argsDeltaSeen) {
                            item.str("arguments")?.takeIf { it.isNotBlank() }
                                ?.let { out += ChatEvent.ToolCallDelta(index, null, null, it) }
                        }
                        out
                    }
                    else -> emptyList()
                }
            }

            // ---- 收尾 ----
            "response.completed", "response.incomplete" -> {
                val resp = obj["response"] as? JsonObject
                val out = ArrayList<ChatEvent>(2)
                usageOf(resp?.get("usage") as? JsonObject)?.let { out += ChatEvent.Usage(it) }
                val reason = if (type == "response.incomplete") {
                    val why = (resp?.get("incomplete_details") as? JsonObject)?.str("reason")
                    if (why == "max_output_tokens") "length" else "stop"
                } else if (sawFunctionCall) {
                    "tool_calls"
                } else {
                    "stop"
                }
                out += ChatEvent.Finish(reason)
                out
            }

            "response.failed" -> {
                val err = (obj["response"] as? JsonObject)?.get("error") as? JsonObject
                listOf(ChatEvent.Failure(DshError.Server(err?.str("message") ?: "Responses 请求失败")))
            }

            "error" -> {
                val err = obj["error"] as? JsonObject
                listOf(
                    ChatEvent.Failure(
                        DshError.Server(err?.str("message") ?: obj.str("message") ?: "服务端返回 error")
                    )
                )
            }

            else -> emptyList()
        }
    }

    private fun messageText(item: JsonObject) = OpenAiResponsesBackend.messageText(item)

    private fun usageOf(obj: JsonObject?) = OpenAiResponsesBackend.usageOf(obj)
}

// ----------------------------------------------------------------------
// JsonObject 小工具（与 WebSearchTool 里的同名扩展保持一致的宽松语义）
// ----------------------------------------------------------------------

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.int(key: String): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: 0
