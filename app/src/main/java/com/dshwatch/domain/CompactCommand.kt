package com.dshwatch.domain

/**
 * `/compact` 手动压缩命令。
 *
 * ## 为什么做成输入框命令而不是按钮
 *
 * 它是个**临时决定**：用户看到上下文计量条涨到 80%，想立刻收回一点，
 * 而不是去设置页里改一个全局阈值、用完再改回来。命令只影响当前这一轮会话，
 * 换会话就回到设置里的默认值。
 *
 * ## 为什么比例是「占窗口的多少」，不是「压缩到多少 token」
 *
 * 用户对 token 数量没有直觉，对「占窗口一半」有。而且窗口是随模型变的，
 * 写死 token 数换个模型就失效了。
 */
object CompactCommand {

    const val NAME = "/compact"

    /** 不带参数时的压缩目标：占到窗口的三分之一就开始折，比默认值激进 */
    const val DEFAULT_RATIO = 0.35f

    /** 允许的下限与上限。低于 0.1 会把最近的对话也折掉，高于 0.9 等于没压 */
    const val MIN_RATIO = 0.1f
    const val MAX_RATIO = 0.9f

    sealed interface Parsed {
        /** 压到「窗口 × ratio」 */
        data class Set(val ratio: Float) : Parsed

        /** 取消手动压缩，回到设置里的阈值 */
        data object Reset : Parsed

        /** 参数看不懂，把用法回给用户 */
        data class Invalid(val message: String) : Parsed

        /** `/compact help` 或 `/compact ?` */
        data object Help : Parsed
    }

    /**
     * 解析一条输入。
     *
     * @return null 表示「不是 /compact 命令」，调用方按普通消息处理。
     */
    fun parse(text: String): Parsed? {
        val raw = text.trim()
        if (!raw.startsWith(NAME, ignoreCase = true)) return null
        // `/compactxxx` 不是命令，别把用户想说的话截走
        val rest = raw.substring(NAME.length)
        if (rest.isNotEmpty() && !rest.first().isWhitespace()) return null

        val arg = rest.trim().lowercase()
        return when {
            arg.isEmpty() -> Parsed.Set(DEFAULT_RATIO)
            arg == "off" || arg == "reset" || arg == "取消" -> Parsed.Reset
            arg == "help" || arg == "?" || arg == "帮助" -> Parsed.Help
            else -> parseRatio(arg)?.let { Parsed.Set(it) } ?: Parsed.Invalid(
                "用法：/compact [10~90 的百分比]，或 /compact off 取消",
            )
        }
    }

    /**
     * 接受 `40`、`40%`、`0.4` 三种写法。
     *
     * 之所以都认：用户按百分比思考（40%），但写代码时习惯 0.4；
     * 只支持一种，另一种就会被当成非法输入挡回去，白费一次输入。
     */
    private fun parseRatio(arg: String): Float? {
        val cleaned = arg.removeSuffix("%").trim()
        val value = cleaned.toFloatOrNull() ?: return null
        val ratio = when {
            cleaned.contains('.') && value <= 1f -> value      // 0.4
            value in 1f..100f -> value / 100f                   // 40 或 40%
            else -> return null
        }
        return ratio.takeIf { it in MIN_RATIO..MAX_RATIO }
    }

    /** 回给用户的确认文案 */
    fun describe(ratio: Float): String =
        "已压缩：接下来按窗口的 ${(ratio * 100).toInt()}% 折叠早期工具输出（原文仍保留在会话里）"

    val help: String
        get() = "上下文压缩：/compact 立刻压到 35%；/compact 20 按 20% 压；" +
            "/compact off 恢复设置里的阈值"
}
