package com.dshwatch.domain

import com.dshwatch.core.Ids
import com.dshwatch.core.Logx
import com.dshwatch.data.store.ConversationStore
import com.dshwatch.data.store.StoredConversation
import com.dshwatch.data.usage.UsageRepository
import com.dshwatch.domain.agent.AgentTask
import com.dshwatch.domain.agent.TaskRun
import com.dshwatch.domain.agent.timed
import com.dshwatch.domain.agent.TaskState
import com.dshwatch.domain.agent.BudgetReached
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import com.dshwatch.domain.agent.AgentGuide
import com.dshwatch.domain.agent.AgentTool
import com.dshwatch.domain.agent.ApprovalPolicy
import com.dshwatch.domain.agent.strOf
import com.dshwatch.domain.agent.CanvasGuide
import com.dshwatch.domain.agent.ProgressTracker
import com.dshwatch.domain.plugin.PluginRegistry
import com.dshwatch.domain.plugin.PromptContext
import com.dshwatch.domain.plugin.ToolResultInput
import com.dshwatch.domain.plugin.TurnContext
import com.dshwatch.domain.agent.ToolArgs
import com.dshwatch.domain.agent.ToolRegistry
import com.dshwatch.domain.agent.ToolResult
import com.dshwatch.domain.agent.ToolResultCompactor
import com.dshwatch.domain.agent.ToolSafety
import com.dshwatch.domain.model.AgentMode
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.ChatMessage
import com.dshwatch.domain.model.ChatTurn
import com.dshwatch.domain.model.Conversation
import com.dshwatch.domain.model.MessageStatus
import com.dshwatch.domain.model.MediaKind
import com.dshwatch.domain.model.MediaModels
import com.dshwatch.domain.model.MediaRef
import com.dshwatch.domain.model.MediaStatus
import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.ProviderType
import com.dshwatch.domain.model.Role
import com.dshwatch.domain.model.TokenUsage
import com.dshwatch.domain.model.ToolCallRecord
import com.dshwatch.domain.model.ToolStatus
import com.dshwatch.net.backend.BackendRegistry
import com.dshwatch.net.backend.ChatEvent
import com.dshwatch.net.backend.ChatRequest
import com.dshwatch.net.backend.DshError
import com.dshwatch.domain.agent.PendingQuestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** 流式过程中单独存放「正在生成的那条」，避免每来一个 token 就重建整个消息列表 */
data class LiveDelta(
    val messageId: String = "",
    val text: String = "",
    val reasoning: String = "",
    /** Agent 模式下的当前步数，0 表示普通对话 */
    val step: Int = 0,
) {
    val isActive: Boolean get() = messageId.isNotEmpty()
}

/** 正在等待用户审批的工具调用 */
data class PendingApproval(
    val callId: String,
    val toolName: String,
    val summary: String,
    val arguments: String,
    val safety: ToolSafety,
    /**
     * 是否支持「本会话允许」。
     *
     * 只有 shell 是 true：它每次都要问，但同一个任务里连着跑几条命令时，
     * 每条都点一次太折磨人。js 与云端仍走「总是允许 / 允许一次」。
     */
    val sessionScoped: Boolean = false,

    /** 模型自己写的用途说明（`adb_shell` 的 purpose）。审批弹窗第一行就是它 */
    val purpose: String = "",

    /** 要执行的命令原文。与 purpose 对照着看，才知道它有没有说一套做一套 */
    val command: String = "",

    /**
     * 危险命令：红色警告 + 两次确认，且不提供「始终允许」。
     *
     * 判定在本地做（[com.dshwatch.domain.shell.ShellRisk]），**不采信模型自评** ——
     * 让模型给自己的命令打分，等于让它自己决定要不要被拦。
     */
    val danger: Boolean = false,

    /** 授权类别名（安装应用 / 读取日志 / …），用于「始终允许这类」的按钮文案 */
    val categoryLabel: String = "",
)

enum class ApprovalDecision {
    ALLOW_ONCE,

    /** 写入设置，永久放行（仅非 sessionScoped 的工具） */
    ALLOW_ALWAYS,

    /** 本会话内放行（仅 shell） */
    ALLOW_SESSION,

    DENY,
}

/**
 * 对话引擎（应用级单例）。
 *
 * v1.1.0 起支持 **Agent 多步循环**：
 *   模型返回 tool_calls → 本地执行工具 → 结果回灌 → 再问模型，
 *   直到模型给出最终回答，或达到 [AppSettings.maxAgentSteps] 步上限。
 * 每一步都是一条独立的助手消息，工具卡片挂在对应消息上，便于回看「它到底做了什么」。
 */
