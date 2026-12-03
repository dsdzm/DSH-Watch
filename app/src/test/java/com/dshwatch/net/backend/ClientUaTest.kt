package com.dshwatch.net.backend

import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.UserAgentMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 客户端标识的取值与清洗。
 *
 * 这里最容易出事的是 CUSTOM：OkHttp 对 header 值是强校验，混进一个中文
 * 或换行就会抛 `IllegalArgumentException`，而调用点在请求构造里 ——
 * 一次失败就是整条消息发不出去。宁可静默清洗，也不要让用户对着
 * 「参数不合法」猜自己哪里填错了。
 */
class ClientUaTest {

    private fun provider(mode: UserAgentMode, ua: String = "") =
        Provider(id = "p", name = "p", uaMode = mode, userAgent = ua)

    @Test
    fun `default sends no custom user agent`() {
        assertThat(ClientUa.of(provider(UserAgentMode.DEFAULT))).isNull()
    }

    @Test
    fun `dsh mode uses the harness identity`() {
        assertThat(ClientUa.of(provider(UserAgentMode.DSH))).isEqualTo(ClientUa.DSH)
        assertThat(ClientUa.DSH).startsWith("dsh/")
    }

    @Test
    fun `custom value is trimmed and kept`() {
        assertThat(ClientUa.of(provider(UserAgentMode.CUSTOM, "  claude-cli/1.0.0 (external, cli)  ")))
            .isEqualTo("claude-cli/1.0.0 (external, cli)")
    }

    @Test
    fun `non ascii and control characters are dropped`() {
        val cleaned = ClientUa.sanitize("编程客户端/1.0\n\rcli")
        assertThat(cleaned).isEqualTo("/1.0cli")
    }

    @Test
    fun `blank custom value falls back to default`() {
        assertThat(ClientUa.of(provider(UserAgentMode.CUSTOM, "   "))).isNull()
    }

    @Test
    fun `overlong value is truncated instead of rejected`() {
        val long = "a".repeat(400)
        assertThat(ClientUa.sanitize(long)?.length).isEqualTo(256)
    }
}
