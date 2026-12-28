package com.dshwatch.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ProviderType {
    /** 直连任意 OpenAI 兼容 /chat/completions 服务（DeepSeek 官方、中转站、本地 Ollama…） */
    OPENAI_COMPAT,

    /** 连接自己电脑上运行的 DSH（dsh-workspace 远程访问协议） */
    DSH_SERVER,
}

/**
 * [ProviderType.OPENAI_COMPAT] 下具体走哪一个端点。
 *
 * 这两者不是两家供应商，而是同一份 Key 背后的两个接口：
 * 鉴权、模型列表、计价完全一致，区别只在请求体形状与流式事件名。
 *
 *  - [CHAT]：`POST /chat/completions`。覆盖面最广 —— DeepSeek、各类中转、
 *    Ollama、vLLM 都只有这一个；
 *  - [RESPONSES]：`POST /responses`。OpenAI 的新接口，Codex 系模型、
 *    服务端内置工具（web_search / file_search / code_interpreter）、
 *    服务端会话与推理摘要只在这里提供。
 *
 * 默认 [CHAT]：老配置反序列化时没有这个字段，必须落回覆盖面最广的那个，
 * 否则升级后所有存量供应商会突然对着不存在的端点发请求。
 */
@Serializable
enum class WireApi { CHAT, RESPONSES }

/**
 * 以哪个客户端的身份发请求。
 *
 * 起因是不少中转站按「客户端」做准入：`okhttp/4.x` 会被当成脚本直接 429 或 403，
 * 而声明成编程客户端就放行。这是**供应商级**设置而不是全局：
 * 同一个 App 可能一边连官方（无所谓）、一边连挑客户端的中转站。
 *
 * 注意它不只是 `User-Agent`：每一档都带自己的配套头，
 * 例如 Codex 的 `originator`、DSH 的 `x-deepseek-harness-session-id`。
 * 只改 UA 是这类设置最容易犯的错 —— 值对上了，网关还是不认。
 * 具体取值见 `net/backend/ClientUa.kt`。
 *
 * 默认 [DEFAULT]：什么都不加，沿用 OkHttp 自带值。老配置没有这个字段时必须落在这里，
 * 否则升级后所有存量供应商的标识会突然变掉，出问题时很难联想到是这次升级。
 */
@Serializable
enum class UserAgentMode {
    DEFAULT,
    DSH,
    /** Codex CLI：`codex_cli_rs/…` + `originator: codex_cli_rs` */
    CODEX,
    CUSTOM,
}

@Serializable
enum class ReasoningEffort(val wire: String?, val label: String) {
    DEFAULT(null, "跟随模型"),
    LOW("low", "低"),
    MEDIUM("medium", "中"),
    HIGH("high", "高"),
}

@Serializable
data class ModelCapabilities(
    val images: Boolean? = null,
    val reasoning: Boolean? = null,
    val temperature: Boolean? = null,
)