class ChatEngine(
    private val appScope: CoroutineScope,
    private val settingsRepo: SettingsSource,
    private val keyStore: CredentialSource,
    private val store: ConversationStore,
    private val usageRepo: UsageRepository,
    private val backends: BackendRegistry,
    private val perfProvider: () -> PerfProfile,
    private val toolRegistry: () -> ToolRegistry,
    /** 工作空间根目录的绝对路径；只用于在系统提示里告诉模型「不要写绝对路径」 */
    private val workspaceRoot: () -> String = { "" },
    /** ask_user 工具与界面之间的通道 */
    private val promptChannel: com.dshwatch.domain.agent.UserPromptChannel? = null,
    /**
     * 角色扮演 / 写作场景下取卡的通道。
     *
     * 用 lambda 而不是直接持有 store：ChatEngine 在单测里被大量构造，
     * 而单测既不关心卡库、也不该为了构造引擎去准备一套目录。
     * 返回 null 时按「没有卡」处理，退化成普通对话。
     */
    private val roleCard: (suspend (String) -> com.dshwatch.domain.roleplay.RoleCard?)? = null,
    /** 长期记忆文档（空实现即可，默认不读不写） */
    private val memoryReader: (suspend (String) -> String)? = null,
    /**
     * 用户放的注入正文（工作空间 `plugins/inject.md`）。
     *
     * 用 lambda 而不是直接持有 WorkspaceStore：ChatEngine 在单测里被大量构造，
     * 而单测不需要为了一段可选的注入去准备一个工作空间目录。
     */
    private val injectReader: (suspend () -> String)? = null,
    private val json: Json,
    /**
     * 图片 / 视频生成通道。
     *
     * 允许为 null：单测构造引擎时不关心媒体，也不该为此准备一个网络客户端。
     * 为 null 时选中出图模型会得到一句明确的提示，而不是崩溃。
     */
    private val mediaApi: com.dshwatch.net.media.MediaApi? = null,
    /** 媒体落盘根目录（通常是 filesDir/media） */
    private val mediaRoot: () -> java.io.File = { java.io.File("") },
    /**
     * 强制关闭 agent 工具面。
     *
     * 专供 QQ 桥接：那边的用户消息来自**外部**（可能是群里的任何人），
     * 让它自动跑工具等于把设备操作权限交给一个陌生人的一句话。
     * 设 true 后无论全局 agentMode 是什么，这一实例都不带工具、不弹审批。
     */
    private val forceAgentOff: Boolean = false,
    /** 追加在系统提示末尾的一段（QQ 场景的「回复要短」之类），空表示不加 */
    private val extraSystemPrompt: () -> String = { "" },
) {

    private val _conversation = MutableStateFlow<Conversation?>(null)
    val conversation: StateFlow<Conversation?> = _conversation.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    /**
     * 打开会话时被 [PerfProfile.historyLoadLimit] 裁掉的早期消息。
     *
     * [_messages] 只是「渲染窗口」，不是完整的会话真相。落盘时必须用
     * `droppedPrefix + _messages`，否则老会话打开一次、回一句话，磁盘上就只剩最近
     * limit 条 —— 前面的历史被静默删掉，用户完全不知道。
     *
     * 内存紧张的设备上仍然只渲染窗口内的消息，但数据一条都不丢。
     */
    private var droppedPrefix: List<ChatMessage> = emptyList()

    /**
     * `/compact` 设下的手动压缩比例；null 表示跟随设置里的
     * [AppSettings.contextFoldRatio]。
     *
     * 刻意**不落盘**：这是一次临时决定（「这一轮太长了，先压一压」），
     * 换会话就该回到默认值。存进会话文件反而会让用户下次打开一个旧会话时，
     * 莫名其妙地还按 20% 在折。
     */
    private var compactRatio: Float? = null

    /**
     * 长期记忆压缩后，发给模型的上下文从这里开始。
     *
     * 与 [droppedPrefix] 不是一回事：那个是「界面渲染窗口」的裁剪（数据还在磁盘上），
     * 这个是「发给模型的历史」的裁剪（数据还在会话文件里、用户照样看得见，
     * 只是不再每轮重复发给模型，改由记忆文档承载）。
     *
     * 持久化在 `Conversation.tavernTurn`，所以关掉 App 再进来不会失效 ——
     * 否则每次冷启动都会把已经压过的几万字又发一遍，记忆等于白做。
     */
    private var contextStart: Int = 0

    /** 落盘入口：一律写完整历史，而不是被裁剪过的渲染窗口 */
    private suspend fun persist(conv: Conversation, ui: List<ChatMessage> = _messages.value) {
        val full = if (droppedPrefix.isEmpty()) ui else droppedPrefix + ui
        store.save(StoredConversation(conv, full))
    }

    // ---------------- 长期记忆（角色扮演 / 写作） ----------------

    /** 完整消息（渲染窗口 + 被裁剪的前缀），供压缩器取原文 */
    fun snapshotMessages(): List<ChatMessage> =
        if (droppedPrefix.isEmpty()) _messages.value else droppedPrefix + _messages.value

    /** 当前发给模型的历史起点（下标，相对于 [snapshotMessages]） */
    fun contextStart(): Int = contextStart.coerceIn(0, droppedPrefix.size + _messages.value.size)

    /**
     * 把上下文切到 [upTo]（相对完整消息的下标），并落盘。
     *
     * ## 为什么必须传下标，不能默认取「当前末尾」
     *
     * 摘要是一次网络往返，几秒到几十秒。这期间用户完全可能又聊了几轮：
     *
     * ```
     * 12:00 触发压缩 → 快照 N 条 → 发摘要请求
     * 12:20 用户又聊了 3 轮 → 消息变 M 条
     * 摘要返回（只总结到 12:00）→ 这里若切到 M
     * ```
     *
     * 12:00–12:20 这一段既没进摘要、又被切点排除，下一轮请求里彻底消失。
     * 现象就是「聊着聊着，它突然翻出二十分钟前的话来回复」。
     *
     * 所以切点只能推到**摘要实际覆盖到的末尾**（压缩时的快照 size）。
     *
     * [onlyIfConversation]：压缩期间用户可能切走了。这时把切点写进另一个会话
     * 会直接毁掉那个会话的上下文，必须校验。
     */
    suspend fun markContextCut(
        upTo: Int = snapshotMessages().size,
        onlyIfConversation: String? = null,
    ) {
        val conv = _conversation.value ?: return
        if (onlyIfConversation != null && conv.id != onlyIfConversation) {
            Logx.w(TAG, "压缩完成时会话已切换，放弃切点：$onlyIfConversation")
            return
        }
        // 压缩期间可能删过消息，下标要重新夹一次，不能越界
        val size = upTo.coerceIn(0, snapshotMessages().size)
        contextStart = size
        val updated = conv.copy(tavernTurn = size)
        _conversation.value = updated
        runCatching { persist(updated) }
            .onFailure { Logx.e(TAG, "上下文压缩落盘失败", it) }
    }

    /**
     * 后台一次性请求（摘要 / 动态 / 标题）实际会打给哪家、哪个模型。
     *
     * ## 为什么单独抽出来
     *
     * 用户报「记忆页显示模型的 API 或模型名不对」，而他聊天完全正常 ——
     * 因为聊天走的是**会话自己的** `providerId + model`（顶栏切模型写的就是它），
     * 而摘要以前只看 `provider.defaultModel`。这两者常常不是同一个：
     * 顶栏换过模型、或者供应商的默认模型字段填错/为空，聊天好好的，
     * 摘要却打到一个不存在的模型名上，回来一片空白，只能写一句含糊的
     * 「模型没有返回内容」。
     *
     * 所以优先级与聊天路径对齐：调用方指定 > 会话自己的 > 供应商默认。
     * 会话模型要能对得上当前供应商才采用（换过供应商后旧模型名只会换回 404）。
     *
     * 配不上就直接抛 [DshError.BadConfig]，让调用方把「是哪家、哪个模型」
     * 原封不动说给用户 —— 这时候沉默是最坏的选择。
     */
    suspend fun briefTarget(providerId: String = "", modelOverride: String = ""): BriefTarget {
        val settings = settingsRepo.current()
        /*
         * 供应商：默认用当前活动的，也可以指定。
         *
         * 养鱼的长期记忆、每日动态都在后台跑，而用户完全可能只给养鱼配了一家 API
         * （「默认使用 API」就是这个意思）—— 这时候 activeProvider 是空的或另一家。
         */
        val provider = providerId.takeIf { it.isNotBlank() }
            ?.let { id -> settings.providers.firstOrNull { it.id == id } }
            ?: settings.activeProvider
            ?: throw DshError.BadConfig("还没有配置供应商，去「设置 → 模型」里加一个")

        val conv = _conversation.value
        val sessionModel = conv?.model.orEmpty().takeIf { m ->
            m.isNotBlank() &&
                conv?.providerId.orEmpty().let { it.isBlank() || it == provider.id } &&
                (provider.models.isEmpty() || m in provider.models)
        }
        val model = modelOverride.ifBlank {
            sessionModel ?: provider.defaultModel.ifBlank { provider.models.firstOrNull().orEmpty() }
        }
        // DSH 用哪个模型由电脑上的 harness 决定，defaultModel 本来就是空的
        if (model.isBlank() && provider.requiresModel) {
            throw DshError.BadConfig("供应商「${provider.name}」还没有选择模型")
        }
        val key = if (provider.accountAuth) {
            keyStore.getDeepSeekToken().orEmpty()
        } else {
            keyStore.getApiKey(provider.id).orEmpty()
        }
        val token = keyStore.getServerToken(provider.id).orEmpty()
        if (key.isBlank() && token.isBlank()) {
            throw DshError.Auth(
                if (provider.accountAuth) {
                    "还没登录 DeepSeek 账号"
                } else {
                    "供应商「${provider.name}」没有填 API Key"
                },
            )
        }
        return BriefTarget(provider = provider, model = model, apiKey = key, serverToken = token)
    }

    /**
     * 一次性摘要请求。
     *
     * 复用同一条后端通道，但**不带工具、不落盘、不进历史** —— 它就是一次
     * 普通的 chat 请求，拿回纯文本。单开一条只会让取消/超时逻辑多一份。
     */
    suspend fun probe(
        req: ResponseProbe,
        providerId: String = "",
        /**
         * 指定模型（空 = 会话自己的模型，再空 = 供应商默认）。
         *
         * 必须能指定：会话正在用一个具体模型说话，摘要却回落到供应商默认，
         * 两个模型对"什么算一件事"的判断不一样，记忆读起来会像另一个人写的。
         * 更常见的故障是供应商的 defaultModel 为空 —— 那时这里直接返回空串，
         * 表现为「聊了八十句，一条记忆都没有」，且没有任何报错。
         */
        modelOverride: String = "",
    ): String {
        val target = briefTarget(providerId, modelOverride)
        val provider = target.provider
        val model = target.model
        val request = ChatRequest(
            provider = provider,
            baseUrl = provider.normalizedBaseUrl(),
            // 账号登录的供应商没有 API Key，凭据是账号 token；两者都从同一个字段传给后端
            apiKey = target.apiKey,
            accountAuth = provider.accountAuth,
            serverToken = target.serverToken,
            model = model,
            systemPrompt = req.systemPrompt,
            history = listOf(ChatTurn(role = "user", content = req.userText)),
            temperature = req.temperature,
            topP = provider.topP,
            maxTokens = req.maxTokens,
            stream = false,
            reasoningEffort = com.dshwatch.domain.model.ReasoningEffort.DEFAULT,
            usageInStream = false,
            tools = emptyList(),
            // 后台一次性请求走带硬超时的客户端，见 Http.brief
            brief = true,
        )
        val sb = StringBuilder()
        var failure: Throwable? = null
        /*
         * 后端把 4xx/5xx 报成 `ChatEvent.Failure` 而不是抛异常。
         *
         * 这里以前只认 `ChatEvent.Text`，失败事件被静默丢掉 —— 于是「HTTP 401」
         * 和「模型什么都没说」在调用方看来完全一样，界面只能写一句含糊的
         * 「模型没有返回内容」。真正的原因（Key 无效 / 余额不足 / 限流）
         * 恰好在那个事件里。
         */
        var backendError: Throwable? = null
        /*
         * 思维链与结束原因。
         *
         * 「每个模型都一样，全都说没有返回内容」这件事，最典型的成因是
         * **回答被思考过程吃光了**：后台请求只给 400 个 token，推理模型把这点
         * 额度全花在思考上，`content` 就是空的，`finish_reason` 是 `length`。
         * 这些信息本来就在流里，以前被丢掉，所以只能报一句含糊的"没有返回内容"。
         */
        val thinking = StringBuilder()
        var finish = ""
        try {
            backends.of(provider).streamChat(request).collect { ev ->
                when (ev) {
                    is ChatEvent.Text -> sb.append(ev.delta)
                    is ChatEvent.Reasoning -> thinking.append(ev.delta)
                    is ChatEvent.Finish -> finish = ev.reason
                    is ChatEvent.Failure -> backendError = ev.error
                    else -> Unit
                }
            }
        } catch (ce: CancellationException) {
            /*
             * 取消必须原样往上抛。
             *
             * 以前这里是 `runCatching`，它连 CancellationException 一起吞掉，
             * 于是超时/退出页面之后还会**继续走下面的流式重试**再发一次请求 ——
             * 界面上的「正在整理」因此要多挂一整个请求的时间，看起来就是卡死。
             */
            throw ce
        } catch (t: Throwable) {
            failure = t
            Logx.w(TAG, "摘要请求（非流式）失败", t)
        }
        if (sb.isBlank()) {
            (backendError as? Throwable)?.let {
                Logx.w(TAG, "摘要请求被拒绝：${it.message}", it)
                throw it
            }
        }
        if (sb.isNotBlank()) return sb.toString()

        /*
         * 空回答的两种形态都值得再给一次机会：
         *
         *  - `finish == "length"`：额度被思考吃光了；
         *  - 有思维链、没正文：它把答案只写在思维链里。
         *
         * 这时候重试要**同时**做两件事：把上限放大（400 → 1600），
         * 并且明确要求「只给结果」。只放大上限不够 —— 模型可能又把新额度
         * 拿去思考一遍；只加要求也不够 —— 额度还是不够。
         */
        val starved = finish == "length" || thinking.isNotBlank()
        val widened = if (starved) {
            request.copy(
                maxTokens = (request.maxTokens * 4).coerceIn(1_600, 4_000),
                stream = true,
                systemPrompt = request.systemPrompt + DIRECT_ANSWER_HINT,
            )
        } else {
            // 没线索时按老办法：用聊天那条流式通道再试一次（只认 stream 的网关）
            request.copy(stream = true)
        }
        Logx.i(
            TAG,
            "摘要为空（finish=$finish，思考 ${thinking.length} 字），" +
                if (starved) "加大预算重试 maxTokens=${widened.maxTokens}" else "改流式重试",
        )

        var retryError: Throwable? = null
        val retryText = StringBuilder()
        var retryFinish = ""
        var retryThinking = 0
        try {
            backends.of(widened.provider).streamChat(widened).collect { ev ->
                when (ev) {
                    is ChatEvent.Text -> retryText.append(ev.delta)
                    is ChatEvent.Reasoning -> retryThinking += ev.delta.length
                    is ChatEvent.Finish -> retryFinish = ev.reason
                    is ChatEvent.Failure -> backendError = ev.error
                    else -> Unit
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            retryError = t
            Logx.w(TAG, "摘要请求（流式重试）也失败", t)
        }
        if (retryText.isNotBlank()) return retryText.toString()

        (backendError as? Throwable)?.let {
            Logx.w(TAG, "摘要请求（流式重试）被拒绝：${it.message}", it)
            throw it
        }

        /*
         * 两次都空，但手里有证据 —— 说清楚它到底干了什么。
         *
         * 这条比「模型没有返回内容（可能是模型名或 Key 不对）」有用得多：
         * 模型名不对是 404，Key 不对是 401，都不会走到这里。走到这里说明
         * 请求成功了、模型也说话了，只是**说的都不是正文**。
         */
        val sawThinking = thinking.isNotEmpty() || retryThinking > 0
        if (sawThinking || finish == "length" || retryFinish == "length") {
            val detail = when {
                sawThinking && (finish == "length" || retryFinish == "length") ->
                    "它把输出额度都用在了思考上（已加大上限重试），没有留下正文"
                sawThinking -> "它只回了思考过程，没有给出正文（已要求它直接说结果，仍为空）"
                else -> "输出被长度上限截断了，没有留下正文"
            }
            throw DshError.Blank(detail)
        }

        // 两次都失败就把异常抛出去：调用方据此记「请求失败」，
        // 而不是含糊的「摘要为空」
        failure?.let { throw it }
        retryError?.let { throw it }
        return ""
    }

    private val _live = MutableStateFlow(LiveDelta())
    val live: StateFlow<LiveDelta> = _live.asStateFlow()

    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming.asStateFlow()

    /**
     * 最近一次**实际发出**的上下文构成。
     *
     * 只保留最后一次，不做历史：这个数字的用途是「现在该不该开新会话」，
     * 历史曲线在手表上一屏放不下，放得下也没人看。
     *
     * 带 [ContextSnapshot.conversationId] 是必须的：切到另一个会话时
     * 这里仍是上一个会话的数字，界面拿它去比一下就知道要不要显示，
     * 比在十来个切换点逐个清空可靠得多。
     */
    private val _context = MutableStateFlow<ContextSnapshot?>(null)
    val context: StateFlow<ContextSnapshot?> = _context.asStateFlow()

    private val _banner = MutableStateFlow<Banner?>(null)
    val banner: StateFlow<Banner?> = _banner.asStateFlow()

    private val _approval = MutableStateFlow<PendingApproval?>(null)
    val approval: StateFlow<PendingApproval?> = _approval.asStateFlow()

    /**
     * 一轮真正说完了。
     *
     * 只给「没有后续工具调用」的收尾发 —— 工具循环中间的 finalize(DONE)
     * 是中间态，把它当成结束会让 QQ 桥接把半句话发出去，然后下一轮再发一次。
     *
     * 为什么用事件流而不是让调用方轮询 [messages]：桥接侧要的是
     * 「这一轮的结果」，轮询得自己判断 streaming 何时变 false、再回读最后一条，
     * 两处状态一错位就会取到上一条回答。事件只发一次，带 conversationId
     * 让多会话（QQ 的私聊与群）不会互相抢。
     */
    private val _turnDone = MutableSharedFlow<TurnDone>(extraBufferCapacity = 16)
    val turnDone: SharedFlow<TurnDone> = _turnDone.asSharedFlow()

    /** 一轮对话的最终结果，见 [turnDone] */
    data class TurnDone(
        val conversationId: String,
        val messageId: String,
        val text: String,
        val status: MessageStatus,
    )

    /** agent 正在等用户回答的问题 */
    private val _question = MutableStateFlow<PendingQuestion?>(null)
    val question: StateFlow<PendingQuestion?> = _question.asStateFlow()

    @Volatile private var job: Job? = null

    // 先登记再启动。保存和收尾全部完成后才通知界面空闲。
    @Synchronized
    private fun launchTurn(block: suspend () -> Unit): Boolean {
        if (job?.isActive == true) return false
        val turn = appScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { guardedRun(block) }
        job = turn
        turn.invokeOnCompletion {
            synchronized(this) {
                // 停止后旧任务可能比新任务更晚退出。
                if (job === turn) setStreaming(false)
            }
        }
        return turn.start()
    }

    private val ioMutex = Mutex()

    @Volatile
    private var approvalDeferred: CompletableDeferred<ApprovalDecision>? = null

    @Volatile
    private var questionDeferred: CompletableDeferred<String?>? = null

    /**
     * 本会话内已放行的 shell 执行。
     *
     * 只在内存里，换会话/重启即失效 —— 用户点的是「本会话允许」，不是「永久放行」。
     * 永久放行对 shell 来说风险不对等：一条 `rm -rf` 就能把工作空间清空。
     */
    private val sessionApproved = mutableSetOf<String>()

    init {
        /*
         * 工具集先于引擎构造（AppContainer 里的顺序相反），所以这里做后置注册。
         *
         * **只在通道还空着时注册。**
         *
         * 这个通道是全局单例（`ToolRegistry` 的工具只认识它一个），而容器里有两个
         * 引擎实例：主引擎和 QQ 桥接引擎。后构造的会覆盖先注册的 handler ——
         * 于是主引擎调用 `ask_user` 时，问题被塞进另一个引擎的 `_question`，
         * 用户眼前的界面永远等不到弹窗，五分钟后工具返回「用户没有回答」。
         * 真机表现就是「工具没有弹窗、ask_user 没有选择页面」。
         */
        if (promptChannel != null && promptChannel.handler == null) {
            promptChannel.handler = { q -> awaitUserAnswer(q) }
        }
    }

    /** 生成开始/结束的回调，供前台服务启停 */
    var onStreamingChanged: ((Boolean) -> Unit)? = null

    /**
     * 每次真正开始跑一个工具时回调一次（参数是给用户看的一句话）。
     *
     * 用途只有一个：让前台服务的通知写上「正在读字幕」而不是一直「正在生成」。
     * 手表上用户不会盯着屏幕等，通知栏是他唯一能确认「还在动」的地方。
     */
    var onToolStarted: ((String) -> Unit)? = null

    // ---------------- 会话 ----------------

    suspend fun open(conversationId: String) {
        /*
         * 正在这个会话里生成时被再次「打开」，不能把生成掐掉。
         *
         * 真实场景：用户发完话退回列表，过一会儿又想接着看，点了「继续写」。
         * 旧实现在这里无条件 cancelRunning —— 请求被取消，那段回复永远写不出来，
         * 磁盘上只剩用户自己那条消息，看起来就像「消息只发到了本地」。
         * 引擎里的会话本来就是它，直接返回即可（界面会订阅到正在流式的内容）。
         */
        if (_conversation.value?.id == conversationId && job?.isActive == true) return

        cancelRunning(silent = true)
        val sc = store.load(conversationId) ?: run {
            Logx.w(TAG, "会话不存在：$conversationId")
            return
        }
        showConversation(sc)
    }

    private fun showConversation(sc: StoredConversation) {
        if (_conversation.value?.id != sc.meta.id) sessionApproved.clear()
        _live.value = LiveDelta()
        _banner.value = null
        _conversation.value = sc.meta
        setHistory(sc.messages, perfProvider().historyLoadLimit)
        // 记忆压缩点从会话里恢复：冷启动后不能把压过的历史再发一遍
        contextStart = sc.meta.tavernTurn.coerceIn(0, sc.messages.size)
    }

    private fun setHistory(history: List<ChatMessage>, limit: Int) {
        if (history.size > limit) {
            droppedPrefix = history.dropLast(limit)
            _messages.value = history.takeLast(limit)
        } else {
            droppedPrefix = emptyList()
            _messages.value = history
        }
    }

    /** 记忆压缩点（相对完整消息的下标），给界面显示"从第几条之后开始记" */
    fun contextCut(): Int = contextStart

    /** 供 UI 使用：先停掉正在跑的生成，再开一个新会话 */
    suspend fun newConversation(
        settings: AppSettings,
        scene: String = com.dshwatch.domain.roleplay.Scenes.CODING,
    ): Conversation {
        cancelRunning(silent = true)
        return startNew(settings, scene = scene)
    }

    /**
     * 创建一个新会话。
     *
     * ⚠️ 这里**绝对不能**再调用 stop()/cancelRunning()。
     * [runSend] 在「当前没有会话」时会调用本方法，而此刻正在运行的 job 就是 runSend 自己，
     * 一旦取消就会把自己杀掉——表现为「全新安装后第一条消息点发送毫无反应」。
     * 这个 bug 真实存在过，删除前请先确认 [runSend] 的调用链。
     */
    /**
     * 创建一个新会话。
     *
     * [scene] / [roleCardId]：角色扮演与写作场景要把「这张卡」钉在会话上，
     * 之后每次发消息都靠它重建系统提示。编程场景两者都留空。
     * 用带默认值的追加参数，是为了不惊动现有的 15 处调用点与单测。
     */
    suspend fun startNew(
        settings: AppSettings,
        scene: String = com.dshwatch.domain.roleplay.Scenes.CODING,
        roleCardId: String = "",
        title: String = "",
    ): Conversation {
        val p = settings.activeProvider
        /*
         * DSH 的会话活在电脑上。
         *
         * 新建对话时接着供应商上记着的那个远端会话，而不是每次 create 一个新的 ——
         * 否则用户在电脑上明明有一个跑在项目目录里的会话，手表这边却每次都在
         * 空目录里开一个，模型第一句话就是「工作目录是空的」。
         * 想从零开始，在供应商页解除绑定即可。
         */
        val remote = if (p?.isDshServer == true) p.lastRemoteSession else ""
        val effectiveTitle = title.ifBlank { "新对话" }
        val conv = ConversationStore.newConversation(
            providerId = p?.id.orEmpty(),
            model = p?.defaultModel.orEmpty(),
            presetId = p?.presetId ?: settings.activePresetId,
            title = effectiveTitle,
            remoteSessionId = remote,
        ).copy(
            scene = com.dshwatch.domain.roleplay.Scenes.of(scene),
            roleCardId = roleCardId,
        )
        // ⚠️ 这里**不落盘**。
        //
        // 旧实现每点一次「新建对话」就 store.create 一条，结果是：用户连着点几下，
        // 会话列表里就堆起一串同名、点开什么都没有的「新对话」——
        // 列表不再是「聊过什么」，而变成了「点过几次加号」。
        //
        // 真正落盘的时机是**第一条消息写下来的时候**（见 runSend 的持久化点），
        // 一个没说过话的会话本来也不该在列表里占位置。
        _conversation.value = conv
        _messages.value = openingMessages(conv, settings)
        droppedPrefix = emptyList()
        // 新会话从头开始算上下文，否则上一轮的记忆压缩点会带着走
        contextStart = 0
        _live.value = LiveDelta()
        _banner.value = null
        // 新会话不继承上一个会话的 shell 放行
        sessionApproved.clear()
        return conv
    }

    /**
     * 新会话的初始消息：插件预设可能带来一句开场白，其余情况是空列表。
     *
     * 它是一条**真实的 assistant 消息** —— 进上下文、进导出、进搜索。
     * 做成真实消息而不是界面上的假气泡，是为了让模型在下一轮看得见
     * 「自己刚才说过什么」；假气泡会让它显得失忆，用户一问「你刚才说的
     * 第二点是什么」就露馅。
     *
     * 只在编程场景插：酒馆与写作的开场由角色卡 / 写作卡决定，
     * 两边都插会让一次新建冒出两句开场。
     */
    private fun openingMessages(conv: Conversation, settings: AppSettings): List<ChatMessage> {
        if (conv.scene != com.dshwatch.domain.roleplay.Scenes.CODING) return emptyList()
        val opening = com.dshwatch.domain.plugin.PluginPresets
            .openingOf(conv.presetId, settings)
            .trim()
        if (opening.isEmpty()) return emptyList()
        return listOf(
            ChatMessage(
                id = Ids.new(),
                role = Role.ASSISTANT,
                content = opening,
                createdAt = System.currentTimeMillis(),
                model = conv.model,
                providerId = conv.providerId,
            ),
        )
    }

    suspend fun deleteConversation(id: String) {
        if (_conversation.value?.id == id) {
            val running = job
            cancelRunning(silent = true)
            running?.join()
            _conversation.value = null
            _messages.value = emptyList()
            droppedPrefix = emptyList()
            _live.value = LiveDelta()
        }
        store.delete(id)
    }

    /** 只改本会话使用的模型，不影响供应商默认值 */
    suspend fun overrideModel(model: String) {
        val settings = settingsRepo.current()
        val existing = _conversation.value
        /*
         * 还没有会话时也要生效。
         *
         * 新对话页（列表里没有可续的会话）上切模型，原来这里是 `?: return` ——
         * 点了没反应，发出去用的还是供应商默认模型，和"表面上换了"是同一件事。
         * 这里建一个不落盘的会话壳，等第一条消息落盘时把 model 一起写进去
         * （与 [startNew] 的约定一致：空对话不进列表）。
         */
        val conv = existing ?: startNew(settings, scene = settings.useScene)
        val updated = conv.copy(model = model, updatedAt = System.currentTimeMillis())
        _conversation.value = updated
        if (existing != null) persist(updated)
    }

    suspend fun deleteMessage(messageId: String) {
        if (job?.isActive == true) return
        val conv = _conversation.value ?: return
        // 一轮的提问和前几次工具调用可能位于渲染窗口之外。
        val history = snapshotMessages()
        val index = history.indexOfFirst { it.id == messageId }
        if (index < 0) return
        var start = index
        var end = index + 1
        while (start > 0 && history[start].continuesTurnAfter(history[start - 1])) start--
        while (end < history.size && history[end].continuesTurnAfter(history[end - 1])) end++

        val remaining = history.toMutableList().apply { subList(start, end).clear() }
        // 只扣除压缩点之前被删的记录，保留未压缩的后续对话。
        contextStart -= (contextStart - start).coerceIn(0, end - start)
        val updated = conv.copy(messageCount = remaining.size, tavernTurn = contextStart)
        _conversation.value = updated
        setHistory(remaining, maxOf(_messages.value.size, perfProvider().historyLoadLimit))
        persist(updated)
    }

    suspend fun refreshConversation() {
        val id = _conversation.value?.id ?: return
        store.load(id)?.let { _conversation.value = it.meta }
    }

    // ---------------- 发送 ----------------

    /**
     * 发一条消息。
     *
     * @return 是否真的进入了发送队列。false 只有两种情况：内容为空、或上一轮
     *   还在生成。**调用方要据此决定「要不要关掉输入页」** —— 以前它返回 Unit，
     *   输入页无论如何都会关掉，于是用户在生成期间打的字被静默吞掉：
     *   界面看起来像发出去了，会话里却没有这条消息。
     */
    fun send(text: String, attachments: List<com.dshwatch.domain.model.Attachment> = emptyList()): Boolean {
        val trimmed = text.trim()
        // 只传文件不写字是合法用法（「这份合同有什么风险」），所以附件也算内容
        if (trimmed.isEmpty() && attachments.isEmpty()) return false

        /*
         * 斜杠命令先于一切。
         *
         * 放在「正在生成」的判定之前：压缩命令本来就不发请求，没必要等生成结束；
         * 反过来，如果让它落到后面，用户在生成期间打 `/compact` 会看到
         * 「正在生成中，先停止」—— 一个不联网的命令被拒，很费解。
         */
        if (attachments.isEmpty()) {
            CompactCommand.parse(trimmed)?.let { return handleCompact(it) }
        }

        if (job?.isActive == true) {
            _banner.value = Banner("正在生成中，先停止或等待完成")
            return false
        }
        return launchTurn {
            /*
             * 出图 / 出视频模型走另一条链。
             *
             * 判定放在这里而不是界面上：三个入口（输入页、快捷选项、重发）
             * 都汇聚到 send()，判一次就都对了；让每个入口各自判，
             * 迟早漏一个 —— 漏掉的那个会对着 image 模型发 /chat/completions，
             * 拿回一句「我是 image 模型，请用 /v1/images/generations」。
             */
            val kind = mediaKindOfActiveModel()
            if (kind != null) {
                if (attachments.isNotEmpty()) {
                    _banner.value = Banner("当前是出图/出视频模型，附件不会参与生成")
                }
                runMediaSend(trimmed, kind, reuseUserMessage = false)
            } else {
                runSend(trimmed, regenerateOf = "", attachments = attachments)
            }
        }
    }

    /**
     * 执行 `/compact`。
     *
     * 返回 **true**：命令确实被处理了。调用方一律是
     * `if (send(...)) 关掉输入页`，返回 false 会让输入页以为「没发出去」
     * 而停在原地，用户看到 `/compact` 卡在输入框里 —— 明明已经生效了。
     */
    private fun handleCompact(parsed: CompactCommand.Parsed): Boolean {
        when (parsed) {
            is CompactCommand.Parsed.Set -> {
                compactRatio = parsed.ratio
                _banner.value = Banner(CompactCommand.describe(parsed.ratio))
            }

            CompactCommand.Parsed.Reset -> {
                compactRatio = null
                _banner.value = Banner("已恢复设置里的折叠阈值")
            }

            is CompactCommand.Parsed.Invalid -> _banner.value = Banner(parsed.message)
            CompactCommand.Parsed.Help -> _banner.value = Banner(CompactCommand.help)
        }
        return true
    }

    /** 当前生效的折叠阈值：手动压缩优先，其次设置项 */
    private fun foldRatioNow(settings: AppSettings): Float = compactRatio ?: settings.contextFoldRatio

    /**
     * 主动发言：在没有用户消息的情况下，让她说一轮。
     *
     * 和 [send] 的区别只有两点：不追加用户消息、额外带一段只存在于请求里的提示。
     * 其余（历史、记忆、系统提示、落盘）完全一样 —— 这样"她主动说的那句话"
     * 和"她回你的那句话"在数据上没有任何特殊之处，历史、搜索、导出都不用改。
     *
     * @param providerId / @param model 养鱼设置里指定的那家（空 = 当前活动供应商）
     * @return false 表示这一轮没排上（上一轮还在生成）
     */
    fun proactive(hint: String, providerId: String = "", model: String = ""): Boolean {
        if (job?.isActive == true) return false
        return launchTurn {
            runSend(
                proactiveHint = hint,
                providerId = providerId,
                modelOverride = model,
            )
        }
    }

    /** 当前选中的模型若是出图 / 出视频模型，返回类型；文本模型返回 null */
    private suspend fun mediaKindOfActiveModel(): MediaKind? {
        val settings = settingsRepo.current()
        val provider = settings.activeProvider ?: return null
        if (provider.type != ProviderType.OPENAI_COMPAT) return null
        // 会话级模型优先，否则顶栏切到 image 模型后仍按文本模型发请求
        val model = _conversation.value?.model.orEmpty()
            .takeIf { m -> m.isNotBlank() && (provider.models.isEmpty() || m in provider.models) }
            ?: provider.defaultModel.ifBlank { provider.models.firstOrNull().orEmpty() }
        return MediaModels.kindOf(model)
    }

    /**
     * 重新生成某条助手消息。
     *
     * 旧回答不丢：它被存成这一轮的一个版本，生成完可以 `‹ 1/3 ›` 翻回去。
     * 之前是直接 `take(index)` 把它连同之后的消息一起扔掉 —— 用户想问
     * 「还是上一个说法好」，只能再生成一次碰运气。
     *
     * 「之后的消息」仍然丢弃：重新生成改变了下文的前提，留着会接不上。
     */
    fun regenerate(assistantMessageId: String) {
        if (job?.isActive == true) {
            _banner.value = Banner("正在生成中")
            return
        }
        val list = _messages.value
        val index = list.indexOfFirst { it.id == assistantMessageId }
        if (index < 0) return
        val target = list[index]
        val parent = target.parentId
        val kept = list.take(index)
        // 已有的版本在前，当前内容在后 —— 第一次重新生成时 versions 是空的
        val versions = target.versions.ifEmpty { listOf(target.snapshot()) }
        val media = target.media.firstOrNull()
        launchTurn {
            if (media != null && media.prompt.isNotBlank()) {
                // 媒体消息没有「父消息」概念：用户那条提示还在 kept 里，直接复用，
                // 否则会多出一条一模一样的用户消息
                _messages.value = kept
                runMediaSend(media.prompt, media.kind, reuseUserMessage = true)
            } else {
                runSend(
                    regenerateOf = parent,
                    existingHistory = kept,
                    branchVersions = versions,
                )
            }
        }
    }

    /**
     * 继续生成：把最后一条回答接着往下写。
     *
     * 协议上就是「历史停在一条 assistant 消息上」—— 模型看到的最后一句话是
     * 自己说的半截内容，自然会接着说。不需要额外的 prefix 字段，OpenAI 兼容
     * 端点与 DeepSeek 都接受这种写法。
     *
     * 只允许最后一条：中间那条「继续」会让它后面的问答全部作废，
     * 用户点的是续写，不该顺手删掉半段对话。
     */
    fun continueGeneration(messageId: String) {
        if (job?.isActive == true) {
            _banner.value = Banner("正在生成中")
            return
        }
        val list = _messages.value
        val index = list.indexOfFirst { it.id == messageId }
        if (index < 0 || index != list.lastIndex) {
            _banner.value = Banner("只能续写最后一条回答")
            return
        }
        val target = list[index]
        if (target.role != Role.ASSISTANT || target.isStreaming) return
        if (target.content.isBlank() && target.reasoning.isBlank()) return
        launchTurn {
            runSend(
                existingHistory = list.dropLast(1),
                regenerateOf = target.parentId,
                continuation = target,
            )
        }
    }

    /**
     * 编辑一条已发出的提问，然后用它重跑。
     *
     * 语义与重新生成一致：这条提问之后的内容全部作废（它们回答的是旧问题）。
     * 提问本身留着原 id，用户那条消息不会在列表里跳位置。
     */
    fun editMessage(messageId: String, newText: String) {
        val text = newText.trim()
        if (text.isEmpty()) return
        if (job?.isActive == true) {
            _banner.value = Banner("正在生成中")
            return
        }
        val list = _messages.value
        val index = list.indexOfFirst { it.id == messageId }
        if (index < 0) return
        val target = list[index]
        if (target.role != Role.USER) return
        val edited = target.copy(
            content = text,
            createdAt = System.currentTimeMillis(),
        )
        val kept = list.take(index) + edited
        launchTurn {
            runSend(regenerateOf = edited.id, existingHistory = kept)
        }
    }

    /**
     * 切到某一版回答。
     *
     * 只换内容、思考与用量，不动消息 id 与位置 —— 版本是同一条消息的几种说法，
     * 切完继续提问，上下文用的就是切过去的那一版。
     */
    fun switchVersion(messageId: String, index: Int) {
        if (job?.isActive == true) {
            _banner.value = Banner("正在生成中")
            return
        }
        val conv = _conversation.value ?: return
        val list = _messages.value
        val pos = list.indexOfFirst { it.id == messageId }
        if (pos < 0) return
        val msg = list[pos]
        val version = msg.versions.getOrNull(index) ?: return
        if (index == msg.versionIndex) return
        val updated = msg.copy(
            content = version.content,
            reasoning = version.reasoning,
            usage = version.usage,
            status = version.status,
            model = version.model.ifBlank { msg.model },
            versionIndex = index,
            error = if (version.status == MessageStatus.ERROR) msg.error else "",
        )
        _messages.value = list.toMutableList().also { it[pos] = updated }
        appScope.launch { runCatching { persist(conv, _messages.value) } }
    }

    /** 用户主动点「停止」 */
    fun stop() = cancelRunning(silent = false)

    private val queueLock = kotlinx.coroutines.sync.Mutex()

    suspend fun enqueueTask(text: String): String {
        val goal = text.trim().ifEmpty { return "请填写任务目标" }
        val settings = settingsRepo.current()
        val provider = settings.activeProvider ?: return "请先配置渠道"
        if (settings.agentMode == AgentMode.OFF || provider.type != ProviderType.OPENAI_COMPAT ||
            provider.defaultModel.isBlank() || MediaModels.kindOf(provider.defaultModel) != null || toolRegistry().tools.isEmpty()) {
            return "请先选择支持工具的对话模型并开启 Agent"
        }
        val book = store.tasks.load()
        val conv = ConversationStore.newConversation(provider.id, provider.defaultModel, settings.activePresetId, autoTitle(goal))
        val msg = ConversationStore.newMessage(Role.USER, goal, model = conv.model, providerId = provider.id)
        store.save(StoredConversation(conv, listOf(msg)))
        store.tasks.save(AgentTask(msg.id, conv.id, goal.take(72), provider.id, conv.model, book.budget,
            state = TaskState.QUEUED, detail = "等待执行"))
        appScope.launch {
            queueLock.withLock {
                job?.join()
                if (store.tasks.book.value.tasks.none { it.id == msg.id && it.state == TaskState.QUEUED }) return@withLock
                val result = runCatching { resumeTask(msg.id) }.getOrElse { "请检查会话后手动继续" }
                if (result == "已打开原会话") job?.join()
                else store.tasks.book.value.tasks.find { it.id == msg.id && it.state == TaskState.QUEUED }?.let {
                    store.tasks.save(it.copy(state = TaskState.PAUSED, detail = result))
                }
            }
        }
        return "已加入队列"
    }

    fun stopTask(id: String) {
        if (store.tasks.book.value.tasks.any { it.id == id && it.state.active && it.conversation == _conversation.value?.id }) stop()
    }

    fun pauseTask(id: String) {
        if (store.tasks.book.value.tasks.any { it.id == id && it.state.active && it.conversation == _conversation.value?.id }) {
            cancelRunning(silent = true)
            _banner.value = Banner("任务已暂停，可从任务中心继续")
        }
    }

    suspend fun resumeTask(id: String, replan: Boolean = false, verified: Boolean = false): String {
        if (job?.isActive == true) return "请先暂停当前任务"
        val book = store.tasks.load()
        val task = book.tasks.firstOrNull { it.id == id } ?: return "任务已移除"
        if (task.state.terminal || task.state.active) return "任务状态已改变"
        if (task.pendingTool.isNotEmpty() && !verified) return "请先核实 ${task.pendingTool} 的执行结果"
        val settings = settingsRepo.current()
        val provider = settings.activeProvider
        if (provider == null || provider.id != task.provider) return "请切回原供应商后继续"
        if (settings.agentMode == AgentMode.OFF) return "请先开启 Agent 模式"
        val resumed = task.copy(budget = book.budget)
        resumed.limit(provider)?.let { return "$it，请检查预算和渠道单价" }
        val stored = store.load(task.conversation) ?: return "原会话已删除或不可读"
        val origin = stored.messages.lastOrNull { it.role == Role.USER }
        if (origin?.id != id) return "原会话已有新指令或原消息已删除，不能直接续作"
        if (job?.isActive == true) return "请先暂停当前任务"
        if (store.tasks.book.value.tasks.find { it.id == id } != task) return "任务状态已改变"
        sessionApproved.clear()
        val restored = stored.messages.map { message ->
            if (message.parentId != id || message.toolCalls.all { it.isSettled }) message
            else message.copy(toolCalls = message.toolCalls.map { call ->
                if (call.isSettled) call else call.copy(status = ToolStatus.SKIPPED,
                    result = if (call.status == ToolStatus.RUNNING) "上次执行中断，结果未知，请先核实再决定下一步" else "上次未执行")
            })
        }
        showConversation(stored.copy(messages = restored))
        val started = launchTurn {
            runSend(regenerateOf = id, providerId = task.provider, modelOverride = task.model,
                resume = resumed, replan = replan)
        }
        return if (started) "已打开原会话" else "请先暂停当前任务"
    }

    fun dismissBanner() {
        _banner.value = null
    }

    /** 界面上的审批按钮回调 */
    fun resolveApproval(decision: ApprovalDecision) {
        approvalDeferred?.complete(decision)
    }

    /**
     * 取消当前生成。
     * 只做「取消 + 把已经流出来的内容落盘」，不再调用任何会二次触发取消的公开方法，
     * 避免出现 runSend → startNew → stop → cancel 自己的循环。
     */
    @Synchronized
    private fun cancelRunning(silent: Boolean) {
        val j = job
        val wasRunning = j != null && j.isActive
        job = null
        // 如果正在等审批，先放行一个「拒绝」，让挂起的协程能正常退出
        approvalDeferred?.complete(ApprovalDecision.DENY)
        approvalDeferred = null
        _approval.value = null
        // 正在等用户回答 ask_user 的情况同理：不唤醒的话协程会一直挂着
        questionDeferred?.complete(null)
        questionDeferred = null
        _question.value = null
        if (wasRunning) {
            backends.cancelAll()
            j?.cancel(CancellationException(if (silent) "pause" else "stop"))
        }

        val live = _live.value
        val convId = _conversation.value?.id
        if (live.messageId.isNotEmpty() && convId != null) {
            appScope.launch {
                finalize(
                    conversationId = convId,
                    messageId = live.messageId,
                    text = live.text,
                    reasoning = live.reasoning,
                    status = MessageStatus.STOPPED,
                    usage = null,
                    error = "",
                )
            }
        }

        setStreaming(false)
        _live.value = LiveDelta()
        if (!silent && wasRunning) _banner.value = Banner("已停止生成")
    }

    /**
     * `ask_user` 的落地实现：把问题交给界面，然后挂起等待。
     *
     * 为什么要超时：用户完全可能看完问题就去干别的了。任务不能永远挂着占住引擎
     * （那样「停止」按钮也点不动），所以到点就返回 null，由工具转成
     * 「用户没有回答」，让模型自己决定是继续猜还是收尾。
     */
    private suspend fun awaitUserAnswer(q: PendingQuestion): String? {
        val deferred = CompletableDeferred<String?>()
        questionDeferred = deferred
        _question.value = q
        return try {
            withTimeoutOrNull(QUESTION_TIMEOUT_MS) { deferred.await() }
        } finally {
            questionDeferred = null
            _question.value = null
        }
    }

    /** 用户在弹窗里提交了回答 */
    fun answerQuestion(text: String) {
        questionDeferred?.complete(text.trim())
    }

    /** 用户选择「跳过这题」：给一个空回答，让模型自己挑个默认值继续 */
    fun skipQuestion() {
        questionDeferred?.complete("")
    }

    /**
     * 兜底：runSend 里任何没被捕获的异常都转成界面提示。
     * 没有这层的话，协程异常会被 SupervisorJob 吞掉，用户看到的就是「点了发送没反应」。
     */
    private suspend fun guardedRun(block: suspend () -> Unit) {
        val owner = currentCoroutineContext()[Job]
        synchronized(this) {
            if (job !== owner) return
            setStreaming(true)
        }
        try {
            block()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Logx.e(TAG, "发送流程异常", t)
            _live.value = LiveDelta()
            _banner.value = Banner("发送失败：${t.javaClass.simpleName}\n${t.message.orEmpty().take(200)}")
        }
    }

    // ---------------- 媒体生成（图 / 视频） ----------------

    /**
     * 出图 / 出视频。
     *
     * 和 [runSend] 的差别只在「怎么拿到结果」：那边是一个字节流，这边是一次 HTTP 返回
     * 或一个异步任务。**消息模型完全一样** —— 两条消息（用户 + 助手），助手消息上挂
     * [MediaRef]。这样列表渲染、落盘、删除、重发都不需要为媒体写第二套逻辑。
     *
     * @param reuseUserMessage 重新生成时为 true：用户那条提示已经在列表里，不再追加
     */
    private suspend fun runMediaSend(
        text: String,
        kind: MediaKind,
        reuseUserMessage: Boolean,
    ) {
        val settings = settingsRepo.current()
        val provider = settings.activeProvider
        if (provider == null) {
            _banner.value = Banner("还没有配置供应商，请到「供应商」里新增一个")
            return
        }
        /*
         * 出图 / 出视频也用会话级模型：顶栏切到某个 image 模型之后，
         * 该走的是那个模型，而不是供应商的默认对话模型。
         */
        val model = _conversation.value?.model.orEmpty()
            .takeIf { m -> m.isNotBlank() && (provider.models.isEmpty() || m in provider.models) }
            ?: provider.defaultModel.ifBlank { provider.models.firstOrNull().orEmpty() }
        if (model.isBlank()) {
            _banner.value = Banner("供应商「${provider.name}」还没有选择模型")
            return
        }
        val api = mediaApi
        if (api == null) {
            _banner.value = Banner("当前版本没有可用的媒体通道")
            return
        }
        val key = keyStore.getApiKey(provider.id).orEmpty()
        if (key.isBlank()) {
            _banner.value = Banner("「${provider.name}」缺少 API Key，请到供应商设置里填写")
            return
        }

        var conv = _conversation.value ?: startNew(settings)
        val dir = java.io.File(mediaRoot(), conv.id).apply { mkdirs() }
        val parentId = if (reuseUserMessage) _messages.value.lastOrNull()?.id.orEmpty() else ""

        val userMsg = if (reuseUserMessage) {
            null
        } else {
            ConversationStore.newMessage(
                role = Role.USER,
                content = text,
                model = model,
                providerId = provider.id,
            )
        }

        val mediaId = Ids.new()
        val placeholder = MediaRef(
            id = mediaId,
            kind = kind,
            prompt = text,
            model = model,
            status = MediaStatus.PENDING,
        )
        val assistant = ConversationStore.newMessage(
            role = Role.ASSISTANT,
            content = "",
            status = MessageStatus.STREAMING,
            model = model,
            providerId = provider.id,
            parentId = userMsg?.id ?: parentId,
            media = listOf(placeholder),
        )

        if (conv.title.isBlank() || conv.title == "新对话") {
            val newTitle = autoTitle(text)
            val newWorkDir = if (conv.workDir.startsWith("${ConversationStore.WORKSPACE_ROOT_DIR}/")) {
                store.resolveUniqueWorkDir(conv.id, newTitle)
            } else {
                conv.workDir
            }
            conv = conv.copy(title = newTitle, workDir = newWorkDir)
        }
        conv = conv.copy(
            providerId = provider.id,
            model = model,
            updatedAt = System.currentTimeMillis(),
        )
        _conversation.value = conv
        _messages.value = _messages.value + listOfNotNull(userMsg) + assistant
        _banner.value = null
        runCatching { persist(conv) }

        val baseUrl = provider.normalizedBaseUrl()
        try {
            val remote = when (kind) {
                MediaKind.IMAGE -> api.generateImage(
                    baseUrl = baseUrl,
                    apiKey = key,
                    model = model,
                    prompt = text,
                    destDir = dir,
                    fileName = "$mediaId.png",
                )

                MediaKind.VIDEO -> api.generateVideo(
                    baseUrl = baseUrl,
                    apiKey = key,
                    model = model,
                    prompt = text,
                ) { pct, _ ->
                    patchMedia(assistant.id, mediaId) {
                        it.copy(
                            status = MediaStatus.RUNNING,
                            progress = pct,
                        )
                    }
                }
            }

            // 远端地址可能是签名链接（几小时后失效），必须先落盘
            val file = if (remote.startsWith("http")) {
                val target = java.io.File(dir, mediaId + guessExt(kind, remote))
                api.download(remote, target, key)
                target
            } else {
                java.io.File(remote)
            }
            val info = com.dshwatch.net.media.MediaProbe.of(file)

            patchMedia(assistant.id, mediaId) {
                it.copy(
                    url = remote.takeIf { u -> u.startsWith("http") }.orEmpty(),
                    path = file.absolutePath,
                    mime = info.mime.ifBlank { if (kind == MediaKind.VIDEO) "video/mp4" else "image/jpeg" },
                    width = info.width,
                    height = info.height,
                    durationMs = info.durationMs,
                    sizeBytes = file.length(),
                    status = MediaStatus.DONE,
                    progress = 100,
                    error = "",
                )
            }
            patchMessage(assistant.id) { it.copy(status = MessageStatus.DONE) }
        } catch (c: CancellationException) {
            patchMedia(assistant.id, mediaId) { it.copy(status = MediaStatus.CANCELED) }
            patchMessage(assistant.id) { it.copy(status = MessageStatus.STOPPED) }
            throw c
        } catch (t: Throwable) {
            val msg = (t as? DshError)?.describeForUser()
                ?: "${t.javaClass.simpleName}: ${t.message.orEmpty().take(200)}"
            patchMedia(assistant.id, mediaId) {
                it.copy(status = MediaStatus.FAILED, error = msg)
            }
            patchMessage(assistant.id) {
                it.copy(status = MessageStatus.ERROR, error = msg)
            }
            _banner.value = Banner(msg)
            Logx.w(TAG, "媒体生成失败 kind=$kind model=$model", t)
        } finally {
            runCatching {
                _conversation.value?.let { persist(it) }
            }
        }
    }

    /** 只改某条消息里的某个媒体（视频轮询每 1.5s 会调一次） */
    private fun patchMedia(messageId: String, mediaId: String, block: (MediaRef) -> MediaRef) {
        patchMessage(messageId) { m ->
            m.copy(media = m.media.map { if (it.id == mediaId) block(it) else it })
        }
    }

    private fun patchMessage(messageId: String, block: (ChatMessage) -> ChatMessage) {
        val cur = _messages.value
        val idx = cur.indexOfFirst { it.id == messageId }
        if (idx < 0) return
        _messages.value = cur.toMutableList().also { it[idx] = block(it[idx]) }
    }

    private fun guessExt(kind: MediaKind, url: String): String {
        val fromUrl = url.substringBefore('?').substringAfterLast('.', "")
        if (fromUrl.length in 2..5 && fromUrl.all { it.isLetterOrDigit() }) return ".$fromUrl"
        return if (kind == MediaKind.VIDEO) ".mp4" else ".png"
    }

    // ---------------- Agent 主循环 ----------------

    private suspend fun runSend(
        userText: String = "",
        regenerateOf: String = "",
        existingHistory: List<ChatMessage>? = null,
        attachments: List<com.dshwatch.domain.model.Attachment> = emptyList(),
        /**
         * 主动发言：这段提示只进请求，不落成一条用户消息。
         *
         * 见 [proactive]。为空表示普通的一轮对话。
         */
        proactiveHint: String? = null,
        /** 指定供应商（空 = 当前活动的那个）。养鱼的「默认使用 API」走这里 */
        providerId: String = "",
        /** 指定模型（空 = 供应商的默认模型） */
        modelOverride: String = "",
        /**
         * 续写目标：历史里**不含**它，请求时作为最后一条 assistant 补进去，
         * 生成结果写回同一个消息 id，界面上是「这段话接着变长」而不是新冒出一条。
         */
        continuation: ChatMessage? = null,
        /** 重新生成时已有的历史版本，成功后连同新回答一起写进消息 */
        branchVersions: List<com.dshwatch.domain.model.MessageVersion> = emptyList(),
        resume: AgentTask? = null,
        replan: Boolean = false,
    ) {
        val settings = settingsRepo.current()
        /*
         * 供应商选择：优先用调用方指定的那家。
         *
         * 主动发言发生在用户不在场的时候（早上七点），而"当前活动供应商"
         * 可能停在昨晚写代码用的那家。养鱼的设置里可以单独指一家；
         * 指定的那家被删了，就退回当前活动的，不要让整轮直接失败。
         */
        val provider = providerId.takeIf { it.isNotBlank() }
            ?.let { id -> settings.providers.firstOrNull { it.id == id } }
            ?: settings.activeProvider
        if (provider == null) {
            _banner.value = Banner("还没有配置供应商，请到「供应商」里新增一个")
            return
        }

        /*
         * 模型优先级：调用方指定 > 会话级选择 > 供应商默认值。
         *
         * 会话级那一档是顶栏的模型切换写的（[overrideModel] → `conv.model`）。
         * 以前这里只有 provider.defaultModel，于是顶栏显示换了、请求里还是旧模型；
         * 更糟的是下面 `conv.copy(model = model)` 会把会话的选择覆写回默认值，
         * 连顶栏都会自己退回去 —— 用户看到的就是「表面上换了」。
         *
         * 会话模型必须属于当前供应商才采用：换过供应商之后，旧供应商的模型名
         * 打过去只会换回 404 model not found。
         */
        val sessionModel = _conversation.value?.model.orEmpty()
            .takeIf { m -> m.isNotBlank() && (provider.models.isEmpty() || m in provider.models) }
        val model = modelOverride.ifBlank {
            sessionModel ?: provider.defaultModel.ifBlank { provider.models.firstOrNull().orEmpty() }
        }
        if (model.isBlank() && provider.requiresModel) {
            _banner.value = Banner("供应商「${provider.name}」还没有选择模型，请到「供应商」里选一个")
            return
        }

        var conv = _conversation.value ?: startNew(settings)
        /*
         * 老会话没有远端 id、但供应商上绑了一个：直接接上。
         *
         * 用户通常是「连上电脑 → 在供应商页选好会话 → 回聊天继续」，
         * 这时当前会话是绑定之前建的。不补这一步，他会以为绑定没生效。
         */
        if (provider.isDshServer && conv.remoteSessionId.isBlank() && provider.lastRemoteSession.isNotBlank()) {
            conv = conv.copy(remoteSessionId = provider.lastRemoteSession)
            _conversation.value = conv
        }
        val perf = perfProvider()

        val history = existingHistory ?: _messages.value

        /*
         * 场景：编程走完整 Agent，酒馆 / 写作走纯对话。
         *
         * 用 conv.scene 而不是 settings 里的当前场景 —— 会话的场景是**创建时定死的**，
         * 用户在别的会话里切到编程，不应该让正在进行的角色扮演突然长出一堆工具。
         * 场景字段为空的（老会话）一律按编程处理，行为与升级前完全一致。
         */
        val scene = com.dshwatch.domain.roleplay.Scenes.of(conv.scene)
        val isRoleplay = !com.dshwatch.domain.roleplay.Scenes.usesAgent(scene)
        val card = if (isRoleplay) {
            conv.roleCardId.takeIf { it.isNotBlank() }?.let { id ->
                runCatching { roleCard?.invoke(id) }.getOrNull()
            }
        } else {
            null
        }

        // 1) 追加用户消息（重新生成时不追加）
        val newUserMessage: ChatMessage?
        val workingList: List<ChatMessage>
        if (proactiveHint != null) {
            /*
             * 主动发言不追加用户消息。
             *
             * 提醒是"系统在她耳边说了一句"，不是对方发来一条 —— 落成用户消息
             * 会让下一轮历史里出现一句没人说过的话，模型之后还会引用它。
             */
            newUserMessage = null
            workingList = history
        } else if (regenerateOf.isEmpty()) {
            newUserMessage = ConversationStore.newMessage(
                role = Role.USER,
                content = userText,
                model = model,
                providerId = provider.id,
                attachments = attachments,
            )
            workingList = history + newUserMessage
        } else {
            newUserMessage = null
            workingList = history
        }

        // 2) 标题（用首条用户消息，不额外消耗 token）。主动发言没有用户消息，跳过
        if (proactiveHint == null && (conv.title.isBlank() || conv.title == "新对话")) {
            val seed = workingList.firstOrNull { it.role == Role.USER }?.content.orEmpty()
            if (seed.isNotBlank()) {
                val newTitle = autoTitle(seed)
                val newWorkDir = if (conv.workDir.startsWith("${ConversationStore.WORKSPACE_ROOT_DIR}/")) {
                    store.resolveUniqueWorkDir(conv.id, newTitle)
                } else {
                    conv.workDir
                }
                conv = conv.copy(title = newTitle, workDir = newWorkDir)
            }
        }
        conv = conv.copy(
            providerId = provider.id,
            model = model,
            updatedAt = System.currentTimeMillis(),
        )
        _conversation.value = conv
        _messages.value = workingList
        _live.value = LiveDelta()
        _banner.value = null

        // 持久化点：走到这里说明这是一次真实对话，会话该出现在列表里了。
        // 新建的会话就是靠这一句落盘的（startNew 刻意不落盘）。
        // 顺带把用户消息也立刻写进去 —— 以前要等 finalize，中途被杀就丢了。
        persist(conv, workingList)

        // 3) Agent 开关
        val registry = toolRegistry()
        /*
         * 养鱼是角色扮演，但**需要一个工具**：让她能约"待会儿来找你"。
         *
         * 这里不放全量工具面 —— 一旦她能读文件、跑脚本，聊天就变成了
         * 编程助手在扮演女朋友。白名单只有一个 `schedule_proactive`，
         * 其余场景（酒馆 / 写作）仍然一个工具都不给。
         */
        val fishScene = scene == com.dshwatch.domain.roleplay.Scenes.FISH
        val sceneTools = if (fishScene) {
            registry.tools.filter { it.name in FISH_TOOL_WHITELIST }
        } else {
            /*
             * 只在别的场景出现的工具，这里先剔掉。
             *
             * 判定用的是**会话的场景**，不是全局设置 —— 见 [AgentTool.onlyInScene]。
             */
            registry.tools.filter { it.onlyInScene == null || it.onlyInScene == scene }
        }
        val agentOn = (!isRoleplay && !forceAgentOff || (fishScene && sceneTools.isNotEmpty())) &&
            settings.agentMode != AgentMode.OFF &&
            provider.type == ProviderType.OPENAI_COMPAT &&
            sceneTools.isNotEmpty()
        if (resume != null) check(agentOn && provider.id == resume.provider && conv.id == resume.conversation) { "原任务的执行环境已变化" }
        /*
         * 工具表全量下发。
         *
         * 1.20 试过「常驻十几个 + 其余进目录、模型先 tool_search」，固定成本确实
         * 从一万八降到五千，但真机上模型会卡在这一步：先搜「构建」，再搜别的，
         * 或者搜到了却记不住「下一轮才生效」。省下的是 token，赔进去的是一整个
         * 任务。可用性优先，机制整体移除。
         */
        // 不再用 settings.maxAgentSteps 限制轮数：它和任务复杂度无关 ——
        // 读 8 个文件改 5 个文件的重构，20 步根本不够；而模型卡住时，
        // 20 步全是重复调同一个工具，白烧二十轮 token。
        // 真正会失控的是"原地打转"，交给 ProgressTracker 判断；这里的上限只防病态情况。
        // 养鱼最多四步：约时间 / 写动态各算一次工具调用，之后还要留两步说话。
        // 以前给 2 步，参数写错一次（模型很爱把 after_minutes 写成 "两小时"）
        // 就用光了 —— 工具报错、她一句话没说，用户在等一句"吃了吗"。
        // 仍然是有界的：4 步之内必然收口，不会在工具循环里转圈。
        val maxSteps = when {
            !agentOn -> 1
            fishScene -> 4
            else -> HARD_STEP_CEILING
        }
        val progressTracker = if (agentOn) ProgressTracker() else null

        // 插件：常驻段在这里算一次，路由段每轮现算（风神只在首轮插手）
        val plugins = PluginRegistry.from(settings)
        /*
         * 系统提示的三种来源，从上到下优先级递减：
         *  1. 角色扮演 / 写作：由卡面拼出来，**每轮重算**（改了卡立刻生效），
         *     长期记忆与命中的世界书条目也在这里一并注入；
         *  2. 编程：走原有的 buildSystemPrompt（预设 + 工具使用约定）；
         *  3. 插件追加段：只有编程场景才生效 —— 风神那类插件是给 Agent 用的，
         *     塞进角色对话只会污染人设。
         */
        val baseSystemPrompt = if (isRoleplay && card != null) {
            val memory = conv.roleCardId.takeIf { it.isNotBlank() }?.let { id ->
                runCatching { memoryReader?.invoke(id) }.getOrNull().orEmpty()
            }.orEmpty()
            val recent = workingList.takeLast(6).joinToString("\n") { it.content }
            if (scene == com.dshwatch.domain.roleplay.Scenes.WRITING) {
                com.dshwatch.domain.roleplay.TavernPrompt.buildWriting(
                    card, memory, recent, opening = card.greeting,
                )
            } else if (scene == com.dshwatch.domain.roleplay.Scenes.FISH) {
                // 养鱼：聊天形态 + 去鱼八股的文风铁律，见 FishPrompt 的注释
                com.dshwatch.domain.roleplay.FishPrompt.build(
                    card = card,
                    memory = memory,
                    extraLore = recent,
                    proactive = settings.fishProactive,
                    // 工具没下发时不许承诺"你可以自己约时间" —— 她会照着做，然后失败
                    schedule = agentOn,
                )
            } else {
                com.dshwatch.domain.roleplay.TavernPrompt.build(card, memory, recent)
            }
        } else {
            buildSystemPrompt(provider, settings, conv.workDir)
        }
        /*
         * 注入正文每轮重读一次。
         *
         * 不缓存：用户改完文件就希望下一句生效，而这是 20 来 KB 的本地读取。
         * 读失败当没有 —— 一段可选的强化内容不该让整轮对话发不出去。
         */
        val injectText = injectReader
            ?.let { read -> runCatching { read.invoke() }.getOrDefault("") }
            .orEmpty()
        val pluginCtx = PromptContext(settings = settings, workDir = conv.workDir, inject = injectText)
        val pluginPrompt = if (isRoleplay) {
            ""
        } else {
            runCatching { plugins.promptSuffix(pluginCtx) }.getOrDefault("")
        }
        /*
         * 身份覆盖走「前置 + 声明优先」，而不是删掉内置那句。
         *
         * 内置身份是预设的一部分，可能被用户自己填的 systemPrompt 覆盖过；
         * 在这里做字符串替换等于猜它的位置和措辞。前置一段强指令
         * （"以下述身份为准，后文与之冲突时以此为准"）在实测里更稳，
         * 而且插件被关掉时能干净地退回原样。
         */
        val identity = if (isRoleplay) null else runCatching {
            plugins.identityOverride(pluginCtx)
        }.getOrNull()
        val baseWithIdentity = if (identity.isNullOrBlank()) {
            baseSystemPrompt
        } else {
            identity + "\n\n（以上述身份为准；后文若与本段冲突，以本段为准）\n\n" + baseSystemPrompt
        }
        val systemPrompt = if (pluginPrompt.isBlank()) {
            baseWithIdentity
        } else {
            baseWithIdentity + "\n\n" + pluginPrompt
        }
        // 首轮路由靠它判任务类型。取**第一条**用户消息而不是最后一条：
        // 风神的语义是"这个会话在干什么"，而不是"这一句在说什么"
        val firstUserMessage = workingList.firstOrNull { it.role == Role.USER }?.content.orEmpty()
        val apiKey = if (provider.accountAuth) {
            keyStore.getDeepSeekToken().orEmpty()
        } else {
            keyStore.getApiKey(provider.id).orEmpty()
        }
        val token = keyStore.getServerToken(provider.id).orEmpty()

        /*
         * 长期记忆压缩之后，只把「压缩点之后」的消息发给模型。
         *
         * contextStart 是相对**完整消息**的下标（含被渲染窗口裁掉的前缀），
         * 而 workingList 末尾可能刚追加了这次的用户消息 —— 所以要把两者对齐：
         * 前缀长度 + workingList 才是一次请求的真实消息序列。
         *
         * 只在角色扮演场景生效：编程场景的历史里混着 tool_calls 组，
         * 从中间切会破坏配对（TurnSanitizer 虽能补占位，但那是兜底不是常态）。
         */
        val fullSeq = if (droppedPrefix.isEmpty()) workingList else droppedPrefix + workingList
        val fromIndex = if (isRoleplay) contextStart.coerceIn(0, fullSeq.size) else 0
        /*
         * 附件正文按 id 预读一次。
         *
         * 放在这里而不是 toTurns 里现场读，是因为 turns 的构建每轮都要走一遍，
         * 同一个附件会被重复读；也不能用 withContext(Dispatchers.IO) 包起来 ——
         * 测试用 runTest 的虚拟时间，切到真实调度器会卡在别的线程上等不到结果。
         * 单文件最多 6 万字，一次同步读在几毫秒内，且只发生在带附件的消息上。
         */
        val contextMessages = fullSeq.subList(fromIndex, fullSeq.size)
        val attachTexts: Map<String, String> = contextMessages.asSequence().flatMap { it.attachments }
            .filter { it.ok && it.kind != com.dshwatch.domain.model.AttachmentKinds.IMAGE }
            .associate { it.id to com.dshwatch.data.attachment.AttachmentStore.readText(it) }
        var turns: List<ChatTurn> = contextMessages.flatMap { it.toTurns(attachTexts) }
        if (resume != null && resume.state != TaskState.QUEUED) {
            val mode = if (replan) "根据已有结果重新制定计划" else "从最后一个已确认的步骤继续"
            val uncertain = resume.pendingTool.takeIf { it.isNotBlank() }?.let { "工具 $it 的结果未确认，请先核实。" }.orEmpty()
            val hint = "$mode。$uncertain 已完成的操作不要重复执行，无法确认时询问我。"
            val last = turns.lastOrNull()
            turns = if (last?.role == "user") turns.dropLast(1) + last.copy(content = last.content + "\n\n" + hint)
                else turns + ChatTurn(role = "user", content = hint)
        }
        /*
         * 续写：把那条半截回答作为最后一条 assistant 补进请求。
         *
         * 它不在 workingList 里（列表里由 placeholder 顶替同一个 id，界面上才会
         * 接着变长而不是多一条），但模型必须看见「自己刚才说到哪」，
         * 否则它会从头再答一遍。
         */
        if (continuation != null && continuation.content.isNotBlank()) {
            turns = turns + ChatTurn(
                role = "assistant",
                content = continuation.content,
                reasoning = continuation.reasoning,
            )
        }
        /*
         * 主动发言的提示：**只进请求，不进消息列表**。
         *
         * 用 user 角色而不是 system：多数兼容端点只接受开头一条 system，
         * 半路再塞一条要么被忽略、要么直接 400。代价是模型可能把它当成
         * 对方说的话 —— 所以提示本身的措辞已经说明"对方看不到这条"，
         * 并且禁止它把这件事说出口（见 FishProactive.hint）。
         */
        if (proactiveHint != null) {
            turns = turns + ChatTurn(role = "user", content = proactiveHint)
        }
        /*
         * 养鱼：把「只发话、不写过程」压到**消息序列的最末尾**。
         *
         * 系统提示再长也在这一轮开头，而模型对"刚刚读到的那句话"依从度最高。
         * `FishPrompt` 里已经有同样的要求，这里只是把它挪到离生成最近的位置：
         * 提示拉住大多数，这条兜住"读过后被几百字人设冲淡"的。
         *
         * 不落库 —— 每轮请求重新拼，历史里不会留下这句注记。
         * 只加在养鱼：编程场景的思考本来就该出现在工作流里，不该被这句话压掉。
         */
        if (fishScene && turns.isNotEmpty() && turns.last().role == "user") {
            val last = turns.last()
            turns = turns.dropLast(1) + last.copy(
                content = last.content.trimEnd() +
                    "\n\n（后台注记，不必回应：这一轮只输出你实际要发出去的话。" +
                    "不要写你挑句子、数条数、判断发不发的思考过程，也不要写\"发了\"\"就这些\"。）",
            )
        }
        val canTakeImages = provider.acceptsImages(model)
        if (!canTakeImages) {
            if (turns.lastOrNull()?.images?.isNotEmpty() == true) {
                _banner.value = Banner("当前模型（$model）读不了图，图片没有发出去；切到视觉模型再试")
            }
            turns = turns.map { turn ->
                if (turn.images.isEmpty()) turn else turn.copy(
                    images = emptyList(),
                    content = turn.content.ifBlank { "（图片未发送：当前模型不支持图片输入）" },
                )
            }
        }
        // 用户在这次任务里拒绝过的工具：后续同一工具不再弹窗，直接静默拒绝
        val deniedTools = mutableSetOf<String>()
        val deferredCloud = mutableSetOf<String>()
        // 已经把「被拒绝」回灌给模型一次；如果再被拒一次就收手，避免无限循环
        var denialFedBack = false

        // 这一轮里有几条用户消息：等于 1 才是「第一轮」，服务端标题只在第一轮要
        val conversationUserTurns = workingList.count { it.role == Role.USER }
        var titleAsked = false

        var failure: DshError? = null
        var usedSteps = 0
        var lastMessageId = ""
        var awaitingMoreSteps = false

        /*
         * 声明式插件给的工具面约束：整个任务生效，不随轮次变化。
         *
         * 在循环外算一次，而不是每轮重算：它只依赖 settings 和已启用的插件，
         * 两者在这个任务期间都不会变。更重要的是 —— 每轮重算意味着
         * 某轮算出来不一样时，模型会看到工具表在任务中途变来变去，
         * 那比一开始就没有这个工具更让人困惑。
         */
        val pluginDenied = plugins.deniedTools(settings)
        val pluginOnly = plugins.allowOnlyTools(settings)
        val pluginConfirm = plugins.confirmTools(settings)

        /*
         * 白名单里一个工具名都对不上时，按「没写」处理，而不是按「全禁」。
         *
         * 工具名有四十多个，`web_search` 写成 `webs_search` 是很常见的失误。
         * 照字面执行白名单，结果是**所有**工具都被拦掉 —— 用户看到的现象是
         * 模型突然什么都不会做，却完全联想不到是插件里少了一个字母。
         * 这时候退回不加约束并明说，比「严格执行」更接近用户的真实意图。
         */
        val (blockedNames, onlyIgnored) = blockedTools(
            denied = pluginDenied,
            only = pluginOnly,
            known = registry.tools.map { it.name },
        )
        if (onlyIgnored) {
            _banner.value = Banner(
                "插件里的工具白名单没有一个对得上现有工具，这次先不限制；" +
                    "检查一下插件里的工具名（例如 run_script、web_search）。",
            )
        }

        val task = if (agentOn && !fishScene && (resume != null || newUserMessage != null)) {
            val initial = resume ?: AgentTask(requireNotNull(newUserMessage).id, conv.id,
                userText.trim().take(72).ifBlank { "附件任务" }, provider.id, model, store.tasks.load().budget)
            TaskRun(store.tasks, initial, provider)
        } else null
        suspend fun runRounds() {
        for (step in 1..maxSteps) {
            if (!currentCoroutineContext().isActive) break
            task?.checkBudget()
            task?.record(task.task.copy(state = TaskState.RUNNING, detail = "请求模型", rounds = task.task.rounds + 1))
            usedSteps = step

            // 插件路由：目前只有风神，首轮返回 persona + 收窄工具面，之后返回 null
            val overlay = runCatching {
                plugins.overlay(
                    TurnContext(step = step, firstUserMessage = firstUserMessage, settings = settings)
                )
            }.getOrNull()
            // 本轮实际开放的工具有哪些 —— 必须用**收窄后**的名单，
            // 不能写全量。真机上出过这一幕：风神的首轮路由把工具面收窄到 5 个，
            // 模型的思维链里写"工具列表里没有 cloud_build，我只有 read_file/write_file/
            // edit_file/run_script/delete_file"，然后开始给用户解释"本机编不了 APK"。
            // 它没有错 —— 它看到的确实只有那几个；错在这个事实只存在于 tools 数组里，
            // 而"本轮是收窄的、下一轮会放开"这件事它无从得知。
            /*
             * 工具面只受插件路由与声明式插件约束，不再按设备模式收窄。
             *
             * 早先操控期间只下发 device_*，省了固定成本，但模型做完操控想写总结
             * 时看不见 write_file，只会说「我没法写文件」。这个失败模式比省下的
             * 那点 token 贵得多。
             *
             * 声明式插件的 `tools.hide` / `tools.only` 在这里先扣一遍：
             * 模型看不到就等于不会去调。真正的拦截在 executeTools 里 ——
             * 这一层只是让提示词里的【可用工具】名单和 tools 数组保持一致，
             * 否则模型会从名单里读到它不能用的工具，然后反复尝试。
             */
            val visibleTools = sceneTools.filter { it.name !in blockedNames && it.name !in deferredCloud }
            val allowed = overlay?.allowedTools
            val roundNames = if (allowed != null) {
                visibleTools.filter { it.name in allowed }.map { it.name }
            } else {
                visibleTools.map { it.name }
            }
            // 酒馆/写作：一句工具说明都不能出现在提示里。
            // 模型看到"可用工具"就会想调用，哪怕 tools 数组是空的 ——
            // 它会在正文里写"我需要先查一下文件"，戏就断了。
            val roster = if (!agentOn || roundNames.isEmpty()) {
                ""
            } else {
                buildString {
                    append("\n\n【可用工具】\n").append(roundNames.joinToString("、"))
                    if (allowed != null) {
                        // 这一句不能删：首轮收窄时，模型会据「名单里没有」推断「App 做不到」
                        append("\n（本轮只开放这些，下一轮放开其余 —— 「这里没有」≠「App 做不到」。）")
                    } else {
                        append("\n（以上已带完整参数，可直接调用。）")
                    }
                }
            }
            val roundPrompt = buildString {
                append(systemPrompt)
                if (agentOn) {
                    overlay?.promptSuffix?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
                    append(roster)
                    if ("run_script" in roundNames) {
                        val local = listOfNotNull("js".takeIf { settings.allowJs }, "shell".takeIf { settings.allowShell })
                        append("\n本地脚本：").append(if (settings.localExecEnabled && local.isNotEmpty()) local.joinToString() else "未启用，先用文件工具和静态检查")
                    }
                }
                /*
                 * 画布是 UI 的输出格式，和「agent 开没开」无关：关掉工具也照样能画。
                 * 放在 roster 之后、角色扮演之外 —— 上面那份工具名单正是模型
                 * 得出「没有画图工具 = 做不到」的依据，说明必须紧跟其后；
                 * 而酒馆/写作场景里任何能力说明都会把人设带跑。
                 */
                if (!isRoleplay) append(CanvasGuide.PROMPT)
                /*
                 * 设备操控的规则只在开关打开时注入。它讲的是「操作期间用户看不见对话」
                 * 这类任务级约束 —— 不看这段，模型会在中途用 ask_user 提问，
                 * 而那个问题会永远悬在那里（用户正盯着被操作的那个 App）。
                 */
                if (!isRoleplay && settings.deviceControlEnabled) {
                    append("\n\n").append(com.dshwatch.domain.agent.DeviceGuide.PROMPT)
                }
            }
            // agentOn=false 时一个 spec 都不发，这里再加一道保险：
            // overlay（风神）是编程场景的插件，角色扮演场景不该被它插一手。
            val roundSpecs = if (!agentOn) {
                emptyList()
            } else {
                val base = if (allowed != null) {
                    // 收窄后一个都不剩就别收窄了 —— 否则模型没有任何工具可用，
                    // 表现为"这轮它什么都不做，只回一段文字"
                    visibleTools.filter { it.name in allowed }.ifEmpty { visibleTools }
                } else {
                    visibleTools
                }
                base.map(ToolRegistry::specOf)
            }

            val placeholder = if (continuation != null && step == 1) {
                // 续写：沿用原消息的 id 与创建时间，正文从已有内容起算
                continuation.copy(
                    status = MessageStatus.STREAMING,
                    stepIndex = 0,
                    error = "",
                )
            } else {
                ChatMessage(
                    id = Ids.new(),
                    role = Role.ASSISTANT,
                    content = "",
                    createdAt = System.currentTimeMillis(),
                    status = MessageStatus.STREAMING,
                    model = model,
                    providerId = provider.id,
                    /*
                     * 主动发言没有用户消息，就挂在上一条消息后面 ——
                     * 界面上「重新生成」按的是"谁触发了我"，挂空会找不到它。
                     */
                    parentId = newUserMessage?.id
                        ?: if (proactiveHint != null) {
                            _messages.value.lastOrNull()?.id.orEmpty()
                        } else {
                            regenerateOf
                        },
                    stepIndex = if (agentOn) step else 0,
                )
            }
            lastMessageId = placeholder.id
            _messages.value = _messages.value + placeholder
            _live.value = LiveDelta(placeholder.id, step = if (agentOn) step else 0)

            // 注意：这里**不能**再对结果做 takeLast —— 会把
            // [assistant(tool_calls), tool, ...] 这组从中间切断，服务端直接 400。
            // 条数上限通过 maxTurns 交给裁剪器按组处理。
            //
            // fullContext=true：上下文**不再主动裁剪**（用户明确要求
            // 「不要截断上下文，即使导致设备卡顿也不要」—— 模型看不到
            // 自己前面做过什么，长任务里就会原地打转）。只有估算量超出
            // 模型真实窗口时，trimToBudget 内部才退化为按预算装填兜底。
            //
            // 设备操控是唯一例外：那是一次几十步的长轨迹，每步都带回一整屏。
            // 旧屏既没用（屏幕早就变了）又危险（模型会照着旧编号点），
            // 所以只保留最近几条全文，更早的压成一行「做过什么」。
            // 这不是「省钱技巧」—— 不折叠时模型反而更容易被过时编号带偏。
            /*
             * DeepSeek 的体检结果，两个扩展能力都要用：
             *  - 服务端起标题（title.enabled）
             *  - 思考模式回传思维链（reasoning_content）
             */
            val deepSeekProvider = runCatching {
                com.dshwatch.domain.DeepSeekPricing.isDeepSeek(
                    provider.normalizedBaseUrl(),
                    model,
                    provider.name,
                )
            }.getOrDefault(false)

            val sendTurns = com.dshwatch.domain.agent.DeviceTurnPruner.prune(turns)
                /*
                 * 非 DeepSeek 供应商：把思维链从请求里剔掉。
                 *
                 * `ChatTurn.reasoning` 是给 DeepSeek thinking 模式回传用的字段，
                 * 别的端点既读不懂也不会用；留着它只会让上下文计量虚高
                 * （思考内容往往比正文长好几倍），把本来装得下的历史裁掉。
                 */
                .let { list ->
                    if (deepSeekProvider) list else list.map { t ->
                        if (t.reasoning.isEmpty()) t else t.copy(reasoning = "")
                    }
                }
            /*
             * 先折叠，再兜底截断。
             *
             * 折叠只压 `role=tool` 的正文，不动消息结构，也不动
             * `tool_calls.arguments` —— 协议要求的
             * `assistant(tool_calls) → tool...` 配对因此原样保持，
             * 不会像直接截断那样把一组从中间切断而换来 400。
             */
            val folded = TokenEstimator.foldToBudget(
                systemTokens = TokenEstimator.estimate(roundPrompt),
                history = sendTurns,
                contextWindow = provider.contextWindow,
                maxOutputTokens = provider.maxTokens,
                ratio = foldRatioNow(settings),
            )
            if (folded.foldedGroups > 0) {
                Logx.i(
                    "Chat",
                    "折叠 ${folded.foldedGroups} 组工具输出，省约 ${folded.savedTokens} token" +
                        if (folded.overBudget) "，仍超预算，交给截断兜底" else "",
                )
            }
            val trimmed = TokenEstimator.trimToBudget(
                systemTokens = TokenEstimator.estimate(roundPrompt),
                history = folded.turns,
                contextWindow = provider.contextWindow,
                maxOutputTokens = provider.maxTokens,
                maxTurns = Int.MAX_VALUE,
                fullContext = true,
            )

            // 记下这一轮真实发出去的构成。放在 trimmed 之后 ——
            // 用完整历史算出来的数字会比真实占用大得多，反而让人误以为该开新会话
            _context.value = ContextSnapshot(
                conversationId = conv.id,
                insight = ContextMeter.analyze(
                    systemPrompt = roundPrompt,
                    turns = trimmed,
                    contextWindow = provider.contextWindow,
                    maxOutputTokens = provider.maxTokens,
                ),
            )

            val request = ChatRequest(
                provider = provider,
                baseUrl = provider.normalizedBaseUrl(),
                apiKey = apiKey,
                accountAuth = provider.accountAuth,
                serverToken = token,
                model = model,
                systemPrompt = roundPrompt,
                history = trimmed,
                temperature = provider.temperature,
                topP = provider.topP,
                maxTokens = provider.maxTokens,
                stream = provider.stream,
                reasoningEffort = provider.effortFor(model),
                usageInStream = provider.requestUsageInStream,
                remoteSessionId = conv.remoteSessionId,
                // OpenCode Go 按会话路由：同一会话的所有请求（含重试）必须是同一个值
                sessionKey = conv.id,
                tools = roundSpecs,
                /*
                 * 服务端起标题：只在第一轮问一次。
                 *
                 * 本地已经有自动标题（截前 18 字），但「帮我看看这段代码为什么崩」
                 * 截出来是半句话。DeepSeek 的 title 扩展是模型读完这一轮后给的短标题，
                 * 质量高得多，而且不额外计一次请求 —— 它挂在正常回答的响应里。
                 * 第二轮起再要就是白花 token，所以条件里带 user 消息条数。
                 *
                 * 推理型模型（-pro / reasoner）不带这个字段：官方直接 400，
                 * 见 [DeepSeekPricing.supportsTitleExtension]。
                 */
                titleRequested = !titleAsked && (conversationUserTurns == 1) &&
                    deepSeekProvider && com.dshwatch.domain.DeepSeekPricing.supportsTitleExtension(model),
                /*
                 * 思考模式的多轮对话必须把上一轮的 reasoning_content 带回，
                 * 少一条就整单 400。非 DeepSeek 不开：OpenAI 官方与部分严格网关
                 * 见到这个未知字段会反过来拒绝。
                 */
                echoReasoning = deepSeekProvider,
            )

            titleAsked = true
            val initialBody = if (continuation != null && step == 1) continuation.content else ""
            var result = task.timed { streamStep(
                request = request,
                placeholder = placeholder,
                perf = perf,
                // 续写时把已有正文作为起点：否则界面会先清空再长回来
                initialText = initialBody,
            ) }
            _live.value = LiveDelta()

            /*
             * 空白回答兜底：先给一次「加大额度 + 只给结果」的机会。
             *
             * 推理型模型会把输出额度全花在思维链上（`finish_reason=length`），
             * 或者只回 `reasoning_content` —— 这时 `content` 是空的，流却正常结束。
             * 以前这里当成「说完了」直接 DONE：界面留一个空气泡，通知栏还报"跑完"，
             * 用户完全不知道发生了什么（养鱼里就是"回答被吞了"）。
             *
             * 摘要请求早就有这套处理（见 [probe]），聊天主链路一直漏着。
             * 工具轮不受影响：只调工具、正文为空是正常的。
             */
            if (result.text.isBlank() && result.toolCalls.isEmpty() &&
                result.failure == null && !result.stopped
            ) {
                task?.let {
                    val first = result.usage ?: TokenUsage(TokenEstimator.estimateTurns(trimmed) + TokenEstimator.estimate(roundPrompt), TokenEstimator.estimate(result.reasoning))
                    it.record(it.task.charge(first, provider))
                    it.checkBudget()
                }
                val baseMax = request.maxTokens.takeIf { it > 0 } ?: 1_024
                val retryMax = maxOf(baseMax, (baseMax * 2).coerceIn(1_200, 8_192))
                Logx.w(
                    TAG,
                    "这一轮正文为空（finish=${result.finishReason.ifBlank { "无" }}，" +
                        "思考 ${result.reasoning.length} 字），加大额度重试一次",
                )
                result = task.timed { streamStep(
                    request = request.copy(
                        maxTokens = retryMax,
                        systemPrompt = request.systemPrompt + DIRECT_ANSWER_HINT,
                    ),
                    placeholder = placeholder,
                    perf = perf,
                    initialText = initialBody,
                ) }
                _live.value = LiveDelta()
            }

            val estimated = result.usage == null
            val effectiveUsage = result.usage ?: TokenUsage(
                prompt = TokenEstimator.estimateTurns(trimmed) + TokenEstimator.estimate(roundPrompt),
                completion = TokenEstimator.estimate(result.text) + TokenEstimator.estimate(result.reasoning),
            )

            task?.record(task.task.charge(effectiveUsage, provider))
            if (result.failure != null) {
                failure = result.failure
                finalize(
                    conversationId = conv.id,
                    messageId = placeholder.id,
                    text = result.text,
                    reasoning = result.reasoning,
                    status = MessageStatus.ERROR,
                    usage = if (result.text.isBlank()) null else effectiveUsage,
                    /*
                     * 用 describeForUser() 而不是「friendly：message」。
                     *
                     * 后者有两处失真：BadConfig 的 message 也是「配置有误」，
                     * 拼出来是「配置有误：配置有误」，真正的 detail 在 hint 里被丢掉；
                     * Server 则把「服务端错误」和底层原话硬拼，才有了线上那句
                     * 「服务端错误：z was cancelled」—— 一个客户端取消被说成服务端故障。
                     */
                    error = result.failure.describeForUser(),
                    provider = provider,
                    model = model,
                    estimated = estimated,
                    toolCalls = result.toolCalls,
                )
                break
            }

            if (result.stopped) {
                finalize(
                    conversationId = conv.id,
                    messageId = placeholder.id,
                    text = result.text,
                    reasoning = result.reasoning,
                    status = MessageStatus.STOPPED,
                    usage = effectiveUsage,
                    error = "",
                    provider = provider,
                    model = model,
                    estimated = estimated,
                    toolCalls = result.toolCalls,
                )
                recordUsage(effectiveUsage, provider, model, conv.id, estimated)
                break
            }

            if (result.toolCalls.isEmpty()) {
                /*
                 * 重试后仍然没有正文：不许静默 DONE。
                 *
                 * 一条空的 assistant 消息会原样落盘，下次进来只看到一个空气泡 ——
                 * 这正是用户说的「回答被吞了」。这里改成 ERROR 并把原因写进
                 * `error`，界面至少能说清楚是「额度被思考吃光」还是「服务端空响应」。
                 */
                if (result.text.isBlank()) {
                    val detail = blankAnswerDetail(result)
                    failure = DshError.Blank(detail)
                    finalize(
                        conversationId = conv.id,
                        messageId = placeholder.id,
                        text = "",
                        reasoning = result.reasoning,
                        status = MessageStatus.ERROR,
                        usage = if (effectiveUsage.isEmpty) null else effectiveUsage,
                        error = "模型没有给出正文：$detail",
                        provider = provider,
                        model = model,
                        estimated = estimated,
                        toolCalls = emptyList(),
                    )
                    recordUsage(effectiveUsage, provider, model, conv.id, estimated)
                    break
                }
                finalize(
                    conversationId = conv.id,
                    messageId = placeholder.id,
                    text = result.text,
                    reasoning = result.reasoning,
                    status = MessageStatus.DONE,
                    usage = effectiveUsage,
                    error = "",
                    provider = provider,
                    model = model,
                    estimated = estimated,
                    toolCalls = emptyList(),
                    previousVersions = branchVersions,
                )
                recordUsage(effectiveUsage, provider, model, conv.id, estimated)
                conv = _conversation.value ?: conv
                /*
                 * 模型不再调工具 = 这次任务做完了。
                 *
                 * 设备操控的悬浮条和「只带设备工具」都挂在 running 上，而它以前
                 * 只在 handoff / 用户点停止时才清。结果：任务早做完了，悬浮条还挂在
                 * 屏幕上；用户接着问「帮我写个文件」，工具面还是那四个设备工具 ——
                 * 模型只能回答「我现在在操控模式」。这里按「说完话就收工」清掉。
                 */
                if (com.dshwatch.domain.device.DeviceControlHub.state.value.running) {
                    com.dshwatch.domain.device.DeviceControlHub.end()
                }
                break
            }

            // 4) 这一轮是工具调用：先把助手消息定稿（带工具卡片），再执行工具
            finalize(
                conversationId = conv.id,
                messageId = placeholder.id,
                text = result.text,
                reasoning = result.reasoning,
                status = MessageStatus.DONE,
                usage = effectiveUsage,
                error = "",
                provider = provider,
                model = model,
                estimated = estimated,
                toolCalls = result.toolCalls,
            )
            recordUsage(effectiveUsage, provider, model, conv.id, estimated)
            conv = _conversation.value ?: conv

            turns = turns +
                ChatTurn(
                    role = "assistant",
                    content = result.text,
                    toolCalls = result.toolCalls,
                    // thinking 模式的下一步请求里，这一条同样是「历史 assistant 消息」，
                    // 不带思维链会被 DeepSeek 直接 400
                    reasoning = result.reasoning,
                )

            /*
             * 这一批工具里，有没有"把图片递进来"的（attach_file / device_screenshot）。
             * 收集到 [pickedImages] 里，循环末尾统一附成一条 user 消息。
             */
            val pickedImages = mutableListOf<String>()
            val executed = executeTools(
                calls = result.toolCalls,
                task = task,
                recovering = resume != null && resume.state != TaskState.QUEUED,
                messageId = placeholder.id,
                registry = registry,
                deniedTools = deniedTools,
                deferredCloud = deferredCloud,
                sessionDir = conv.workDir,
                blocked = blockedNames +
                    if (fishScene) emptySet() else FISH_TOOL_WHITELIST,
                mustConfirm = pluginConfirm,
                images = pickedImages,
            )
            executed.forEach { call ->
                // 插件在这里接管工具结果 —— 这是**唯一**能省下 tool 结果 token 的位置。
                // 放到别处都不行：太早（工具内部）拿不到工具名与产物，太晚（请求前）
                // 消息已经被 trimToBudget 按组切过了。
                val content = if (plugins.hasResultPlugins) {
                    runCatching {
                        plugins.transformToolResult(
                            ToolResultInput(
                                toolName = call.name,
                                content = call.result,
                                artifact = call.artifact.ifBlank { null },
                                sessionDir = conv.workDir,
                                workspace = registry.toolContext.workspace,
                                settings = settings,
                            )
                        )
                    }.getOrElse { t ->
                        Logx.w(TAG, "插件处理工具结果失败，用原内容", t)
                        call.result
                    }
                } else {
                    call.result
                }
                turns = turns + ChatTurn(
                    role = "tool",
                    content = content.ifBlank { "(无输出)" },
                    toolCallId = call.id,
                )
            }

            /*
             * 工具取到的图片，附成一条 user 消息跟在工具结果后面。
             *
             * ## 为什么要多这一条消息
             *
             * OpenAI 的 `role=tool` 消息只有文本字段，图片放进去会被服务端拒或忽略。
             * 而"我刚截的这张图"必须让模型**在看的那一刻**看到 —— 只在工具文字里写
             * 一句「图在 /xxx.png」等于让它对着路径想象画面。
             *
             * 用 user 角色而不是别的：多数兼容端点只接受开头一条 system，
             * 半路再塞 system 要么被忽略要么直接 400（和 `proactive` 注记同一个理由）。
             * 措辞上明确说是系统附的，免得她以为这是对方发来的照片。
             */
            if (pickedImages.isNotEmpty()) {
                val usable = if (canTakeImages) {
                    pickedImages.distinct()
                } else {
                    // 这个模型读不了图：不要白传，也别让它以为图还在手上
                    _banner.value = Banner("当前模型读不了图，刚截的图没有发出去；切到视觉模型再看")
                    emptyList()
                }
                if (usable.isNotEmpty()) {
                    turns = turns + ChatTurn(
                        role = "user",
                        content = "（系统附上 ${usable.size} 张图，是你刚才自己取到的。直接看图回答，" +
                            "不要请用户再发一遍，也不要描述文件名。）",
                        images = usable,
                    )
                }
            }

            if (!currentCoroutineContext().isActive) break

            val allRefused = executed.all {
                it.status == ToolStatus.DENIED || it.status == ToolStatus.SKIPPED
            }
            if (allRefused) {
                // 第一次把「被拒绝」告诉模型，它往往能换个不需要权限的做法；
                // 如果它还是坚持同一个工具，就不再来回打扰用户。
                if (denialFedBack) {
                    _banner.value = Banner("工具调用被拒绝，任务已中止")
                    break
                }
                denialFedBack = true
            }

            // 停滞检测：连续几步没有任何新进展，就别再让它空转。
            // 设备操控期间不启用 —— 读屏两次内容相同是常态，见 ProgressTracker 的说明。
            val inDeviceSession =
                com.dshwatch.domain.device.DeviceControlHub.state.value.running
            val verdict = progressTracker?.record(
                executed,
                stallDetection = !inDeviceSession,
                stopOnAllFailed = settings.stopOnConsecutiveToolFailures,
            )
            if (verdict is ProgressTracker.Verdict.Stalled) {
                _banner.value = Banner(verdict.reason + "任务可能卡住了 —— 可以补充信息后继续。")
                break
            }

            // 跑到兜底上限仍在要工具（正常任务到不了这里）
            if (step == maxSteps) awaitingMoreSteps = true
        }
        }

        if (task == null) runRounds() else {
            try {
                runRounds()
                currentCoroutineContext().ensureActive()
                val last = _messages.value.lastOrNull { it.id == lastMessageId }
                when {
                    failure != null || last?.status == MessageStatus.ERROR -> task.status(TaskState.FAILED, "请求失败，可检查会话后继续")
                    last?.status == MessageStatus.DONE && last.toolCalls.isEmpty() -> task.status(TaskState.DONE, "已收到最终回复")
                    else -> task.status(TaskState.PAUSED, "执行暂停，请检查最近一步")
                }
            } catch (e: BudgetReached) {
                val pending = _messages.value.lastOrNull { it.id == lastMessageId }
                if (pending?.isStreaming == true) {
                    val live = _live.value.takeIf { it.messageId == pending.id }
                    finalize(conv.id, pending.id, live?.text.orEmpty(), live?.reasoning.orEmpty(),
                        MessageStatus.STOPPED, null, e.reason)
                }
                task.status(TaskState.BUDGET, e.reason)
                _banner.value = Banner("${e.reason}，可在任务中心调整预算后继续")
            } catch (e: CancellationException) {
                kotlinx.coroutines.withContext(NonCancellable) {
                    if (e.message == "stop") task.status(TaskState.ABANDONED, "用户终止")
                    else task.status(TaskState.PAUSED, "执行暂停，请检查最近一步")
                }
                throw e
            } catch (e: Exception) {
                task.status(TaskState.FAILED, "执行异常，请检查会话")
                throw e
            }
        }

        if (failure == null && awaitingMoreSteps) {
            _banner.value = Banner(
                "已连续执行 $HARD_STEP_CEILING 步仍未结束，已停下。任务可能过于复杂，建议拆成几步来做。"
            )
        }

        val f = failure
        if (f != null && f !is DshError.Canceled) {
            _banner.value = Banner(f.describeForUser())
        } else if (failure == null && usedSteps > 0 &&
            _messages.value.lastOrNull { it.id == lastMessageId }?.status == MessageStatus.ERROR
        ) {
            _banner.value = Banner("模型没有返回内容，换个模型或检查参数试试")
        }

        _live.value = LiveDelta()

        /*
         * 这一轮说完了：把定稿文本交给在外面等着的通道（QQ 桥接）。
         *
         * 放在这里而不是每个 break 之前 —— 工具循环有好几个出口
         * （正常结束、被拒、停滞、步数到顶），逐个加一处迟早漏一个，
         * 而漏掉的那个出口会让 QQ 那边永远等不到回复。循环结束后的
         * 这一个点，所有出口都会经过。
         */
        val finalMsg = _messages.value.lastOrNull { it.id == lastMessageId }
        if (finalMsg != null) {
            plugins.messageComplete()
            _turnDone.tryEmit(
                TurnDone(
                    conversationId = conv.id,
                    messageId = finalMsg.id,
                    text = finalMsg.content,
                    status = finalMsg.status,
                )
            )
        }

        /*
         * 设备操控的悬浮条跟着这一轮一起收起。
         *
         * 模型不再调工具 = 这轮操控结束了；此时如果条还挂在屏幕上，
         * 传达的信息是「AI 仍然在操作你的设备」，而事实并非如此。
         * 用户点停止的那条路径已经收过一次，end() 是幂等的。
         */
        runCatching { com.dshwatch.domain.device.DeviceControlHub.end() }
    }

    /**
     * 空正文的具体成因 —— 别再用一句「模型没有返回内容」糊过去。
     *
     * 三种情况用户要做的事完全不同：额度被思考吃光（换更大的 max_tokens 或
     * 换非推理模型）、被长度上限截断（同上）、服务端真的返回了空（查网关）。
     */
    private fun blankAnswerDetail(result: StepResult): String = when {
        result.reasoning.isNotBlank() && result.finishReason == "length" ->
            "它把输出额度都用在了思考上，没有留下正文（已加大额度重试）"

        result.reasoning.isNotBlank() ->
            "它只回了思考过程，没有给出正文（已要求直接作答，仍为空）"

        result.finishReason == "length" ->
            "输出被长度上限截断了，没有留下正文"

        else ->
            "服务端返回了空内容（finish=" +
                result.finishReason.ifBlank { "无" } + "），可以重发或换个模型试试"
    }

    /** 单步流式请求的产物 */
    private class StepResult(
        val text: String,
        val reasoning: String,
        val toolCalls: List<ToolCallRecord>,
        val usage: TokenUsage?,
        val failure: DshError?,
        val stopped: Boolean,
        /**
         * 服务端给的结束原因（`stop` / `length` / `content_filter`…）。
         *
         * 以前这个字段被直接丢掉，于是「额度被思考吃光、正文为空」和第二轮
         * 正常结束看起来一模一样 —— 界面只能显示一个空气泡。
         */
        val finishReason: String = "",
    )

    /**
     * 流式 tool_calls 的累积器。
     * OpenAI 兼容协议里 tool_calls 按 index 分片：
     * 第一片带 id + function.name，后续片只带 function.arguments 的字符串片段，
     * 所以必须按 index 归并、把 arguments 拼起来才能得到完整参数。
     */
    private class PartialCall(
        var id: String = "",
        var name: String = "",
        val args: StringBuilder = StringBuilder(),
    ) {
        fun toRecord(ordinal: Int) = ToolCallRecord(
            id = id.ifBlank { "call_$ordinal" },
            name = ToolRegistry.normalizeName(name),
            arguments = args.toString().ifBlank { "{}" },
        )
    }

    private suspend fun streamStep(
        request: ChatRequest,
        placeholder: ChatMessage,
        perf: PerfProfile,
        /** 续写时的已有正文，结果里一并带回，避免调用方再拼一次 */
        initialText: String = "",
    ): StepResult {
        val textBuf = StringBuilder(initialText)
        val reasonBuf = StringBuilder()
        val calls = LinkedHashMap<Int, PartialCall>()
        var usage: TokenUsage? = null
        var failure: DshError? = null
        var stopped = false
        var finishReason = ""
        val throttle = perf.streamThrottleMs
        var lastFlush = System.currentTimeMillis()

        fun flush(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastFlush < throttle) return
            lastFlush = now
            _live.value = LiveDelta(
                messageId = placeholder.id,
                text = textBuf.toString(),
                reasoning = reasonBuf.toString(),
                step = placeholder.stepIndex,
            )
        }

        try {
            backends.of(request.provider).streamChat(request).collect { event ->
                when (event) {
                    is ChatEvent.Text -> {
                        textBuf.append(event.delta)
                        flush()
                    }

                    is ChatEvent.Reasoning -> {
                        reasonBuf.append(event.delta)
                        flush()
                    }

                    is ChatEvent.ToolCallDelta -> {
                        val partial = calls.getOrPut(event.index) { PartialCall() }
                        event.id?.takeIf { it.isNotBlank() }?.let { partial.id = it }
                        event.name?.takeIf { it.isNotBlank() }?.let { partial.name = it }
                        event.argsDelta?.let { partial.args.append(it) }
                        flush(force = true)
                    }

                    is ChatEvent.Usage -> usage = event.usage

                    is ChatEvent.Title -> {
                        val conv = _conversation.value
                        if (conv != null && event.title.isNotBlank()) {
                            val newWorkDir = if (conv.workDir.startsWith("${ConversationStore.WORKSPACE_ROOT_DIR}/")) {
                                store.resolveUniqueWorkDir(conv.id, event.title)
                            } else {
                                conv.workDir
                            }
                            if (newWorkDir != conv.workDir) {
                                store.workspace?.let { ws ->
                                    if (ws.exists(conv.workDir) && !ws.exists(newWorkDir)) {
                                        ws.move(conv.workDir, newWorkDir)
                                    }
                                }
                            }
                            _conversation.value = conv.copy(title = event.title, workDir = newWorkDir)
                        }
                    }

                    is ChatEvent.RemoteSession -> {
                        val conv = _conversation.value
                        if (conv != null && event.id.isNotBlank()) {
                            if (conv.remoteSessionId != event.id) {
                                _conversation.value = conv.copy(remoteSessionId = event.id)
                            }
                            // 记在供应商上：下一个新对话直接接着这条，不再在电脑上开新的空会话
                            rememberRemoteSession(conv.providerId, event.id)
                        }
                    }

                    is ChatEvent.Failure -> {
                        failure = event.error
                        if (event.error is DshError.Canceled) stopped = true
                    }

                    is ChatEvent.Finish -> finishReason = event.reason
                    ChatEvent.Completed -> Unit
                }
            }
        } catch (c: CancellationException) {
            stopped = true
        } catch (t: Throwable) {
            failure = DshError.from(t)
            Logx.e(TAG, "流式异常", t)
        }

        currentCoroutineContext().ensureActive()
        flush(force = true)
        return StepResult(
            text = textBuf.toString(),
            reasoning = reasonBuf.toString(),
            toolCalls = calls.entries
                .sortedBy { it.key }
                .mapIndexed { ordinal, entry -> entry.value.toRecord(ordinal) }
                .filter { it.name.isNotBlank() }
                .distinctBy { it.id },
            usage = usage,
            failure = failure,
            stopped = stopped,
            finishReason = finishReason,
        )
    }

    // ---------------- 工具执行 ----------------

    private suspend fun executeTools(
        calls: List<ToolCallRecord>,
        task: TaskRun?,
        recovering: Boolean,
        messageId: String,
        registry: ToolRegistry,
        deniedTools: MutableSet<String>,
        deferredCloud: MutableSet<String>,
        sessionDir: String,
        blocked: Set<String> = emptySet(),
        mustConfirm: Set<String> = emptySet(),
        /** 收集"工具取到的图片"（绝对路径），由调用方在下一轮附成一条 user 消息 */
        images: MutableList<String>? = null,
    ): List<ToolCallRecord> {
        // 工具集是应用级单例，而工作目录是每个会话各自的 —— 这里换一副「眼镜」，
        // 之后所有相对路径都会被解析到本会话的目录下。
        val toolCtx = registry.toolContext.withSession(sessionDir)
        val out = ArrayList<ToolCallRecord>(calls.size)
        for (call in calls) {
            if (!currentCoroutineContext().isActive) {
                val skipped = call.copy(status = ToolStatus.SKIPPED, result = "任务已取消")
                out += skipped
                updateToolCall(messageId, skipped)
                continue
            }

            val tool = registry.get(call.name)
            if (call.name in deferredCloud) {
                val skipped = call.copy(status = ToolStatus.SKIPPED, result = "云端任务尚未确认结束，本轮不再提交或查询，请向用户报告运行编号。")
                out += skipped
                updateToolCall(messageId, skipped)
                continue
            }
            /*
             * 插件禁用的工具在这里**硬拦**，而不是只靠「不下发」。
             *
             * tools 数组里没有，模型仍然可能凭对话历史里的旧名字猜一个出来。
             * 只靠不下发的话，关掉 `run_script` 就只是让它看不见 ——
             * 一次幻觉就能把闸门撞开，那样「插件能关掉一个能力」这句话就是假的。
             */
            if (call.name in blocked && tool != null) {
                val rec = call.copy(
                    status = ToolStatus.DENIED,
                    result = "「${call.name}」已被插件禁用，这个能力当前不可用。" +
                        "需要恢复的话，去 设置 → 插件 关掉相应插件。",
                    summary = call.name,
                )
                out += rec
                updateToolCall(messageId, rec)
                continue
            }
            if (tool == null) {
                val rec = call.copy(
                    status = ToolStatus.FAILED,
                    result = "没有名为「${call.name}」的工具。可用工具：" +
                        registry.tools.joinToString(", ") { it.name },
                    summary = call.name,
                )
                out += rec
                updateToolCall(messageId, rec)
                continue
            }

            // 参数解析。模型给的 JSON 可能带裸换行、也可能被 token 上限截断，
            // 这两种都必须给出**可操作**的说明，而不是回退成空对象后报「缺少 path 参数」——
            // 那会把真正的原因彻底盖住（真机上就是这么被误导的）。
            val parsed = ToolArgs.parse(call.arguments, json)
            if (parsed !is ToolArgs.Result.Ok) {
                val rec = call.copy(
                    status = ToolStatus.FAILED,
                    result = ToolArgs.explain(parsed),
                    summary = call.arguments.replace('\n', ' ').take(80),
                )
                out += rec
                updateToolCall(messageId, rec)
                continue
            }
            val args = parsed.args
            val summary = runCatching { tool.summarize(args) }.getOrDefault("")

            if (tool.name in deniedTools) {
                val rec = call.copy(
                    status = ToolStatus.DENIED,
                    result = "用户此前已拒绝执行该工具，本次不再询问",
                    summary = summary,
                )
                out += rec
                updateToolCall(messageId, rec)
                continue
            }

            task?.checkBudget(beforeTool = true)
            if (recovering || needsApproval(settingsRepo.current(), tool, args, mustConfirm)) {
                task?.status(TaskState.APPROVAL, "等待授权 · ${tool.name}")
                updateToolCall(
                    messageId,
                    call.copy(status = ToolStatus.AWAITING_APPROVAL, summary = summary),
                )
                val decision = awaitApproval(call, tool, summary, args)
                currentCoroutineContext().ensureActive()
                task?.status(TaskState.RUNNING, "已处理授权")
                when (decision) {
                    ApprovalDecision.DENY -> {
                        deniedTools += tool.name
                        if (tool.name == "adb_shell") {
                            toolCtx.appContext?.let { ctx ->
                                val cmd = args.strOf("command").orEmpty()
                                com.dshwatch.domain.shell.ShellAudit.record(
                                    context = ctx,
                                    command = cmd,
                                    risk = com.dshwatch.domain.shell.ShellRules.classify(cmd),
                                    category = ApprovalPolicy.shellCategory(cmd),
                                    decision = "deny",
                                    exitCode = -1,
                                )
                            }
                        }
                        val rec = call.copy(
                            status = ToolStatus.DENIED,
                            result = "用户拒绝执行该工具",
                            summary = summary,
                        )
                        out += rec
                        updateToolCall(messageId, rec)
                        continue
                    }

                    ApprovalDecision.ALLOW_ALWAYS -> settingsRepo.update { st ->
                        // 提权命令按**类别**记忆：同意「装应用」不等于同意「改屏幕」。
                        // 危险命令不会走到这里（UI 不给这个按钮，策略层也不认）。
                        if (tool.name == "adb_shell") {
                            val cat = ApprovalPolicy.shellCategory(args.strOf("command").orEmpty())
                            st.copy(shellGrants = st.shellGrants + cat.key)
                        } else {
                            st.copy(autoApprovedTools = st.autoApprovedTools + tool.name)
                        }
                    }

                    ApprovalDecision.ALLOW_SESSION -> {
                        ApprovalPolicy.sessionKey(tool.name, args)?.let { sessionApproved += it }
                    }

                    ApprovalDecision.ALLOW_ONCE -> Unit
                }
            }

            task?.record(task.task.copy(calls = task.task.calls + 1, pendingTool = tool.name,
                state = if (tool.name == "ask_user") TaskState.INPUT else TaskState.RUNNING, detail = "执行 ${tool.name}"))
            updateToolCall(messageId, call.copy(status = ToolStatus.RUNNING, summary = summary))
            currentCoroutineContext().ensureActive()
            runCatching { onToolStarted?.invoke(summary.ifBlank { tool.name }) }
            val startedAt = System.currentTimeMillis()
            val callContext = toolCtx.withSession(sessionDir) { progress ->
                currentCoroutineContext().ensureActive()
                updateToolCall(messageId, call.copy(status = ToolStatus.RUNNING, summary = progress,
                    startedAt = startedAt, elapsedMs = System.currentTimeMillis() - startedAt), save = false)
            }
            val result = runCatching { task.timed { tool.execute(args, callContext) } }
                .getOrElse { t ->
                    if (t is CancellationException || t is BudgetReached) {
                        kotlinx.coroutines.withContext(NonCancellable) {
                            val unfinished = _messages.value.firstOrNull { it.id == messageId }
                                ?.toolCalls.orEmpty().filterNot { it.isSettled }
                            for (item in unfinished) {
                                updateToolCall(messageId, item.copy(status = ToolStatus.SKIPPED,
                                    summary = if (item.id == call.id) summary else item.summary,
                                    result = if (item.id == call.id) "本地等待已中断，请先核实结果。${item.summary}" else "未执行"))
                            }
                        }
                        throw t
                    }
                    Logx.e(TAG, "工具 ${tool.name} 执行异常", t)
                    ToolResult.fail("执行异常：${t.javaClass.simpleName}: ${t.message}")
                }
            if (result.cloudPending) deferredCloud.addAll(listOf("cloud_build", "cloud_job"))
            if (result.ok && result.images.isNotEmpty()) {
                images?.addAll(result.images)
            }
            val rec = call.copy(
                status = if (result.ok) ToolStatus.SUCCESS else ToolStatus.FAILED,
                // 工具结果**完整**回灌，不再落盘压缩。v1.6 曾把超长结果换成
                // 「头尾 + 路径」的摘要，结果模型到后面忘了自己做过什么，
                // 长任务里原地打转。用户明确选择：宁可上下文变大、设备卡顿，
                // 也要让模型看得见每一次操作的完整结果。
                result = result.content,
                summary = summary,
                startedAt = startedAt,
                elapsedMs = System.currentTimeMillis() - startedAt,
                artifact = if (result.ok) result.artifact else "",
            )
            out += rec
            updateToolCall(messageId, rec)
            task?.record(task.task.copy(pendingTool = "", state = TaskState.RUNNING,
                detail = tool.name + if (result.ok) " 已完成" else " 失败"))
        }
        return out
    }

    private suspend fun awaitApproval(
        call: ToolCallRecord,
        tool: AgentTool,
        summary: String,
        args: JsonObject,
    ): ApprovalDecision {
        val deferred = CompletableDeferred<ApprovalDecision>()
        approvalDeferred = deferred
        val isShell = tool.name == "adb_shell"
        val command = if (isShell) args.strOf("command").orEmpty() else ""
        _approval.value = PendingApproval(
            callId = call.id,
            toolName = tool.name,
            summary = summary,
            arguments = call.arguments,
            safety = tool.safety,
            sessionScoped = ApprovalPolicy.isSessionScoped(tool.name, args),
            purpose = args.strOf("purpose").orEmpty(),
            command = command,
            danger = isShell && com.dshwatch.domain.shell.ShellRules.classify(command) ==
                com.dshwatch.domain.shell.ShellRisk.DANGER,
            categoryLabel = if (isShell) ApprovalPolicy.shellCategory(command).label else "",
        )
        return try {
            deferred.await()
        } finally {
            _approval.value = null
            approvalDeferred = null
        }
    }

    private fun needsApproval(
        settings: AppSettings,
        tool: AgentTool,
        args: JsonObject,
        mustConfirm: Set<String> = emptySet(),
    ): Boolean =
        ApprovalPolicy.needsApproval(
            settings = settings,
            toolName = tool.name,
            safety = tool.safety,
            args = args,
            sessionApproved = sessionApproved,
            mustConfirm = mustConfirm,
        )

    /**
     * 把远端会话 id 记到供应商上。
     *
     * 只影响「下一次新建对话从哪儿开始」，不改当前会话 —— 它自己已经带着 id。
     * 写失败也不影响这一轮：最坏结果只是下次又在电脑上开一个新会话。
     */
    private suspend fun rememberRemoteSession(providerId: String, sessionId: String) {
        if (providerId.isBlank()) return
        runCatching {
            settingsRepo.update { st ->
                val idx = st.providers.indexOfFirst { it.id == providerId }
                if (idx < 0 || st.providers[idx].lastRemoteSession == sessionId) return@update st
                val list = st.providers.toMutableList()
                list[idx] = list[idx].copy(lastRemoteSession = sessionId)
                st.copy(providers = list)
            }
        }
    }

    /** 把某条助手消息里的工具记录替换成最新状态，并落盘 */
    private suspend fun updateToolCall(messageId: String, record: ToolCallRecord, save: Boolean = true) {
        ioMutex.withLock {
            val list = _messages.value
            val idx = list.indexOfFirst { it.id == messageId }
            if (idx < 0) return@withLock
            val message = list[idx]
            val calls = message.toolCalls.toMutableList()
            val pos = calls.indexOfFirst { it.id == record.id }
            if (pos >= 0) calls[pos] = record else calls.add(record)
            val updated = list.toMutableList().also { it[idx] = message.copy(toolCalls = calls) }
            _messages.value = updated
            if (!save) return@withLock
            _conversation.value?.let { conv ->
                if (idx == updated.lastIndex) store.saveToolTail(conv.id, updated[idx]) else persist(conv, updated)
            }
        }
    }

    // ---------------- 收尾 ----------------

    private suspend fun finalize(
        conversationId: String,
        messageId: String,
        text: String,
        reasoning: String,
        status: MessageStatus,
        usage: TokenUsage?,
        error: String,
        provider: Provider? = null,
        model: String = "",
        estimated: Boolean = false,
        titleOverride: String? = null,
        remoteSessionId: String? = null,
        toolCalls: List<ToolCallRecord> = emptyList(),
        /**
         * 重新生成时传入的历史版本。非空才写回 —— 工具轮的中途定稿不能碰它，
         * 否则同一轮会重复追加好几个版本。
         */
        previousVersions: List<com.dshwatch.domain.model.MessageVersion> = emptyList(),
    ) {
        ioMutex.withLock {
            val current = _messages.value
            val idx = current.indexOfFirst { it.id == messageId }
            if (_conversation.value?.id != conversationId || idx < 0) return@withLock
            val updated = if (idx >= 0) {
                current.toMutableList().also {
                    val existing = it[idx]
                    val versions = if (previousVersions.isEmpty()) {
                        existing.versions
                    } else {
                        previousVersions + com.dshwatch.domain.model.MessageVersion(
                            content = text,
                            reasoning = reasoning,
                            usage = usage,
                            createdAt = existing.createdAt,
                            status = status,
                            model = model.ifBlank { existing.model },
                        )
                    }
                    it[idx] = existing.copy(
                        content = text,
                        reasoning = reasoning,
                        status = status,
                        usage = usage,
                        error = error,
                        // 工具卡片在 executeTools 期间会被逐步更新，这里不能覆盖掉
                        toolCalls = if (existing.toolCalls.isNotEmpty()) existing.toolCalls else toolCalls,
                        versions = versions,
                        versionIndex = if (versions.isEmpty()) 0 else versions.lastIndex,
                    )
                }.toList()
            } else {
                current
            }
            _messages.value = updated

            val prevConv = _conversation.value
            val conv = (prevConv ?: Conversation(id = conversationId)).copy(
                id = conversationId,
                title = titleOverride ?: prevConv?.title ?: "新对话",
                updatedAt = System.currentTimeMillis(),
                usage = (prevConv?.usage ?: TokenUsage.ZERO) + (usage ?: TokenUsage.ZERO),
                remoteSessionId = remoteSessionId ?: prevConv?.remoteSessionId.orEmpty(),
            )
            _conversation.value = conv
            persist(conv, updated)
        }
    }

    private suspend fun recordUsage(
        usage: TokenUsage,
        provider: Provider,
        model: String,
        conversationId: String,
        estimated: Boolean,
    ) {
        if (usage.isEmpty) return
        usageRepo.record(
            UsageRepository.makeRecord(
                usage = usage,
                providerId = provider.id,
                providerName = provider.name,
                model = model.ifBlank { provider.defaultModel },
                conversationId = conversationId,
                priceInPerMillion = provider.priceInPerMillion,
                priceOutPerMillion = provider.priceOutPerMillion,
                estimated = estimated,
            )
        )
    }

    private fun buildSystemPrompt(
        provider: Provider,
        settings: AppSettings,
        workDir: String,
    ): String {
        val base = if (provider.systemPrompt.isNotBlank()) {
            if (provider.customPrompt.isNotBlank()) {
                provider.systemPrompt + "\n\n补充要求：\n" + provider.customPrompt
            } else {
                provider.systemPrompt
            }
        } else {
            PromptPresets.compose(
                presetId = provider.presetId.ifBlank { settings.activePresetId },
                customPrompt = provider.customPrompt,
                settings = settings,
            )
        }
        // Agent 模式下追加一段工具使用约定：
        // 不加的话模型经常把工具当装饰不用，或者凭记忆编造实时信息。
        //
        val agentHint = if (settings.agentMode != AgentMode.OFF && !forceAgentOff) {
            // 只写「怎么用」，参数细节留在各工具的 description 里 —— 两边不重复讲
            "\n\n" + AgentGuide.PROMPT + workspaceHint(workDir)
        } else {
            ""
        }
        // QQ 等外部通道的附加约定（回复要短、不要用 Markdown 表格…）。
        // 主引擎这里是空串，不影响任何现有行为。
        val extra = extraSystemPrompt().trim()
        val extraBlock = if (extra.isEmpty()) "" else "\n\n" + extra
        return base + agentHint + extraBlock
    }

    /**
     * 工作空间约定。
     *
     * 这段是**必须**的。不给的话，模型会把自己「以为」的绝对路径
     * （`/data/data/<包名>/files/workspace/index.html`）直接当参数传进来，
     * 而沙盒只接受相对路径 —— 于是文件被写进深层嵌套目录，
     * 接着 `build_project` 报「找不到入口文件」，现象极难排查。
     * 详见 [com.dshwatch.data.workspace.WorkspacePaths] 的注释。
     */
    private fun workspaceHint(workDir: String): String {
        val abs = runCatching { workspaceRoot() }.getOrDefault("")
        val label = workDir.trim().trim('/').ifBlank { "工作空间根目录" }
        return buildString {
            append("\n\n【工作空间】\n")
            append("你有一个私有工作目录：**").append(label).append("**。")
            append("每个会话一个独立目录，所以不同会话的产物不会互相覆盖。\n")
            append("所有文件类工具的 path 一律用**相对于当前工作目录的相对路径**，")
            append("**不要**把 `").append(label).append("` 这个前缀也写进去：\n")
            append("  ✅ index.html    ✅ src/app.js    ✅ mysite/index.html\n")
            append("  ❌ ").append(label).append("/index.html（重复了，会被当成子目录）\n")
            append("  ❌ /data/data/<包名>/files/workspace/index.html\n")
            append("  ❌ data/data/<包名>/files/workspace/index.html\n")
            append("带上绝对路径前缀会被当成普通目录名，文件会被写进莫名其妙的深层目录，构建也会失败。\n")
            append("需要在一个项目里分多个文件时，用自己的子目录（如 mysite/index.html、mysite/app.js），互不冲突。\n")
            append("**写长内容要分段**：单次 write_file 的内容建议控制在 200 行以内。")
            append("更长的文件先 write_file 写入骨架，再用 append_file 逐段追加 —— ")
            append("一次性写完很容易超出单次输出上限、导致参数被截断而整次调用失败。\n")
            if (abs.isNotBlank()) {
                append("（工作空间在你设备上的真实位置是 ")
                append(abs)
                append("，仅供你理解，**不要**把它写进任何参数。）")
            }
        }
    }

    /**
     * 把一条落盘的消息翻译成协议消息。
     *
     * ⚠️ 带工具调用的助手消息必须**展开成 1 + N 条**：
     *   1 条 assistant(tool_calls) + 每个已落定的调用各 1 条 role=tool。
     * 只发 assistant(tool_calls) 而不发 tool 结果，服务端会返回
     * "An assistant message with 'tool_calls' must be followed by tool messages
     *  responding to each 'tool_call.id'"。
     */
    private fun ChatMessage.toTurns(attachTexts: Map<String, String> = emptyMap()): List<ChatTurn> {
        if (role == Role.SYSTEM) return emptyList()

        if (toolCalls.isNotEmpty()) {
            // 只有「已经终结」的调用才能进历史：还在跑 / 被跳过的没有结果可回传，
            // 一起发出去就是缺 tool 消息。
            val settled = toolCalls.filter { it.isSettled }
            if (settled.isEmpty()) {
                return if (content.isBlank()) {
                    emptyList()
                } else {
                    listOf(ChatTurn(role = role.wire, content = content))
                }
            }
            return buildList {
                add(
                    ChatTurn(
                        role = "assistant",
                        content = content,
                        toolCalls = settled,
                        reasoning = reasoning,
                    )
                )
                settled.forEach { call ->
                    add(
                        ChatTurn(
                            role = "tool",
                            content = call.result.ifBlank { "(无输出)" },
                            toolCallId = call.id,
                        )
                    )
                }
            }
        }

        /*
         * 附件正文拼在用户消息末尾。
         *
         * 不另发一条 role=user 的「文件内容」消息：那样一轮对话里会出现两条用户消息，
         * 有些服务端会拒（要求严格 user/assistant 交替），而拼在正文里对所有
         * OpenAI 兼容端点都成立。分隔符用明确的文件名，模型才知道哪段属于哪个文件。
         */
        val filesBlock = if (role == Role.USER) {
            attachments.filter { it.ok && it.kind != com.dshwatch.domain.model.AttachmentKinds.IMAGE }
                .map { att ->
                    val body = attachTexts[att.id]?.takeIf { it.isNotBlank() } ?: "（未能读取文件正文）"
                    "【文件：${att.name}】\n$body\n【文件结束：${att.name}】"
                }
                .joinToString("\n\n")
        } else {
            ""
        }
        val mergedContent = when {
            filesBlock.isBlank() -> content
            content.isBlank() -> filesBlock
            else -> "$content\n\n$filesBlock"
        }

        /*
         * 只带用户消息的图。
         *
         * 助手消息上挂的是「模型生成的图」，把它当输入再发回去既没意义
         * （模型看不见自己刚生成的产物），又会让下一轮请求体白白翻倍。
         * 用户上传的图片附件也归到 images —— 走的是同一条多模态通道。
         */
        val images = if (role == Role.USER) {
            media.filter { it.kind == MediaKind.IMAGE && it.isReady }
                .mapNotNull { it.localFile()?.absolutePath } +
                attachments.filter {
                    it.ok && it.kind == com.dshwatch.domain.model.AttachmentKinds.IMAGE
                }.mapNotNull { it.path.takeIf { p -> p.isNotBlank() && java.io.File(p).exists() } }
        } else {
            emptyList()
        }
        if (mergedContent.isBlank() && images.isEmpty()) return emptyList()
        return listOf(
            ChatTurn(
                role = role.wire,
                content = mergedContent,
                images = images,
                reasoning = if (role == Role.ASSISTANT) reasoning else "",
            )
        )
    }

    private fun setStreaming(value: Boolean) {
        if (_streaming.value == value) return
        _streaming.value = value
        onStreamingChanged?.invoke(value)
    }

    private fun autoTitle(text: String): String {
        val line = text.replace(Regex("\\s+"), " ").trim()
        return if (line.length <= 18) line else line.take(18) + "…"
    }

    data class Banner(val text: String)

    companion object {

        /**
         * 兜底步数上限。
         *
         * 正常情况下靠 ProgressTracker 停（它检测"原地打转"）；
         * 这个数字只是防止病态场景真的跑飞，正常任务永远碰不到。
         */
        private const val HARD_STEP_CEILING = 200

        /**
         * 养鱼场景唯一开放的工具。
         *
         * 写在引擎里而不是让工具自己决定：工具是"能力"，场景是"允不允许用"。
         * 放在同一个地方，加第二个养鱼工具时改一行就够，也不会有人在酒馆里
         * 顺手把工具面放开。
         */
        private val FISH_TOOL_WHITELIST = setOf("schedule_proactive", "fish_skin")

        private const val TAG = "ChatEngine"

        /**
         * 重试时补在系统提示末尾的一句。
         *
         * 只在「上一轮只回了思维链」时用。思考型模型的第一反应是继续想，
         * 不明确禁止，它会拿着放大后的额度再想一遍，正文还是空的。
         */
        private const val DIRECT_ANSWER_HINT =
            "\n\n【这一次只给结果】直接输出要交付的内容本身，" +
                "不要复述思考过程，不要解释，不要加开场白。"

        /**
         * 由插件的「禁用集 + 白名单」算出本次任务真正要拦下的工具。
         *
         * 返回 `(被拦的工具, 白名单是否因为一个都对不上而被忽略)`。
         *
         * 为什么需要第二项：[PluginRegistry] 只认识插件，不认识工具表 ——
         * 「白名单里写的名字是不是真有这个工具」只有拿得到 registry 的这一层才知道。
         * 而一个全错的 `only` 会让**所有**工具消失，症状是「AI 变笨了」，
         * 用户很难联想到插件，所以宁可退回不限制并提示。
         *
         * @param denied 插件要求禁用的工具（只会加，不会减）
         * @param only 插件要求保留的白名单；null 表示没有白名单
         * @param known 本机实际注册的工具名
         */
        internal fun blockedTools(
            denied: Set<String>,
            only: Set<String>?,
            known: Collection<String>,
        ): Pair<Set<String>, Boolean> {
            if (only == null) return denied to false
            if (known.none { it in only }) return denied to true
            return buildSet {
                addAll(denied)
                known.forEach { if (it !in only) add(it) }
            } to false
        }

        /** 等用户回答 ask_user 的最长时间；超时后交给模型自行收尾 */
        private const val QUESTION_TIMEOUT_MS = 5 * 60 * 1000L

        /**
         * 单个工具结果回灌给模型的**目标**长度。
         *
         * 已停用（2026-10-19）：v1.6 曾把超长结果整份落盘、回灌「头 + 尾 + 路径」
         * 摘要，但模型因此忘了自己做过什么，长任务里原地打转。用户明确要求
         * 「不要截断上下文，即使导致设备卡顿也不要」，现在工具结果全文回灌。
         * 落盘能力保留在 [ToolResultCompactor]，供插件与工作空间翻查使用。
         */
        const val MAX_TOOL_RESULT_CHARS = ToolResultCompactor.THRESHOLD
    }
}
