package com.dshwatch.domain.plugin

import com.dshwatch.data.workspace.WorkspaceStore
import com.dshwatch.domain.model.AppSettings

/**
 * 插件 = 编译进 App 的一段可选行为，用户在设置里逐个开关。
 *
 * 刻意**不做**动态加载（DexClassLoader 那种）：
 * 手表上既没有插件市场，也没有签名校验链，动态加载只会多一个"能执行任意代码"
 * 的入口 —— 而本项目已经有一个需要每次确认的 `run_script` 了，不需要第二个。
 * 这里的"插件"是**开关**，不是安装包。
 *
 * 三个 hook 对应三类干预点，互不重叠：
 *
 * | 接口 | 干预什么 | 谁在用 |
 * | --- | --- | --- |
 * | [ToolResultPlugin] | 工具结果进模型上下文之前的文本 | 省 token 类 |
 * | [PromptPlugin] | 系统提示的追加段 | 风格/人格类 |
 * | [RoutingPlugin] | 某一轮的提示追加 + 工具面 | 首轮路由（风神） |
 *
 * 标题与说明不放在接口里，而是走 `AppStrings.pluginTitle/pluginDesc` ——
 * 项目里所有面向用户的文案只有一个真源，双语不会漏。
 */
interface Plugin {
    val id: String

    /** 出厂默认是否开启。改写内容类的插件必须默认关 */
    val defaultEnabled: Boolean

    /**
     * 自带展示名。null 表示走 `AppStrings.pluginTitle(id)`。
     *
     * 内置插件的文案必须走 AppStrings（双语不能漏），而声明式插件的名字
     * 就写在清单里 —— 它是用户自己的东西，没有第二个语言版本可翻。
     */
    val displayName: String? get() = null

    /** 自带说明，同上 */
    val displayDesc: String? get() = null

    /** 只派发宿主状态，不向插件暴露用户消息或凭据。 */
    fun onLifecycle(stage: PluginStage) {}
}

enum class PluginStage(val label: String) {
    INSTALL("已加载"), UPDATE("清单已更新"), CONFIG("配置已加载"), ENABLE("已启用"),
    SESSION_START("进入会话"), MESSAGE_COMPLETE("本轮结束"), SESSION_END("离开会话"),
    DISABLE("已停用"), UNINSTALL("已移除"),
}

internal fun Plugin.dispatch(stage: PluginStage) {
    val status = runCatching { onLifecycle(stage) }.fold({ stage.label }, { "${stage.label} · 回调失败" })
    PluginDiagnostics.record(id, status)
}

/** 工具结果变换：拿到的已经是截断后的文本（[ToolResultInput.content]） */
interface ToolResultPlugin : Plugin {
    suspend fun transform(input: ToolResultInput): String
}

/**
 * 系统提示干预。两个位置：
 *
 * · [identity] 在最前面，决定「我是谁」。返回 null 表示不覆盖。
 * · [contribute] 在最后面，做尾部锚点。返回空串表示不插手。
 *
 * 分开是因为它们的强度不一样：身份段先入为主，尾部锚点对近期指令的
 * 服从度更高。dsh-purge 的「破甲」靠的就是这两处，只是它打的是二进制补丁。
 */
interface PromptPlugin : Plugin {
    fun contribute(ctx: PromptContext): String

    fun identity(ctx: PromptContext): String? = null
}

/**
 * 按轮次覆盖。返回 null 表示这一轮不插手。
 *
 * 之所以按轮而不是一次性：风神要在**首轮**收窄工具面，之后就完全放权 ——
 * 一次性注入没法表达"只在首轮生效"。
 */
interface RoutingPlugin : Plugin {
    fun overlay(ctx: TurnContext): TurnOverlay?
}

/**
 * 工具结果的上下文。
 *
 * [content] 是工具执行的完整输出（不再做长度保护后的摘要 —— 见
 * `ChatEngine.MAX_TOOL_RESULT_CHARS` 的停用说明）。手表上不可能把几十 MB
 * 的输出留在内存里等插件处理，插件要自己注意 [content] 可能很大。
 */
