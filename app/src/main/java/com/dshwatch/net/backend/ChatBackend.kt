package com.dshwatch.net.backend

import com.dshwatch.domain.model.ChatTurn
import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.ReasoningEffort
import com.dshwatch.domain.model.Role
import com.dshwatch.domain.model.TokenUsage
import kotlinx.coroutines.flow.Flow

data class ChatRequest(
    val provider: Provider,
    val baseUrl: String,
    /** OPENAI_COMPAT 用 */
    val apiKey: String = "",
    /** DSH_SERVER 用 */
    val serverToken: String = "",
    val model: String,
    val systemPrompt: String,
    /** 历史消息（支持带 tool_calls 的助手消息与 role=tool 的结果消息） */
    val history: List<ChatTurn>,
    val temperature: Float,
    val topP: Float,
    val maxTokens: Int,
    val stream: Boolean,
    val reasoningEffort: ReasoningEffort,
    val usageInStream: Boolean,
    val remoteSessionId: String = "",
    /**
     * 本地会话 id。
     *
     * 只给「按会话做路由」的网关用（目前是 OpenCode Go 的 `x-opencode-session`）。
     * 主对话传 conversationId；摘要、标题这类后台请求留空，由后端用固定兜底值 ——
     * 那类请求本来就没有会话，随机生成反而会污染它的路由缓存。
     */
    val sessionKey: String = "",
    /** OpenAI function-calling 格式的工具声明；为空表示不带工具（纯对话） */
    val tools: List<kotlinx.serialization.json.JsonObject> = emptyList(),
    /** auto / none / required */
    val toolChoice: String = "auto",
    /**
     * 请服务端顺带给一个会话标题（DeepSeek 的 `title.enabled`）。
     * 只有第一轮且供应商支持时才开 —— 每轮都带是一份白送的 token 与延迟。
     */
    val titleRequested: Boolean = false,
    /**
     * 把历史里助手消息的思维链回传为 `reasoning_content`。
     *
     * DeepSeek 的 thinking 模式**强制**要求这个字段：不带就 400
     * （`The 'reasoning_content' in the thinking mode must be passed back to the API.`）。
     * 而 OpenAI 官方与一部分严格网关见到这个未知字段会反过来 400，
     * 所以只有供应商判定为 DeepSeek 时才打开，见 ChatEngine 里的判定。
     */
    val echoReasoning: Boolean = false,
    /**
     * 这条请求的凭据来自 DeepSeek 账号登录而不是 API Key。
     *
     * 两者都放在 [apiKey] 里传（后端只需要一个字符串），区别只在落到哪个头：
     * API Key → `Authorization: Bearer`，账号 → `x-dsh-auth-token`。
     * 带一个布尔而不是在这里判断前缀，是因为前缀是别人的格式，
     * 哪天账号 token 也长成 `sk-` 开头就会静默发错头。
     */
    val accountAuth: Boolean = false,
    /**
     * 后台一次性请求（摘要 / 动态 / 标题）。
     *
     * 这类请求没有"字在一个个出来"的反馈，慢就等于卡死，所以走
     * [com.dshwatch.net.Http.brief] —— 那个客户端带硬超时。聊天不能这么做：
     * 推理模型首 token 等两分钟是正常的。
     */
    val brief: Boolean = false,
) {
    val agentEnabled: Boolean get() = tools.isNotEmpty()
    val displayModel: String get() = model.ifBlank { "default" }
}

sealed interface ChatEvent {
    data class Text(val delta: String) : ChatEvent

    /**
     * 工具调用的流式增量。
     * OpenAI 兼容协议里 tool_calls 是按 index 分片下发的：
     * 第一片带 id 与 function.name，后续片只带 function.arguments 的字符串片段，
     * 必须按 index 累积拼接才能得到完整参数。
     */
    data class ToolCallDelta(
        val index: Int,
        val id: String?,
        val name: String?,
        val argsDelta: String?,
    ) : ChatEvent

    /** 本轮结束原因：stop / length / tool_calls */
    data class Finish(val reason: String) : ChatEvent
    data class Reasoning(val delta: String) : ChatEvent
    data class Usage(val usage: TokenUsage) : ChatEvent
    /** DSH 服务器会回传自动生成的会话标题 */
    data class Title(val title: String) : ChatEvent
    /** DSH 服务器首次回答时创建的远端会话 id */
    data class RemoteSession(val id: String) : ChatEvent
    data class Failure(val error: DshError) : ChatEvent
    data object Completed : ChatEvent
}