@Serializable
data class Provider(
    val id: String,
    val name: String,
    val type: ProviderType = ProviderType.OPENAI_COMPAT,

    /** 形如 https://api.deepseek.com/v1（末尾斜杠可有可无） */
    val baseUrl: String = "",
    val models: List<String> = emptyList(),
    val defaultModel: String = "",

    val temperature: Float = 0.7f,
    val topP: Float = 1f,
    val maxTokens: Int = 2048,
    val contextWindow: Int = 64_000,

    val systemPrompt: String = "",
    val presetId: String = "vibe_coding",
    /** 附加到 system prompt 末尾的自定义指令 */
    val customPrompt: String = "",

    val stream: Boolean = true,
    /** 流式时是否发送 stream_options.include_usage 以拿回精确用量 */
    val requestUsageInStream: Boolean = true,

    val reasoningEffort: ReasoningEffort = ReasoningEffort.DEFAULT,

    /** 计价（元 / 百万 token），用于估算费用；0 表示不显示费用 */
    val priceInPerMillion: Double = 0.0,
    val priceOutPerMillion: Double = 0.0,

    /** DSH_SERVER 专用：远端会话 id 缓存 */
    val lastRemoteSession: String = "",

    /**
     * DSH_SERVER 专用：怎么连上那台电脑。
     *
     * 走 SSH 而不是「填地址 + 配对码」：手表上敲不进 43 位的启动令牌，
     * 也没有摄像头扫码，而 SSH 只需要主机、用户名、密码三样，
     * 且电脑上开一个 sshd 比装插件配中继简单得多。
     */
    val sshHost: String = "",
    val sshPort: Int = 22,
    val sshUser: String = "",
    /** 远端启动命令，默认 `dsh web`；nvm 装的 dsh 可能要写绝对路径 */
    val sshCommand: String = "dsh web",
    /** 远端工作目录（会话的 cwd），空表示登录目录 */
    val sshCwd: String = "",
    /** 首次连接记下的主机密钥指纹，之后每次连接都要比对 */
    val sshFingerprint: String = "",

    /**
     * DSH_SERVER 的第二条路：DSH Remote 服务器。
     *
     * 和 SSH 并列而不是替代：SSH 只要有台能登的电脑就能用，
     * Remote 需要电脑上装 Remote 插件并在服务端登记；两者的取舍写在文档里。
     */
    val remoteServer: String = "",
    /** 本机在服务端的设备 id */
    val remoteDeviceId: String = "",
    /** 要连的那台电脑（Host）的设备 id */
    val remoteHostId: String = "",
    /** 那台电脑在服务端的名字，只用于界面显示 */
    val remoteHostName: String = "",
    /** 那台电脑的身份公钥，握手时用来确认对面确实是它 */
    val remoteHostKey: String = "",

    /**
     * 是否允许把图片作为多模态输入发出去。
     *
     * 默认开：用户主动附图就是要图生文，此时不发等于骗人。
     * 少数中转站见到 `content` 是数组会直接 400，那种情况下用户可以在供应商页关掉，
     * 关掉后附图仍会显示在会话里，只是不进请求。
     */
    val visionInput: Boolean = true,

    /**
     * 这条供应商走「DeepSeek 账号登录」而不是 API Key。
     *
     * 两种凭据打到同一个 `api.deepseek.com`，区别只在请求头：
     * API Key 是 `Authorization: Bearer sk-…`，账号是 `x-dsh-auth-token: …`。
     * 单独一个布尔而不是再开一个 [ProviderType]：类型决定**协议**
     * （OpenAI 兼容 / DSH Remote），账号只是同一套协议下的另一种认证方式 ——
     * 加一个枚举分支，所有 `when (type)` 都要多一条，还容易漏。
     *
     * 打开后 [Provider.baseUrl] 固定指向官方 API，供应商页也不再显示 Key 输入框：
     * 账号赠金只能花在官方端点上，填个中转站地址是发不出去的。
     */
    val accountAuth: Boolean = false,

    /**
     * 直连模式走哪条协议，见 [WireApi]。
     *
     * 只对 [ProviderType.OPENAI_COMPAT] 有意义；DSH_SERVER 有自己的协议，
     * 读这个字段的地方都必须先判类型。
     */
    val wireApi: WireApi = WireApi.CHAT,

    /** 请求头里的客户端标识，见 [UserAgentMode] */
    val uaMode: UserAgentMode = UserAgentMode.DEFAULT,
    /** [UserAgentMode.CUSTOM] 时原样发出去的字符串 */
    val userAgent: String = "",
    val modelCapabilities: Map<String, ModelCapabilities> = emptyMap(),
) {
    fun acceptsImages(model: String): Boolean = modelCapabilities[model]?.images ?: (
        visionInput && (BuiltinProviders.of(id)?.let { model in it.visionModels } ?: true)
    )

    fun effortFor(model: String): ReasoningEffort =
        if (modelCapabilities[model]?.reasoning == false) ReasoningEffort.DEFAULT else reasoningEffort

    val isDshServer: Boolean get() = type == ProviderType.DSH_SERVER

    /**
     * 这条供应商需不需要在手表上选模型。
     *
     * 直连 API 必须选（没有模型名请求直接 400）；DSH 服务器不用 —— 用哪个模型
     * 由电脑上的 harness 决定，手表既看不到也改不了，`defaultModel` 永远是空的。
     * 以前聊天入口一律要求模型非空，于是 DSH 连上了也发不出第一条消息。
     */
    val requiresModel: Boolean get() = type != ProviderType.DSH_SERVER

    /** 是否走 OpenAI Responses 协议 */
    val usesResponses: Boolean
        get() = type == ProviderType.OPENAI_COMPAT && wireApi == WireApi.RESPONSES

    /** 是否由 DeepSeek 账号提供凭据 */
    val usesDeepSeekAccount: Boolean get() = accountAuth

    /**
     * 是不是内置供应商（列表固定、不联网刷新）。
     *
     * 这里必须问注册表，而不是拿单个常量比 —— 1.16 只有 Agnes 一家时写成
     * `id == BuiltinProvider.ID` 是对的，加进智谱之后就变成了「智谱不算内置」：
     * 设置页会给它放地址栏、Key 输入框和「拉取模型」按钮，
     * 用户能直接看到并使用内置 Key，也能把官方全量付费模型拉进列表。
     */
    val isBuiltin: Boolean get() = BuiltinProviders.isBuiltin(id)

    val hasApiKey: Boolean get() = false // 实际判断在 SecureKeyStore，避免把密钥带进内存快照

    fun normalizedBaseUrl(): String {
        var u = baseUrl.trim()
        if (u.isEmpty()) return u
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        return u.trimEnd('/')
    }
}

@Serializable
enum class ThemeMode { SYSTEM, DARK, LIGHT }

/**
 * 屏幕形状。
 *
 * 存在设置里的原因：`Configuration.isScreenRound` 在少数手表 ROM 上会判错
 * （把方表报成圆屏，于是左右白收 16dp），而圆屏和方屏的布局差别很大，
 * 用户需要一条「我自己知道」的出口。`auto` 表示继续信任系统。
 */
object ScreenShapes {
    const val AUTO = "auto"
    const val ROUND = "round"
    const val SQUARE = "square"

    val all = listOf(AUTO, ROUND, SQUARE)

    fun of(id: String): String = id.takeIf { it in all } ?: AUTO

    /** 最终是否按圆屏布局：显式选择优先，其次看系统检测值 */
    fun resolve(choice: String, detected: Boolean): Boolean = when (of(choice)) {
        ROUND -> true
        SQUARE -> false
        else -> detected
    }
}

/**
 * 对话页布局。
 *
 * 存字符串而不是枚举：设置整包 JSON 落盘，枚举改名会让老用户整包读不回来。
 */
object ChatLayouts {
    const val BUBBLE = "bubble"
    const val CARD = "card"
    const val MINIMAL = "minimal"

    val all = listOf(BUBBLE, CARD, MINIMAL)

    fun of(id: String): String = id.takeIf { it in all } ?: BUBBLE

    /**
     * 当前设备可选的布局。
     *
     * 参数留着是为了调用点不用改：环形布局已经删掉，方屏圆屏都是这三套。
     * 老用户设置里存过 "ring" 的，[of] 会把它落回气泡。
     */
    @Suppress("UNUSED_PARAMETER")
    fun available(isRound: Boolean): List<String> = all
}

@Serializable
enum class PerfMode {
    /** 依据设备内存/核心数自动选择 */
    AUTO,
    /** 极致省电：关闭动画、强节流、限制渲染条数 */
    POWER_SAVE,
    BALANCED,
    PERFORMANCE,
}

