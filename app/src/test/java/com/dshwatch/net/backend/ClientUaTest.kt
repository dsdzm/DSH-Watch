package com.dshwatch.net.backend

import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.UserAgentMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 客户端标识的取值与清洗。
 *
 * 这里守的不只是「UA 字符串对不对」，还有**配套头**：
 * 1.24.2-beta.36 之前的实现只发 UA，于是「选了 DSH 照样被拦」——
 * 网关认的是 `originator` / `x-deepseek-harness-session-id` 这类头，
 * 光有 UA 等于只报了名没出示证件。
 *
 * 容易被写错的另一处是 CUSTOM：OkHttp 对 header 值是强校验，混进一个中文
 * 或换行就会抛 `IllegalArgumentException`，而调用点在请求构造里 ——
 * 一次失败就是整条消息发不出去。宁可静默清洗。
 */
class ClientUaTest {

    private fun provider(mode: UserAgentMode, ua: String = "") =
        Provider(id = "p", name = "p", uaMode = mode, userAgent = ua)

    @Test
    fun `default sends no custom user agent`() {
        val id = ClientUa.of(provider(UserAgentMode.DEFAULT))
        assertThat(id.userAgent).isNull()
        assertThat(id.headers).isEmpty()
    }

    @Test
    fun `dsh mode uses the harness identity`() {
        val id = ClientUa.of(provider(UserAgentMode.DSH))
        assertThat(id.userAgent).isEqualTo(ClientUa.DSH)
        // 真 harness 的 UA 是 product/version (+url) dsh-profile/<profile>
        assertThat(ClientUa.DSH).startsWith("deepseek-harness/")
        assertThat(ClientUa.DSH).contains("dsh-profile/")
    }

    @Test
    fun `dsh mode carries the session header only when there is a session`() {
        assertThat(ClientUa.of(provider(UserAgentMode.DSH), "conv-1").headers)
            .containsExactly("x-deepseek-harness-session-id", "conv-1")
        // 摘要、标题这类后台请求没有会话，真 harness 也是省略而不是发空串
        assertThat(ClientUa.of(provider(UserAgentMode.DSH)).headers).isEmpty()
    }

    @Test
    fun `codex mode sends originator alongside the user agent`() {
        val id = ClientUa.of(provider(UserAgentMode.CODEX))
        assertThat(id.userAgent).isEqualTo("codex_cli_rs/0.147.0")
        // openai/codex 的 DEFAULT_ORIGINATOR，网关按它判断「是不是 Codex」
        assertThat(id.headers).containsExactly("originator", "codex_cli_rs")
    }

    @Test
    fun `custom value is trimmed and kept`() {
        assertThat(ClientUa.of(provider(UserAgentMode.CUSTOM, "  claude-cli/1.0.0 (external, cli)  ")).userAgent)
            .isEqualTo("claude-cli/1.0.0 (external, cli)")
    }

    @Test
    fun `custom mode adds no companion headers`() {
        // 自定义只改 UA：用户可能填的是任何站点认的字符串，附带别人的头反而会 400
        assertThat(ClientUa.of(provider(UserAgentMode.CUSTOM, "x/1.0")).headers).isEmpty()
    }

    @Test
    fun `non ascii and control characters are dropped`() {
        val cleaned = ClientUa.sanitize("编程客户端/1.0\n\rcli")
        assertThat(cleaned).isEqualTo("/1.0cli")
    }

    @Test
    fun `blank custom value falls back to default`() {
        assertThat(ClientUa.of(provider(UserAgentMode.CUSTOM, "   ")).userAgent).isNull()
    }

    @Test
    fun `overlong value is truncated instead of rejected`() {
        val long = "a".repeat(400)
        assertThat(ClientUa.sanitize(long)?.length).isEqualTo(256)
    }
}