sealed class DshError(message: String, val hint: String? = null) : Exception(message) {

    class Http(val code: Int, val body: String) : DshError("HTTP $code", httpHint(code, body))

    /**
     * 网络层异常。
     * 之前这里只保留 `cause.message`，而界面只显示 friendly（"网络不可达"），
     * 底层到底是 DNS 失败、TLS 失败还是明文被系统拦截，用户完全看不到 → 无法定位。
     * 现在把异常类名一并带上，统一由 [describeForUser] 展示。
     */
    class Network(val origin: Throwable) : DshError(
        "${origin.javaClass.simpleName}: ${origin.message ?: "无详细信息"}",
        "检查手表 Wi-Fi / 代理；若已联网，可能是地址用了明文 HTTP 被系统拦截。熄屏失败请打开「后台保持连接」",
    )

    class Auth(val detail: String) : DshError("鉴权失败", detail)

    class BadConfig(val detail: String) : DshError("配置有误", detail)

    /** detail 直接作为 message，保证即使界面不展示 hint 也能看到服务端原话 */
    class Server(val detail: String) : DshError(detail)

    class Parse(val detail: String) : DshError("响应解析失败", detail)

    /**
     * 那个地址回的是**网页**，不是接口。
     *
     * 网关对不认识的路径通常不回 404，而是 200 + 自己那张前端页面：
     * `POST https://站点/chat/completions` 命中的是首页，回来一坨
     * `<!DOCTYPE html><html class="chatgpt-theme" …>`。以前这坨东西被当成
     * 「JSON 解析失败」，界面上是一屏 HTML 标签 —— 用户只能读到「响应格式异常」，
     * 完全看不出是地址少了一段（Base URL 没写到 `/v1`）。
     *
     * 单独一个类型是因为它可诊断、可自救：带上真正请求的 URL，
     * 并把网页标题摘出来，让人一眼认出「这是站点首页」。
     */
    class NotApi(val url: String, val page: String) : DshError(
        "回的是网页，不是对话结果\n请求：$url" +
            pageTitle(page).let { if (it.isBlank()) "" else "\n网页标题：$it" },
        "Base URL 要填到接口前缀（多数以 /v1 结尾），不是站点首页。" +
            "如果这个站点只提供 Responses 接口，把上面的「协议」切成 Responses 再试",
    )

    /**
     * 请求成功了、模型也说话了，但**没有正文**。
     *
     * 典型是思考型模型把小额度全花在思维链上（`finish_reason=length`），
     * 或者只回了 `reasoning_content`。它既不是网络故障，也不是模型名错
     * （那两种是 404 / 401），所以不能混进「模型没有返回内容」那一句里 ——
     * 用户照着那句话去改模型名，怎么改都一样。
     */
    class Blank(val detail: String) : DshError("模型没有给出正文", detail)

    /**
     * 等不下去了。
     *
     * 以前这一轮对话是**总时长 300 秒**硬切：SSH 隧道下跑一个带工具的长任务，
     * 五分钟根本不够，超时后 `job.cancel()` 抛出的 `CancellationException`
     * 又被当成普通异常，界面显示成「服务端错误：z was cancelled」
     * （`z` 是混淆后的协程类名）。用户看到的是服务端坏了，实际上是客户端不等了。
     *
     * 现在只在一件事上判超时：**连续几分钟没有任何新事件**。只要还在出字、
     * 还在跑工具，就继续等；真断了才报，并且明说「远端可能还在跑」。
     */
    class Timeout(val detail: String) : DshError(
        detail,
        "电脑上可能还在继续。重新进入这个会话能看到最新进度；用的是 SSH 的话，先到「供应商」里确认连接还在",
    )

    object Canceled : DshError("已停止")


