package com.dshwatch.net.backend

import com.google.common.truth.Truth.assertThat
import okhttp3.Request
import org.junit.Test

/**
 * OpenCode Go 的会话头。
 *
 * 2026-09 起缺 `x-opencode-session` 会直接 400 MissingSessionID，
 * 而它的值只要求「非空、同会话稳定」。这两点都不该让用户去手填请求头。
 */
class OpencodeSessionTest {

    @Test
    fun `only opencode hosts get the header`() {
        assertThat(OpencodeSession.isOpencode("https://opencode.ai/zen/go/v1/chat/completions")).isTrue()
        assertThat(OpencodeSession.isOpencode("https://opencode.ai/inference/go")).isTrue()
        assertThat(OpencodeSession.isOpencode("https://api.deepseek.com/v1")).isFalse()
        assertThat(OpencodeSession.isOpencode("https://notopencode.ai/v1")).isFalse()
    }

    @Test
    fun `session key is sent for opencode and omitted elsewhere`() {
        val opencode = Request.Builder().url("https://opencode.ai/zen/go/v1/chat/completions").build()
        val other = Request.Builder().url("https://api.deepseek.com/v1/chat/completions").build()

        val withKey = OpencodeSession.apply(
            opencode.newBuilder(),
            "https://opencode.ai/zen/go/v1/chat/completions",
            "conv-123",
        ).build()
        assertThat(withKey.header("x-opencode-session")).isEqualTo("conv-123")

        val withoutKey = OpencodeSession.apply(
            other.newBuilder(),
            "https://api.deepseek.com/v1/chat/completions",
            "conv-123",
        ).build()
        assertThat(withoutKey.header("x-opencode-session")).isNull()
    }

    @Test
    fun `blank session falls back to a stable value`() {
        val req = OpencodeSession.apply(
            Request.Builder().url("https://opencode.ai/zen/go/v1/chat/completions"),
            "https://opencode.ai/zen/go/v1/chat/completions",
            "",
        ).build()
        assertThat(req.header("x-opencode-session")).isEqualTo(OpencodeSession.FALLBACK)
    }

    @Test
    fun `default user agent is not okhttp`() {
        val ua = OpencodeSession.userAgent(null, "https://opencode.ai/zen/go/v1")
        assertThat(ua).startsWith("dsh-watch/")
        // 用户自己配过 UA 就尊重用户的选择
        assertThat(OpencodeSession.userAgent("my-agent/2.0", "https://opencode.ai/zen/go/v1"))
            .isEqualTo("my-agent/2.0")
        assertThat(OpencodeSession.userAgent(null, "https://api.deepseek.com/v1")).isNull()
    }
}