/** Agent 模式下工具的放行策略 */
@Serializable
enum class AgentMode(val label: String, val desc: String) {
    /** 不启用工具，退化成普通对话 */
    OFF("关闭", "不启用工具"),

    /** 每个工具调用都弹窗确认 */
    ASK_EVERY_STEP("每步都问", "每次调用前确认"),

    /** 只读工具直接执行，写操作与联网仍然询问 */
    AUTO_READONLY("只读自动", "只读工具自动执行"),

    /** 全部自动执行 */
    AUTO_ALL("全自动", "全部工具自动执行"),
}

/**
 * agent 工作空间的存放位置。
 *
 * 两个都在应用私有目录下，**都不需要任何存储权限**，区别只在用户能不能直接看到：
 * 外部私有目录（`Android/data/<包名>/files/workspace`）用文件管理器或 USB 连电脑可以看到、拷出来。
 */
@Serializable
enum class WorkspaceLocation(val label: String, val desc: String) {
    INTERNAL("应用内部", "files/workspace，最稳，只有本 App 能访问"),
    EXTERNAL("外部私有", "Android/data/<包名>/files/workspace，文件管理器可见，方便导出"),
}

@Serializable
data class AppSettings(
    val providers: List<Provider> = emptyList(),
    val activeProviderId: String = "",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColor: Boolean = true,
    /**
     * 界面语言：`system` 跟随系统 / `zh` / `en`。
     *
     * 需要手动开关是因为「跟随系统」在部分手表上不可靠：系统 locale 报英文，
     * 但用户要的是中文。留一个显式出口，比去猜 ROM 的行为稳。
     */
    val appLanguage: String = "system",
    /**
     * **已废弃，仅用于从旧存档迁移。** 新代码不要读它，用 [uiScale]。
     *
     * v1.15.21 及以前这里还有一个独立的「字号」滑块，它只改 `Density.fontScale`：
     * 文字变大、卡片和间距不变。于是字号和界面大小变成两个**相乘**的轴 ——
     * 先调缩放再调字号、或先调字号再调缩放，最终字号相对容器的比例都会被放大，
     * 字撑出卡片、内容顶到圆周外被切掉。单独调其中一个反而是正常的，
     * 所以用户反馈成了「两个一起调才出问题」。
     *
     * v1.15.22 起两者合并成一个轴（[uiScale]），迁移时把旧值乘进 uiScale
     * 再把它归 1.0，详见 SettingsRepository.migrate。
     */
    val fontScale: Float = 1.0f,
    /**
     * 界面整体缩放（1.0 = 标准）。缩放的是密度而不是字号，因此卡片、间距、
     * 图标会跟着一起变。只在 [uiScaleAuto] 关闭时生效。
     *
     * 为什么需要：界面按 320dp 宽设计，而 412×502 px 的屏若按 320dpi 报告，
     * 可用宽度只有 206dp，整套界面等比放大后必然溢出。手动滑块是给
     * 自动值不合口味、或某些 ROM 密度虚标的设备留的出口。
     */
    val uiScale: Float = 1.0f,
    /**
     * 界面大小是否跟随本机自动。
     *
     * 默认开：绝大多数用户不会去外观页里找一个「界面大小」滑块，
     * 而高 dpi 设备一上手就是溢出的界面。自动值按 `可用宽度 / 320dp` 算，
     * 正常表盘上约等于 1.0，不会改变现有观感。
     */
    val uiScaleAuto: Boolean = true,
    val perfMode: PerfMode = PerfMode.AUTO,
    /** 覆盖性能档的渲染条数，0 = 跟随性能档 */
    val maxRenderedMessagesOverride: Int = 0,
    val streamThrottleOverrideMs: Int = 0,
    val keepScreenOn: Boolean = false,
    val haptics: Boolean = true,
    /** 流式生成时挂前台服务，锁屏不中断 */
    val foregroundService: Boolean = true,
    /**
     * 选附件时优先用**内置**文件浏览器。
     *
     * 默认 true，因为 `ACTION_OPEN_DOCUMENT` 依赖设备上有一个响应它的文件管理器：
     * 一部分手表 ROM 把它整个删了，`OpenDocument` 静默失败 —— 用户点「＋文件」
     * 之后什么都没发生，附件功能等于不存在。内置浏览器不依赖任何第三方 App。
     *
     * 关掉就退回系统选择器。有正常文件管理器的设备上，系统那套能翻到更多地方
     * （网盘、SAF 里的第三方存储），所以这个开关必须留着。
     */
    val builtinFilePicker: Boolean = true,
    /**
     * 启动后自动检查更新（一天最多一次）。
     *
     * 关掉之后只能从「关于 → 检查更新」手动查。默认开：手表上没人会主动去点
     * 那个入口，而版本落后带来的问题（尤其是崩溃修复）恰恰需要它主动被发现。
     */
    val autoCheckUpdate: Boolean = true,
    /**
     * 更新通道：`stable` 稳定版 / `beta` 测试版。
     *
     * 存字符串而不是枚举：设置是要能跨版本读写的 JSON，枚举多一个分支时老存档
     * 会反序列化失败。解析统一走 `UpdateChannel.of()`，认不出的值按稳定版处理。
     */
    val updateChannel: String = "stable",
    /** 上次自动检查的时间戳（毫秒），0 表示从没查过。只用来做 24h 节流 */
    val lastUpdateCheckAt: Long = 0,
    val autoScroll: Boolean = true,
    val showReasoning: Boolean = true,
    val showTokenBadge: Boolean = true,
    val activePresetId: String = "vibe_coding",

    // ---------------- Agent ----------------
    /** 默认全自动：用户明确选择了这个策略 */
    val agentMode: AgentMode = AgentMode.AUTO_ALL,
    /** 单次任务最多跑几步，防止在手表上无限循环烧 token */
    val maxAgentSteps: Int = 8,
    /** 连续 3 步工具调用全部失败时是否自动停止 */
    val stopOnConsecutiveToolFailures: Boolean = true,
    /**
     * 上下文折叠阈值：历史估算占用超过「模型窗口 × 这个比例」时，
     * 把更早的工具输出压成一行（`TokenEstimator.foldToBudget`）。
     *
     * 0 = 关闭折叠，回到老行为：只要不超出真实窗口就一条不动，超了就硬截断。
     *
     * 默认 0.6 而不是更激进的值：折叠会让模型看不到工具输出的细节，
     * 它可能因此重读一遍文件 —— 折得太早反而更费。0.6 是「装得下就别折腾，
     * 快装不下了才动手」的分界。
     */
    val contextFoldRatio: Float = 0.6f,
    /** 用户点过「总是允许」的工具名 */
    val autoApprovedTools: Set<String> = emptySet(),

    /**
     * 设备操控：让模型通过无障碍服务读屏并操作手表上的其他 App。
     *
     * 默认关，而且是**必须由用户在设备上亲手打开**的那一类开关 ——
     * 它意味着「模型能看到我屏幕上的内容」。默认开的话，
     * 用户是在完全不知情的情况下把这块权限交出去的。
     *
     * 开关为 false 时四个 device_* 工具连 schema 都不进请求（见 [AgentTool.enabled]）。
     */
    val deviceControlEnabled: Boolean = false,

    /**
     * Shizuku 提权：借 adb（shell 用户）权限跑命令。
     *
     * 默认关。它不是 root，但足以装应用、改屏幕、清数据 —— 所以和
     * [deviceControlEnabled] 一样，必须由用户亲手打开，而且打开之后
     * 每条命令仍然要过一次审批（见 [com.dshwatch.domain.agent.ApprovalPolicy]）。
     */
    val shizukuEnabled: Boolean = false,

    /**
     * ADB 直连通道。与 [shizukuEnabled] 同权（都是 shell 用户），但走 TCP + RSA 认证，
     * 不依赖 Shizuku 服务进程。给 Shizuku 起不来的机型留一条备用通道。
     *
     * 默认关：它意味着「设备接受一条来自局域网的调试连接」，必须由用户在
     * 设置页里填地址、亲手连接一次才算启用。
     */
    val adbEnabled: Boolean = false,

    /**
     * 已经「始终允许」的提权命令类别（install / logs / display / battery / other）。
     *
     * 只记类别不记命令：用户同意「装应用总是允许」，下次装别的应用不该再问；
     * 但他没同意的事（改屏幕）仍然要问。危险命令永远不写进这里。
     */
    val shellGrants: Set<String> = emptySet(),

    // ---------------- 初次引导 / 外观 ----------------
    /**
     * 是否完成首次启动引导。
     * false 时 [com.dshwatch.ui.AppRoot] 直接进引导页，不渲染任何主界面。
     */
    val onboardingDone: Boolean = false,

    /**
     * 是否看完新手教学（引导页之后的「什么是 API Key / 温度怎么调」那几页）。
     *
     * 与 [onboardingDone] 分开：引导页选的是外观与场景，教学页讲的是配置概念。
     * 拆成两个标记是为了让老用户升级后**也能看到**教学页 ——
     * 他们的 onboardingDone 早就是 true 了，合并成一个标记等于永远不展示。
     */
    val tutorialDone: Boolean = false,

    /**
     * 用户是否主动删掉了内置供应商。
     *
     * 删掉之后不再自动补回来 —— 否则每次读设置都会重新注入，
     * 表现为「删了又出现」，比没有这个功能更让人困惑。
     */
    val builtinDismissed: Boolean = false,

    /**
     * 逐家记录被删掉的内置供应商 id。
     *
     * 1.17 起内置通道不止一家（Agnes / 智谱）。只有一个布尔的时候，
     * 用户删掉 Agnes 会连智谱一起不再注入 —— 而他从没对智谱做过任何操作。
     * [builtinDismissed] 保留用于兼容旧存档：它仍表示「Agnes 被删过」。
     */
    val builtinDismissedIds: Set<String> = emptySet(),

    /** 屏幕形状：`auto` 跟随系统 / `round` 圆屏 / `square` 方屏 */
    val screenShape: String = ScreenShapes.AUTO,

    /**
     * 用哪一套界面：`auto` 跟随检测 / `watch` 手表 / `phone` 手机。
     *
     * 引导页第一屏会问一次，默认选中检测结果；设置里也能改。
     * 手机布局是完全独立的一套（MD3 底部导航），不复用手表的圆屏骨架，
     * 两者的主题也互不影响 —— 见 [com.dshwatch.ui.phone.PhoneTheme]。
     *
     * 只在这里存一个值、不存「手机主题配色」是有意的：手机界面只有明暗两档，
     * 跟着系统走就够；给它再配一套调色板，只会让「同一个 App 两台设备上颜色不同」
     * 变成一件没人能解释的事。
     */
    val deviceKind: String = DeviceKinds.AUTO,

    /**
     * 用户是否亲手定过 [deviceKind]（引导页点过、或设置里点过）。
     *
     * 用来区分两种 `auto`：
     *  - **从没问过**（老存档）—— 该把当时的检测结果钉下来，老版本只有手表界面，
     *    升级上来的人不该因为一次检测失准就被换掉整套界面；
     *  - **主动选了「自动」**—— 尊重它，每次启动重新检测。
     *
     * 少了这个标记，两种状态在存档里长得一模一样，迁移只能靠猜。
     */
    val deviceKindChosen: Boolean = false,

    /** 对话页布局 id，见 [ChatLayouts] */
    val chatLayout: String = ChatLayouts.BUBBLE,

    /**
     * 用户的主要使用场景：`coding` / `tavern` / `writing`。
     *
     * 引导页会让用户选一次，决定「进 App 落到哪个模式的界面」。
     * 它只是**默认落点**，不影响已有会话的场景（那是会话自己的属性）。
     */
    val useScene: String = "coding",

    /**
     * 上次启动时看到的版本号（如 "1.12"）。
     *
     * 只用来判断「这条一次性说明还要不要再弹」。空串 = 从没记录过，
     * 也就是从更老的版本升上来的用户 —— 该看到的说明都该看到。
     */
    val lastSeenVersion: String = "",

    /** 上次用过的角色卡 / 写作卡，下次进对应场景直接续上 */
    val lastTavernCardId: String = "",
    val lastWritingCardId: String = "",
    /** 酒馆与写作里是否显示思维链与工具调用（默认关闭：用户要的是"只有对话"） */
    val roleplayShowReasoning: Boolean = false,

    // ---------------- 养鱼 ----------------
    /**
     * 养鱼总开关。
     *
     * ## 为什么必须有一个，而且默认关
     *
     * 这个模式和别的模式不一样：它会在**用户不操作的时候**联网。
     * 以前没有这道闸，只要有安排（默认 [fishProactive] 还是开着的），
     * 闹钟就每天照响 —— 用户只是点进养鱼页看了一眼、一句话没说，
     * 之后每天早上七点都会发一次请求，而他从没同意过。
     *
     * 这是**用别人的额度替他做决定**，比"功能藏得深"严重得多。
     * 所以默认关，第一次进养鱼页时问一次，点了「开始」才写进设置。
     *
     * 关着时：不排闹钟、不写动态、不主动说话；打开聊天页只看到启用卡片。
     * 已经聊过的内容不受影响 —— 关掉不是删除。
     */
    val fishEnabled: Boolean = false,

    /**
     * 主动发言开关。
     *
     * 只在 [fishEnabled] 打开之后才有意义。默认开：她已经是一个会先开口的人，
     * 用户既然养了，就该有"她先找你"这件事；不要的话这一项单独关。
     *
     * 注意它只管**每天那四个例行时间**；她自己约的一次性消息（`schedule_proactive`）
     * 不受这个开关影响 —— 那是她在对话里答应过的事，不该被一个设置吞掉。
     */
    val fishProactive: Boolean = true,

    /**
     * 每天主动说话的钟点，`HH:mm` 列表。
     *
     * 默认 7 / 12 / 18 / 22：起床、午饭、下班、睡前。这四个点不是随便定的 ——
     * 它们对应人一天里最可能拿起手机的四次。夜里 0~5 点刻意不设默认值：
     * 手表半夜震一下，用户第二天就会把这个功能关掉。
     */
    val fishProactiveTimes: List<String> = listOf("07:00", "12:00", "18:00", "22:00"),

    /**
     * 允许完全后台：申请「忽略电池优化」。
     *
     * 这不是权限，是一条**意图**：仅表示用户点过这个开关、我们申请过白名单。
     * 真正的状态要看系统（`BatteryKeepAlive.isExempt`），因为：
     *  - 用户可能在系统弹窗上点了「拒绝」；
     *  - 也可能后来在系统设置里手动撤销了。
     *
     * 所以界面上这个开关永远显示**实际状态**，而不是这个字段 —— 字段只用来
     * 记住"用户想要"，用来在下次启动时再解释一遍该去哪开。
     */
    val fishKeepAlive: Boolean = false,

    /**
     * 主动发言默认使用的供应商 / 模型。空 = 跟随当前活动的供应商。
     *
     * 为什么养鱼需要单独一套：主动发言发生在**用户不在场**的时候（早上七点），
     * 而那时"当前供应商"可能停在用户昨晚写代码用的那家。角色说话和写代码
     * 对模型的要求不一样，分开选是合理的；不选就跟随，行为与以前一致。
     */
    val fishProviderId: String = "",
    val fishModel: String = "",

    /**
     * 主题预设 id。
     *
     * 与 [themeMode] 是**正交**的两层：预设决定色板（哪套颜色），
     * themeMode 决定明暗。这样「深色」和「深海蓝」可以自由组合。
     */
    val themePreset: String = "oled",

    /**
     * 外观风格：M3E 纯色 还是 质感玻璃。
     *
     * ## 为什么单独一个字段，而不是继续当主题预设
     *
     * 以前 `themePreset = "glass"` 是七套预设里的一套，和「深海」「樱花」平级。
     * 这是错的：预设是**换颜色**，玻璃是**换材质** —— 两者不是同一个维度。
     * 把材质塞进颜色的列表里，会出现「深海蓝 + 玻璃」这种本该存在、
     * 却在 UI 上无从选起的组合，而「玻璃 + 强调色」又看着像别的预设。
     *
     * 现在拆成两层：
     *
     * | 字段 | 决定 | 取值 |
     * |---|---|---|
     * | [appearance] | 材质：纯色还是玻璃 | [Appearances.M3E] / [Appearances.GLASS] |
     * | [themePreset] | 颜色：哪套色板 | oled / ocean / sakura / … |
     * | [accentColor] | 主色 | blue / teal / violet / … |
     *
     * 玻璃风格下预设仍然生效 —— 它决定底色晕的主色与副色，所以「玻璃 + 樱花」
     * 是粉调玻璃，「玻璃 + 深海」是蓝调玻璃。强调色照样可以换。
     *
     * 默认 M3E：绝大多数用户第一次打开时不该被一个不熟悉的材质接管界面。
     * 引导页会问一次，用户选了什么就是什么。
     */
    val appearance: String = Appearances.M3E,

    /**
     * 卡片这块玻璃是否磨砂（卡片底下的背景糊不糊）。
     *
     * 默认关。两点原因：
     *  - 真模糊要在解码阶段多算一次（见 `SoftBlur`），默认路径要快；
     *  - 玻璃的默认观感（多层低对比渐变）本来就是按「不糊」调的，糊了会改变调性。
     *
     * 只决定**玻璃这块材质**磨不磨砂（奶白、颗粒、更亮的描边）。
     * 背景层糊不糊是另一项 [backgroundBlur]，两者独立：
     * 关掉背景模糊、只开这一项，得到的是「清晰壁纸 + 奶玻璃」。
     *
     * 只在 `appearance = 玻璃` 时有意义；M3E 材质下卡片不透明，看不出差别。
     */
    val glassBlur: Boolean = false,

    /**
     * 背景层（自定义背景图与色晕）是否做高斯模糊。
     *
     * 与 [glassBlur] 拆开，是因为「壁纸柔不柔」和「卡片磨不磨砂」是两件事：
     * 有人要清晰的壁纸配清玻璃，有人要糊掉的底配奶玻璃。
     *
     * 默认开：老版本里开玻璃模糊就会整层糊掉，默认打开才不改变升级后的观感。
     * 与材质无关 —— M3E 的不透明卡片下同样有背景。
     */
    val backgroundBlur: Boolean = true,

    /**
     * **背景**的模糊强度，0~1，0.5 = 标准。
     *
     * 只作用于背景层（[backgroundBlur]）。卡片那块玻璃是 [glassBlurStrength] ——
     * 两者分开是用户明确要求的：背景可以只是轻轻虚掉，卡片却毛到看不见细节。
     * 共用一根轴时，要么背景糊成一片、要么卡片像没糊。
     *
     * 默认 0.5 —— 老版本的 5.3% 正好落在这一档，升级后观感不变。
     */
    val blurStrength: Float = 0.5f,

    /**
     * **卡片玻璃**的模糊强度，0~1，0.5 = 标准。
     *
     * 只在 [glassBlur] 打开时有意义。半径按图宽比例算，且比背景那根重得多 ——
     * 磨砂玻璃的定义就是「比背景糊」。
     */
    val glassBlurStrength: Float = 0.5f,

    /**
     * 卡片背景压暗的档位，0~1，0.5 = 标准。
     *
     * 「压暗」在两种明暗下用不同手段实现同一件事：**卡片把背后的东西盖住多少**。
     *
     *  · 深色：一层黑纱，越高越实（0 时几乎能看穿卡片）；
     *  · 浅色：一层奶白，越高越不透底（白底上再压黑只会发脏，见 Glass.kt）。
     *
     * 0.5 对应上一版写死的那套配比（深色 0.55 / 浅色 0.26），所以升级不改变观感。
     */
    val cardDim: Float = 0.5f,

    /** 强调色 id：在预设色板之上换主色，不改背景与正文层次 */
    val accentColor: String = "blue",

    /**
     * 种子色（`#RRGGBB`）。空串 = 不用莫奈取色，回到「预设 + 强调色」那套手调色板。
     *
     * ## 为什么是颜色本身，不是 id
     *
     * 莫奈取色的核心是「任意一个颜色都能生成一整套色板」。存 id 就只能选那 9 个
     * 预设，以后想从壁纸/图片里取任何颜色都得再加一套表；存颜色本身则是开放的 ——
     * 将来支持「从相册选图取色」时，存进去的仍是同一个字段。
     *
     * ## 与 [dynamicColor] 的关系
     *
     * [dynamicColor] = 「跟随壁纸取色」开关。它开着时种子由壁纸（或自定义背景）
     * 现场算出，**这里的值不生效**；关掉之后才用这个种子。
     * 这也正是主题面板上那句「已由上方自动取色接管，关闭后生效」的含义。
     */
    val seedColor: String = "",

    /**
     * 界面体系：经典 / M3E（见 [UiStyles]）。
     *
     * 这一项决定**用哪一套组件搭页面**，与 [appearance]（材质）、
     * [themePreset]（颜色）互不影响。默认经典：老用户升级后界面不该变样。
     */
    val uiStyle: String = UiStyles.CLASSIC,

    /**
     * 自定义背景图的**文件名**（存在 `files/background/` 下）。空串 = 没有背景图。
     *
     * 为什么只存文件名、不存绝对路径：
     *  - `filesDir` 的绝对路径里带着包名和用户 id，把设置导出到另一台设备上就是错的；
     *  - SAF 给的 `content://` URI 只在授权期内有效，重启或清理后就打不开 ——
     *    所以导入时就把图**拷一份**进来，之后只认自己目录里的文件。
     *
     * 文件名带时间戳，换图时是新文件：旧文件在写入成功后再删，中途失败也不会
     * 出现「设置指向一个已经被覆盖了一半的文件」。
     */
    val customBackground: String = "",

    /** 背景图上那层遮罩的浓度（0~0.9）。太淡会看不清字，太浓等于没有背景图 */
    val customBackgroundDim: Float = 0.45f,

    /**
     * 背景是否虚化。
     *
     * 这里的「虚化」不是实时高斯模糊（见 Theme.kt）：解码时按很低的采样率读进来，
     * 再用双线性放大，观感接近磨砂，成本等于 0。手表上逐帧糊一整屏是不可接受的。
     */
    val customBackgroundFrost: Boolean = true,

    // ---------------- 屏幕 ----------------
    /** 屏幕边角安全边距（dp）。-1 表示按屏幕尺寸自动估算 */
    val cornerInsetDp: Int = -1,

    // ---------------- 品牌形象 ----------------
    /**
     * 是否显示看板娘（聊天空态插图、AI 回复头像）。
     * 关掉之后界面退化成纯文字，「DSH」两个字回到头像位置。
     */
    val showMascot: Boolean = true,

    // ---------------- 工作空间 ----------------
    /**
     * 文件存放位置：内部 / 外部私有目录。
     * 默认用**外部私有目录** —— 用户能通过文件管理器或 USB 直接拿到产物，
     * 这是 agent「在手表上产出东西」之后最需要的一步。设备没有外部私有目录时自动回退内部。
     */
    val workspaceLocation: WorkspaceLocation = WorkspaceLocation.EXTERNAL,

    // ---------------- 本地脚本执行 ----------------
    /**
     * 总开关，**出厂关闭**。
     *
     * 这个工具能执行任意代码，权限比其它所有工具加起来都大，
     * 所以默认状态必须是"没打开"，由用户自己决定要不要给。
     * 即使打开了，`run_script` 仍然每次都弹确认（见 ChatEngine.ALWAYS_CONFIRM_TOOLS）。
     */
    val localExecEnabled: Boolean = false,
    val allowShell: Boolean = true,
    val allowJs: Boolean = true,
    /** 单次脚本执行的超时（秒）。手表 CPU 慢，超过这个时间基本就是写错了 */
    val execTimeoutSec: Int = 20,
    /** 单条输出流保留的字符数（头尾各一半） */
    val execMaxOutputChars: Int = 20_000,

    // ---------------- 云端编译（GitHub Actions）----------------
    /** 同样出厂关闭：它会把代码发到外部 */
    val cloudBuildEnabled: Boolean = false,
    /** 目标仓库，形如 owner/repo */
    val cloudRepo: String = "",
    val cloudRef: String = "main",
    /** 默认使用的 workflow 文件名 */
    val cloudWorkflowFile: String = "dsh-run.yml",
    /** 等待云端运行结束的上限（秒）。Actions 排队 + 构建经常要几分钟 */
    val cloudPollTimeoutSec: Int = 900,

    // ---------------- 插件 ----------------
    /**
     * 已开启的插件 id。
     *
     * 存 id 集合而不是一堆布尔字段：插件会增删，用集合时新增插件不需要动
     * 数据类的结构（老设置里没有它的 id 就是没开）。
     *
     * 默认值**不在这里写死**，而是由 `PluginRegistry.defaultEnabled()` 决定 ——
     * 插件的默认开关是插件自己的属性，写两处必然对不上。
     * 空集合表示"用的是默认值"，见 [pluginsResolved]。
     */
    val enabledPlugins: Set<String> = emptySet(),

    /**
     * 用户装进来的声明式插件清单。
     *
     * 存**解析后的对象**而不是 JSON 字符串：设置本来就是一份 JSON，
     * 再套一层字符串会让「设置备份/迁移」变成两次解析，出错点翻倍。
     * 清单里的字段全部带默认值，老设置缺这整个字段时也能正常读。
     *
     * 上限见 [com.dshwatch.domain.plugin.PluginLoader.MAX_FILES]：
     * 这是「插件」，不是「提示词库」，装十几个已经远超正常使用。
     */
    val pluginManifests: List<com.dshwatch.domain.plugin.PluginManifest> = emptyList(),

    /**
     * 用户**导入**进来的清单（剪贴板粘贴、从链接拉取）。
     *
     * 与 [pluginManifests] 分开存，不是为了区分来源好看，而是因为两者
     * 的生命周期不一样：目录扫描每次都会把 `pluginManifests` 整个替换成
     * 当前目录的实际内容，而导入的插件在文件系统里根本没有对应文件 ——
     * 混在一个列表里，用户点一次「重新扫描」就会把刚导入的全抹掉。
     *
     * 合并逻辑见 `PluginRegistry.allFor`：同 id 时以这里为准。
     */
    val importedPlugins: List<com.dshwatch.domain.plugin.PluginManifest> = emptyList(),

    /** 仅保存用户设置，清单更新不能覆盖用户已关闭的能力。 */
    val pluginOptions: Map<String, com.dshwatch.domain.plugin.PluginOptions> = emptyMap(),

    /**
     * 用户是否动过插件开关。
     *
     * 需要这个标志的原因：`enabledPlugins` 为空既可能是"用户全关了"，
     * 也可能是"从没动过"（老版本升级上来）。两者行为完全不同 ——
     * 前者要尊重用户，后者要套用默认值。用一个显式布尔区分，
     * 比在空集合上猜要可靠得多。
     */
    val pluginsCustomized: Boolean = false,

    // ---------------- B站（刷一刷）----------------
    /**
     * B站工具总开关，默认开启。
     *
     * 这一组工具只读公开接口 + 写本地日报，不碰账号数据；关掉之后
     * 那七个 `bili_*` 的 schema 不再进入每一次请求（见 [AgentTool.enabled]）。
     */
    val biliEnabled: Boolean = true,

    /** 关注关键词，逗号分隔。留空表示由模型按用户当次的要求决定搜什么 */
    val biliKeywords: String = "",

    /** 每天最多往日报里记几条。0 = 不限 */
    val biliDailyQuota: Int = 5,

    /**
     * 旧版「允许发评论」开关。
     *
     * 1.10 起改由 [biliMode] 三选一表达（评论 / 私信 / 只总结），这个字段
     * **只为迁移保留**：老用户的设置里它可能是 true，读出来时据此推断模式，
     * 避免升级后「本来能发，突然变成只总结」。
     */
    val biliCommentEnabled: Boolean = false,

    /**
     * 刷完之后的动作：`comment` 发评论 / `dm` 发私信 / `summary` 只写日报。
     *
     * 空串表示老版本没这个字段，由 [biliCommentEnabled] 推导 ——
     * 用空串而不是直接默认 `summary`，是为了区分「用户主动选了只总结」
     * 和「还没选过」这两种情况。
     */
    val biliMode: String = "",

    /**
     * 评论里要 @ 的 UID（一般是用户自己）。
     *
     * 只填 UID 不够：B站的 at 需要「昵称 → mid」的映射才能真的通知到人，
     * 昵称在发送前用 `x/web-interface/card` 现查。
     */
    val biliAtUid: String = "",

    /**
     * 配图来源：`none` 不带图 / `pack` 内置大肥鱼表情包（随机一张）/
     * `card` 程序生成的摸鱼卡 / `local` 用户从相册选的那张。
     *
     * 默认 `pack` 而不是 `none`：评论带图明显更像真人，而且内置的几张
     * 本来就是用户给的形象，比自己画的卡片更贴合人设。
     */
    val biliImage: String = "pack",

    /** 摸鱼卡上那行字。留空则按日期轮换默认文案 */
    val biliImageText: String = "",

    /**
     * 用户是否主动改过配图来源。
     *
     * 用来区分「主动选了不带图」和「从没动过、只是继承了旧默认值」：
     * 前者要尊重，后者应该在升级时换成新默认（内置表情包）。
     * 没有这个标记就只能靠 `biliImage == "none"` 猜，两种情况下会猜错一种。
     */
    val biliImageTouched: Boolean = false,

    /**
     * 每天最多对外发几条（评论 + 私信合计）。
     *
     * 没有这个上限，「不需要确认」就等于把账号交给模型刷 —— B站 对高频互动
     * 有风控，刷太快是直接封号而不是折叠。0 = 不限（不建议）。
     */
    val biliCommentQuota: Int = 3,

    /**
     * 允许自己发动态。
     *
     * 和「刷完做什么」的三选一是正交的：评论 / 私信都是对某条视频的反应，
     * 动态是独立广播，不依附任何视频。所以做成单独开关，而不是塞进模式枚举 ——
     * 塞进去就变成四选一，用户没法表达「刷的同时偶尔发一条」。
     */
    val biliDynEnabled: Boolean = false,

    /**
     * 每天最多发几条动态。
     *
     * 单独设上限且默认只有 1：动态会推到粉丝时间线，可见度比评论高一个量级，
     * 一天三条以上就已经很像营销号了。它同时计入 [biliCommentQuota] 的总发言数，
     * 避免「3 条评论 + 1 条动态」变成四次对外发言。0 = 不限。
     */
    val biliDynQuota: Int = 1,

    /**
     * 动态写什么，逗号分隔的多选：`life` 生活日常 / `roast` 刷到的视频吐槽 /
     * `master` 对主人（用户）的感受。
     *
     * 做成多选而不是单选：这三种本来就不互斥，一次真实的朋友圈式动态
     * 往往是「今天干了啥 + 顺便吐槽一句 + 想主人了」揉在一起。
     */
    val biliDynTopics: String = "life,roast,master",

    /**
     * 允许它自己点赞。
     *
     * 点赞重复点也不消耗任何东西，所以默认开。
     */
    val biliLikeEnabled: Boolean = true,

    /**
     * 允许它投币。
     *
     * **默认关**，而且和点赞分开一个开关。硬币是账号里不可逆的存量资源：
     * 点错了没有撤销入口，一天最多也就拿回几个。让模型替用户花这个成本不对等，
     * 所以能力给到（用户明确要求），但必须用户自己打开，且单条上限 1 枚。
     */
    val biliCoinEnabled: Boolean = false,

    /**
     * 允许它收藏视频。
     *
     * 收藏不消耗资源，但会污染用户的收藏夹 —— 那是用户自己整理过的空间，
     * 所以同样默认关。打开后只会往「默认收藏夹」或用户指定的收藏夹里放。
     */
    val biliFavEnabled: Boolean = false,

    /** 收藏到哪个收藏夹 id；空串表示默认收藏夹（attr=0 的那个） */
    val biliFavFolderId: String = "",

    /** 每天定时自动刷一轮 */
    val biliAutoRun: Boolean = false,

    /** 定时时间（本地时区，24 小时制）。默认 03:30 —— 谷时，几乎不影响任何人 */
    val biliAutoHour: Int = 3,
    val biliAutoMinute: Int = 30,

    /**
     * 评论风格预设 id：`fish`（默认，吃白饭的摸鱼大肥鱼）/ `serious` / `deadpan` / `custom`。
     *
     * 存字符串而不是枚举：设置是整包 JSON 落盘的，枚举改名会让老用户读不回来。
     */
    val biliTone: String = "fish",

    /** `custom` 风格的实际描述。其它预设下忽略 */
    val biliToneCustom: String = "",

    /** 扫码登录成功后的昵称，只用于在设置页显示「已登录：xxx」（凭证本身在加密存储里） */
    val biliUserName: String = "",

    /** 后台跑完是否发一条通知。手表上最怕「跑完了但没人知道」 */
    val biliNotifyDone: Boolean = true,

    // ---------------- MCP ----------------
    /**
     * 远程 MCP server 列表。
     *
     * 每个 server 默认 `enabled = false` —— 与 `cloud_build` 同档：
     * 它会把工具调用的参数发到第三方，属于"数据离开设备"的操作，
     * 必须由用户显式开启并确认工具清单。
     */
    val mcpServers: List<McpServerConfig> = emptyList(),

    // ---------------- QQ ----------------
    /**
     * QQ 桥接。
     *
     * 独立成一个嵌套对象而不是往这里再铺十几个字段：这一整块是**可选功能**，
     * 绝大多数用户永远不开；摊平之后每次读设置都要在一堆 qqXxx 里找东西，
     * 序列化出来的老存档也会多出一大截无关的键。
     */
    val qq: QqSettings = QqSettings(),
) {
    val activeProvider: Provider? get() = providers.firstOrNull { it.id == activeProviderId }
        ?: providers.firstOrNull()

    val isConfigured: Boolean get() = activeProvider != null

    /** 实际生效的插件集合（区分"用户全关"与"从没设置过"） */
    fun pluginsResolved(defaults: Set<String>): Set<String> =
        if (pluginsCustomized) enabledPlugins else defaults
}