    val friendly: String
        get() = when (this) {
            is Http -> when (code) {
                400 -> "请求被拒绝（400）"
                401 -> "API Key 无效（401）"
                402 -> "余额不足（402）"
                403 -> "无权限（403）"
                404 -> "接口不存在（404）"
                422 -> "参数不合法（422）"
                429 -> "触发限流，请稍后重试（429）"
                in 500..599 -> "服务端故障（$code）"
                else -> "HTTP $code"
            }

            is Network -> "网络请求失败"
            is Auth -> "鉴权失败"
            is BadConfig -> "配置有误"
            is Server -> "服务端错误"
            is Parse -> "响应格式异常"
            is NotApi -> "地址不是接口"
            is Blank -> "模型没有给出正文"
            is Timeout -> "等待超时"
            Canceled -> "已停止"
        }

    /**
     * 给用户看的完整说明：结论 + 底层原因 + 建议。
     * 任何一层都不能省——手表上没法连电脑看日志，界面就是唯一的排查入口。
     */
    fun describeForUser(): String {
        val sb = StringBuilder(friendly)
        // Http 的 message 就是 "HTTP 400"，和 friendly 重复，跳过
        if (this !is Http) {
            val raw = message?.trim().orEmpty()
            if (raw.isNotBlank() && raw != friendly) {
                sb.append('\n').append(raw.take(300))
            }
        }
        hint?.let { sb.append('\n').append(it) }
        return sb.toString()
    }

    companion object {
        fun from(t: Throwable): DshError = when (t) {
            is DshError -> t
            // 取消不是故障：协程被取消时 message 是「<混淆后的类名> was cancelled」，
            // 直接落到 else 会显示成「服务端错误：z was cancelled」
            is kotlinx.coroutines.CancellationException -> Canceled
            is java.io.IOException -> Network(t)
            is kotlinx.serialization.SerializationException -> Parse(t.message ?: "JSON 解析失败")
            else -> DshError.Server("${t.javaClass.simpleName}: ${t.message ?: "未知错误"}")
        }
    }
}

/** 诊断结果的一步 */
data class DiagStep(
    val name: String,
    val ok: Boolean,
    val detail: String,
    val elapsedMs: Long = 0L,
)

interface ChatBackend {
    /** @return 文本流；调用方取消协程即可中断（实现内部会 cancel 对应的 Call） */
    fun streamChat(request: ChatRequest): Flow<ChatEvent>

    /** 拉取模型列表；失败时抛 [DshError] */
    suspend fun listModels(provider: Provider, apiKey: String, serverToken: String): List<String>

    /** 连通性自检，返回一句人类可读的成功信息；失败抛 [DshError] */
    suspend fun testConnection(provider: Provider, apiKey: String, serverToken: String): String

    /**
     * 分步诊断：把「配置 → 列表 → 非流式对话 → 流式对话」每一步的真实结果都返回，
     * 不抛异常。界面上逐条展示，用来定位「测试能过但聊天失败」这类问题。
     */
    suspend fun diagnose(provider: Provider, apiKey: String, serverToken: String): List<DiagStep>

    /** 主动中断当前请求 */
    fun cancelActive()
}

internal fun Role.wireName(): String = when (this) {
    Role.SYSTEM -> "system"
    Role.USER -> "user"
    Role.ASSISTANT -> "assistant"
}

/**
 * 从网页里摘 `<title>`。
 *
 * 只为了让人一眼认出「这确实是那个站点的首页」，所以极其宽松：
 * 摘不到就返回空串，绝不为了一行标题去引 HTML 解析器。
 */
private fun pageTitle(html: String): String =
    Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        .find(html)?.groupValues?.getOrNull(1)
        ?.trim()
        ?.take(60)
        .orEmpty()

private fun httpHint(code: Int, body: String): String {
    val trimmed = body.trim().take(300)
    val hint = when (code) {
        401, 403 -> "检查 API Key 是否正确、是否有多余空格"
        404 -> "Base URL 通常需要包含 /v1"
        429 -> "降低频率，或换用不限额的模型"
        /*
         * OpenCode Go 的会话闸门。官方地址会自动补 x-opencode-session，
         * 会走到这里通常是因为填了自建反代、而反代把这个头吃掉了。
         */
        400 -> if (body.contains("MissingSessionID") || body.contains("x-opencode-session")) {
            "这个网关要求 x-opencode-session 会话头。用官方 https://opencode.ai/zen/go/v1 会自动补；" +
                "填的是自建反代的话，需要在反代上放行并透传这个头"
        } else {
            null
        }

        else -> null
    }
    return if (hint == null) trimmed else "$hint\n$trimmed"
}
