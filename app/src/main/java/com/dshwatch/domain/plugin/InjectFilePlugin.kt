package com.dshwatch.domain.plugin

/**
 * 自定义系统提示片段：把工作空间 `plugins/inject.md` 追加到系统提示末尾。
 *
 * ## 它不做别的事
 *
 * 不内置任何文案。文件在用户自己的工作空间里，写什么、写多长、要不要留，
 * 都由用户决定；插件只负责「有就追加，没有就当没有」。
 *
 * 这与项目里「AGENTS.md / CLAUDE.md 写进工作空间、用 read_file 读」是同一种做法：
 * App 提供通道，内容归用户。区别只在位置 —— 这段跟着每条请求发出去，
 * 而不是等模型自己去读。
 *
 * ## 为什么放尾部
 *
 * [PromptPlugin] 有两个位置：`identity` 在最前面决定「我是谁」，`contribute`
 * 在最后面。身份位是**单选题**（[PluginRegistry.identityOverride] 取第一个非空），
 * 而用户往往还有一份导入的插件预设占着那个人格 —— 两段身份拼起来只会得到
 * 一个人格分裂的模型。尾部是加法，可以安全叠加。
 *
 * ## 默认关
 *
 * 它改的是模型看到的话，属于内容类插件。按本项目的约定这类一律默认关：
 * 开了之后模型的话风会变，用户得能把这句变化和这个开关对上号。
 */
object InjectFilePlugin : PromptPlugin {

    override val id: String = "dsh-inject"

    override val defaultEnabled: Boolean = false

    /**
     * 文件全文；超长时截断。
     *
     * 这段每轮都要发一次，长度直接换算成延迟和费用 —— 所以有上限，
     * 并且截断保留开头（重点几乎总在前面）。
     */
    override fun contribute(ctx: PromptContext): String {
        val text = ctx.inject.trim()
        if (text.isEmpty()) return ""
        return if (text.length <= MAX_INJECT) text else text.take(MAX_INJECT).trimEnd()
    }

    /** 上限。桌面端同类文件实测 25 KB，32000 留三成余量 */
    const val MAX_INJECT = 32_000
}
