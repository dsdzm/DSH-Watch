package com.dshwatch.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class Role(val wire: String, val label: String) {
    SYSTEM("system", "系统"),
    USER("user", "我"),
    ASSISTANT("assistant", "DSH");

    companion object {
        fun fromWire(w: String?): Role = when (w?.lowercase()) {
            "system", "developer" -> SYSTEM
            "user" -> USER
            else -> ASSISTANT
        }
    }
}

@Serializable
enum class MessageStatus {
    PENDING,
    STREAMING,
    DONE,
    STOPPED,
    ERROR,
}

/** 一次请求/回答的 token 计量。字段名对齐 OpenAI 兼容协议的 usage 结构。 */
@Serializable
data class TokenUsage(
    val prompt: Int = 0,
    val completion: Int = 0,
    val reasoning: Int = 0,
    val cached: Int = 0,
) {
    val total: Int get() = prompt + completion

    val isEmpty: Boolean get() = prompt == 0 && completion == 0

    operator fun plus(other: TokenUsage): TokenUsage = TokenUsage(
        prompt = prompt + other.prompt,
        completion = completion + other.completion,
        reasoning = reasoning + other.reasoning,
        cached = cached + other.cached,
    )

    companion object {
        val ZERO = TokenUsage()
    }
}

/** 一次工具调用的完整生命周期 */
@Serializable
enum class ToolStatus {
    /** 模型已请求，尚未处理 */
    PENDING,

    /** 等待用户审批 */
    AWAITING_APPROVAL,

    /** 执行中 */
    RUNNING,

    SUCCESS,
    FAILED,

    /** 用户拒绝执行 */
    DENIED,

    /** 因为停止 / 步数超限被跳过 */
    SKIPPED,
}

/**
 * 工具调用记录。
 * 作为 [ChatMessage.toolCalls] 挂在助手消息上，同时也会被翻译成协议里的
 * assistant.tool_calls 与 role=tool 两种消息发回模型。
 */
@Serializable
data class ToolCallRecord(
    /** 模型给出的调用 id，回传 role=tool 时必须原样带回去 */
    val id: String,
    val name: String,
    /** 模型给的原始 JSON 字符串（流式拼接出来的），回传时要原样回去 */
    val arguments: String = "",
    val status: ToolStatus = ToolStatus.PENDING,
    /** 执行结果（已截断），回传给模型的内容 */
    val result: String = "",
    /** 界面上展示的一行参数摘要 */
    val summary: String = "",
    val startedAt: Long = 0L,
    val elapsedMs: Long = 0L,
    /**
     * 这次调用产出的文件（工作空间内相对路径）。
     * 目前只有 build_project 会填；界面据此渲染成可打开/导出的「产物卡片」。
     */
    val artifact: String = "",
) {
    val isSettled: Boolean
        get() = status == ToolStatus.SUCCESS || status == ToolStatus.FAILED ||
            status == ToolStatus.DENIED || status == ToolStatus.SKIPPED
}

/**
 * 发给模型的一条历史消息。
 * 普通文本 / 带工具调用的助手消息 / 工具执行结果，三种形态用同一个结构表达。
 */
data class ChatTurn(
    val role: String,
    val content: String = "",
    val toolCalls: List<ToolCallRecord> = emptyList(),
    val toolCallId: String = "",
    /**
     * 随这条消息一起发出去的图片（本地绝对路径）。
     *
     * 只有视觉模型才会带；序列化时统一转成 `data:` URL。
     * 用路径而不是 Bitmap：请求构造在 IO 线程，编解码必须在那一刻做，
     * 提前塞进内存会让长会话把整段历史都钉在堆里。
     */
    val images: List<String> = emptyList(),
    /**
     * 这条助手消息的思维链原文。
     *
     * DeepSeek 的 thinking 模式要求**多轮对话把上一轮的 reasoning_content 原样带回**，
     * 少了它整个请求会被 400 拒绝：
     * `The 'reasoning_content' in the thinking mode must be passed back to the API.`
     * 所以它不是「展示用的附属信息」，而是协议的一部分。
     * 非 DeepSeek 供应商不读它（部分严格网关见到未知字段会 400），
     * 是否真的发出去由 `ChatRequest.echoReasoning` 决定。
     */
    val reasoning: String = "",
) {
    val isEmpty: Boolean get() = content.isBlank() && toolCalls.isEmpty() && images.isEmpty()
}

/** 一条回答的某一版，字段与 [ChatMessage] 里参与「那一版内容」的部分一一对应 */
@Serializable
data class MessageVersion(
    val content: String = "",
    val reasoning: String = "",
    val usage: TokenUsage? = null,
    val createdAt: Long = 0L,
    val status: MessageStatus = MessageStatus.DONE,
    val model: String = "",
)