data class ToolResultInput(
    val toolName: String,
    val content: String,
    /** 工具声明的产物路径（相对会话目录），可能为空 */
    val artifact: String?,
    /** 本会话目录（相对工作空间根），例如 `progress/a1b2c3` */
    val sessionDir: String,
    val workspace: WorkspaceStore,
    val settings: AppSettings,
)

data class PromptContext(
    val settings: AppSettings,
    /** 本会话工作目录（相对工作空间根） */
    val workDir: String,
    /**
     * 用户自己放的注入正文（工作空间 `plugins/inject.md`），没有就是空串。
     *
     * 这一条通道是给「整份注入文件」用的：桌面端 DSH 把 prompt-inject.md
     * 当系统提示的一段每步重贴，而声明式插件的 `prompt.append` 只有 4000 字，
     * 装不下那种二十几 KB 的正文。文件在用户自己的空间里，可见、可改、可删。
     *
     * 由引擎读好传进来（插件层不碰文件系统），所以这里的类型是 String 而不是路径。
     */
    val inject: String = "",
)

data class TurnContext(
    /** 从 1 开始 */
    val step: Int,
    /** 会话里第一条用户消息 —— 首轮路由靠它判任务类型 */
    val firstUserMessage: String,
    val settings: AppSettings,
)

/**
 * 某一轮的覆盖项。
 *
 * [allowedTools] 为 null = 不限制；非 null 时只把名单里的工具发给模型。
 * 注意这**只是"少给模型看"**，不是安全边界 —— `ToolRegistry` 仍然认全部工具，
 * 模型若幻觉出一个没在名单里的工具名，照常会被执行。收窄的用途是引导注意力，
 * 真正的权限控制走审批流程。
 */
data class TurnOverlay(
    val promptSuffix: String = "",
    val allowedTools: Set<String>? = null,
)

/**
 * 工具面约束。这是**真的权限边界**，不是 [TurnOverlay.allowedTools] 那种「少给模型看」。
 *
 * 两者的区别必须说清，因为它们看起来很像：
 *
 * | | 生效位置 | 模型看不到 | 幻觉调用了会被执行吗 |
 * | --- | --- | --- | --- |
 * | [TurnOverlay.allowedTools] | 构造请求的 tools 数组 | 是 | **会** |
 * | [GuardPlugin.denyTools] | 构造请求 + 执行前拦截 | 是 | **不会**，直接拒绝 |
 *
 * 风神那种首轮路由用前者就够：它只是把注意力收窄，下一轮就放开。
 * 而声明式插件的 `tools.hide` 是用户「我不要这个能力」的明确表达，
 * 模型猜出工具名也不能绕过 —— 否则关掉 `run_script` 只是让它看不见，
 * 一次幻觉就能把闸门撞开。
 *
 * ## 方向只有一个
 *
 * [confirmTools] **只加严**：把工具推进「每次都要确认」的集合，
 * 永远不会把 `ALWAYS_CONFIRM` 里的工具拉出来。没有对应的「放宽」方法，
 * 也不该有 —— 见 [PluginManifest] 里「只能收紧」那段。
 */
interface GuardPlugin : Plugin {

    /** 这些工具本会话禁用。空集 = 不管 */
    fun denyTools(settings: AppSettings): Set<String> = emptySet()

    /**
     * 白名单。非 null 时**只**允许这些工具，其余全关。
     *
     * 与 [denyTools] 是两种写法，同时返回时取交集（更严的那个赢）——
     * 但清单校验阶段会禁止一份清单同时写 `hide` 和 `only`，
     * 所以这里只可能来自两个不同插件。
     */
    fun allowOnly(settings: AppSettings): Set<String>? = null

    /** 这些工具本会话必须逐次确认。空集 = 不管 */
    fun confirmTools(settings: AppSettings): Set<String> = emptySet()
}
