package com.dshwatch.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * `/compact` 的解析约定。
 *
 * 这几条错了，用户打的字会被当成普通消息发给模型 —— 模型看到一句
 * 「/compact」不知道要干什么，回一句「你想压缩什么？」，而用户以为已经压了。
 */
class CompactCommandTest {

    @Test
    fun `不带参数时压到默认比例`() {
        val parsed = CompactCommand.parse("/compact")
        assertThat(parsed).isInstanceOf(CompactCommand.Parsed.Set::class.java)
        assertThat((parsed as CompactCommand.Parsed.Set).ratio)
            .isWithin(0.001f).of(CompactCommand.DEFAULT_RATIO)
    }

    @Test
    fun `百分比与小数两种写法都认`() {
        // 用户按百分比思考，写代码时习惯小数 —— 只认一种，另一种会被当错误挡回去
        assertThat(ratioOf("/compact 40")).isWithin(0.001f).of(0.4f)
        assertThat(ratioOf("/compact 40%")).isWithin(0.001f).of(0.4f)
        assertThat(ratioOf("/compact 0.4")).isWithin(0.001f).of(0.4f)
        assertThat(ratioOf("/compact 20")).isWithin(0.001f).of(0.2f)
    }

    @Test
    fun `off 与 reset 都恢复默认`() {
        assertThat(CompactCommand.parse("/compact off")).isEqualTo(CompactCommand.Parsed.Reset)
        assertThat(CompactCommand.parse("/compact reset")).isEqualTo(CompactCommand.Parsed.Reset)
        assertThat(CompactCommand.parse("/compact OFF")).isEqualTo(CompactCommand.Parsed.Reset)
    }

    @Test
    fun `超出范围的值被拒绝而不是悄悄夹紧`() {
        // 夹紧会让用户以为"20% 生效了"，实际按 10% 折 —— 数字对不上就没法解释
        assertThat(CompactCommand.parse("/compact 5")).isInstanceOf(CompactCommand.Parsed.Invalid::class.java)
        assertThat(CompactCommand.parse("/compact 95")).isInstanceOf(CompactCommand.Parsed.Invalid::class.java)
        assertThat(CompactCommand.parse("/compact abc")).isInstanceOf(CompactCommand.Parsed.Invalid::class.java)
    }

    @Test
    fun `长得像但不是一个命令时交还给普通消息`() {
        // `/compactxxx` 是把命令当单词用，不能截走
        assertThat(CompactCommand.parse("/compactxxx")).isNull()
        assertThat(CompactCommand.parse("/compac")).isNull()
        assertThat(CompactCommand.parse("请帮我 /compact 一下")).isNull()
        assertThat(CompactCommand.parse("")).isNull()
    }

    @Test
    fun `大小写不敏感`() {
        assertThat(ratioOf("/COMPACT 30")).isWithin(0.001f).of(0.3f)
    }

    private fun ratioOf(text: String): Float {
        val parsed = CompactCommand.parse(text)
        assertThat(parsed).isInstanceOf(CompactCommand.Parsed.Set::class.java)
        return (parsed as CompactCommand.Parsed.Set).ratio
    }
}