@Serializable
data class ChatMessage(
    val id: String,
    val role: Role,
    val content: String = "",    /** DeepSeek-R1 / o 系列的思维链内容，单独存放便于折叠展示 */
    val reasoning: String = "",
    val createdAt: Long = 0L,
    val status: MessageStatus = MessageStatus.DONE,
    val model: String = "",
    val providerId: String = "",
    val usage: TokenUsage? = null,
    val error: String = "",
    /** 触发本条回答的用户消息 id，用于「重新生成」 */
    val parentId: String = "",
    /** Agent 模式下这一轮发起的工具调用 */
    val toolCalls: List<ToolCallRecord> = emptyList(),
    /** Agent 模式下的第几步，从 1 开始；0 表示普通对话 */
    val stepIndex: Int = 0,
    /**
     * 这条消息附带的图片 / 视频。
     *
     * 用户消息：手动挑的图（作为多模态输入发给视觉模型）。
     * 助手消息：模型生成的结果（`agnes-image-*` / `agnes-video-*`）。
     * 默认空列表，老会话的 JSON 反序列化不受影响。
     */
    val media: List<MediaRef> = emptyList(),

    /**
     * 用户随这条消息上传的文件（txt/docx/pdf/图片…）。
     *
     * 只在用户消息上有值。正文不进 JSON，见 [Attachment] 的说明。
     */
    val attachments: List<Attachment> = emptyList(),

    /**
     * 这一轮回答的历史版本。
     *
     * 重新生成时旧回答**不删**，而是往这里追加一份快照 —— 用户在界面上
     * 可以 `‹ 2/3 ›` 来回翻。之前是直接丢掉重来，问一句「还是上一个说法好」
     * 就只能再生成一次碰运气。
     *
     * 存快照而不是在消息列表里长出一条并列的消息：列表是线性的，
     * 多一条会同时出现在上下文、搜索、导出和计数里；版本只是同一条
     * 消息的几种说法，不该改变「这个会话说了几句话」。
     */
    val versions: List<MessageVersion> = emptyList(),

    /** 当前显示第几版，对应 [versions] 的下标；列表为空时无意义 */
    val versionIndex: Int = 0,
) {
    val isStreaming: Boolean get() = status == MessageStatus.STREAMING
    val hasReasoning: Boolean get() = reasoning.isNotBlank()
    val hasToolCalls: Boolean get() = toolCalls.isNotEmpty()
    val hasMedia: Boolean get() = media.isNotEmpty()

    /** 显示和删除共用的回合边界。老记录没有 parentId，按相邻的问答配对。 */
    internal fun continuesTurnAfter(previous: ChatMessage): Boolean {
        if (role != Role.ASSISTANT) return false
        return when (previous.role) {
            Role.USER -> parentId.isEmpty() || parentId == previous.id
            Role.ASSISTANT -> parentId == previous.parentId ||
                // 主动发言逐步挂在上一条消息下，第一步不能连带删除上一轮。
                (stepIndex > 1 && parentId == previous.id)
            Role.SYSTEM -> false
        }
    }

    /** 有多个版本时才值得显示切换器 */
    val hasVersions: Boolean get() = versions.size > 1

    /** 把当前内容存成一份快照（重新生成前调用） */
    fun snapshot(): MessageVersion = MessageVersion(
        content = content,
        reasoning = reasoning,
        usage = usage,
        createdAt = createdAt,
        status = status,
        model = model,
    )

    /** 还在生成中的媒体（界面据此显示进度而不是空图） */
    val pendingMedia: MediaRef? get() = media.firstOrNull { it.isBusy }
}

@Serializable
data class Conversation(
    val id: String,
    val title: String = "新对话",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val providerId: String = "",
    val model: String = "",
    val presetId: String = "",
    val usage: TokenUsage = TokenUsage.ZERO,
    val messageCount: Int = 0,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    /** DSH 服务器模式下的远端会话 id；直连模式为空 */
    val remoteSessionId: String = "",
    /**
     * 本会话的工作目录（相对于工作空间根），例如 `progress/a1b2c3`。
     *
     * agent 的所有文件操作都相对它解析 —— 这样多个会话的产物互不干扰，
     * 也就不会再出现「上个会话留下的 index.html 被这个会话的 build 捡走」。
     * 空串表示直接用工作空间根目录（老会话就是这种，保持兼容）。
     */
    val workDir: String = "",
    /**
     * 使用场景：`coding` / `tavern` / `writing`。
     *
     * 会话创建时定死，之后不随设置里的「当前场景」变化 —— 一个会话就是一件事，
     * 在角色扮演会话里切到编程场景不应该让这个会话长出工具面。
     * 空串（老会话）按编程处理，与升级前行为一致。
     */
    val scene: String = "",
    /** 角色卡 / 写作设定卡的 id；编程场景为空 */
    val roleCardId: String = "",
    /**
     * 长期记忆压缩点：发给模型的历史从这个下标开始。
     *
     * 0 表示从未压缩。压缩后它等于当时的消息总数，于是更早的内容不再进请求，
     * 由记忆文档（`memory/<cardId>.md`）承载。**对话记录本身一条都不删**，
     * 用户往上翻照样看得见。
     */
    val tavernTurn: Int = 0,
) {
    val displayTitle: String get() = title.ifBlank { "新对话" }
}
