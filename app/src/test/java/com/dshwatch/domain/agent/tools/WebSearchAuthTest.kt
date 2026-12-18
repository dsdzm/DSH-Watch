package com.dshwatch.domain.agent.tools

import com.dshwatch.data.usage.UsageRepository
import com.dshwatch.data.workspace.WorkspaceStore
import com.dshwatch.domain.DeviceProfile
import com.dshwatch.domain.DeviceTier
import com.dshwatch.domain.agent.ToolContext
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.Provider
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import okhttp3.Request
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 官方搜索会用哪套凭据、发到哪个地址。
 *
 * 背景：DeepSeek 账号登录渠道没有 API Key，旧实现只读 `apiKeyOf(provider.id)`，
 * 账号用户点开搜索永远只拿到 HTML 源。现在三条优先级：
 *
 *  1. 设置里单独填的「DeepSeek 搜索 API Key」—— 所有模型共用，固定发官方；
 *  2. 当前是账号渠道 → 账号令牌走 `x-dsh-auth-token`，发官方；
 *  3. 当前是 DeepSeek API Key 渠道 → 原有 Key + 渠道地址。
 *
 * 独立 Key 与账号令牌**不能**泄漏到第三方中转站，所以后两条必须分清楚。
 */
class WebSearchAuthTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun ctx(
        provider: Provider?,
        sharedKey: String = "",
        providerKey: String = "",
        token: String = "",
    ): ToolContext {
        val settings = AppSettings(
            providers = listOfNotNull(provider),
            activeProviderId = provider?.id.orEmpty(),
        )
        return ToolContext(
            appContext = null,
            workspace = WorkspaceStore(tmp.newFolder()),
            usage = UsageRepository(tmp.newFolder(), Json),
            profile = { profile() },
            settings = { settings },
            apiKeyOf = { id ->
                if (id == WebSearchTool.SEARCH_KEY_ID) sharedKey else providerKey
            },
            deepSeekToken = { token },
        )
    }

    private fun profile() = DeviceProfile(
        tier = DeviceTier.MID,
        screenWidthPx = 410,
        screenHeightPx = 502,
        screenWidthDp = 205,
        screenHeightDp = 251,
        densityDpi = 320,
        cornerInsetDp = 14,
        autoCornerInsetDp = 14,
        totalMemMb = 4096,
        cores = 4,
        isWatch = true,
        sdkInt = 28,
        compact = true,
        squarish = false,
        isRound = false,
    )

    private fun request(ctx: ToolContext): Request? = WebSearchTool.searchBuilder(ctx)?.build()

    @Test
    fun `shared search key hits official with bearer auth`() {
        val provider = Provider(
            id = "k",
            name = "k站",
            baseUrl = "https://k.example/v1",
            defaultModel = "gpt-6.2-sol",
        )
        val req = request(ctx(provider, sharedKey = "sk-shared", providerKey = "sk-provider"))!!
        assertThat(req.url.toString()).isEqualTo("https://api.deepseek.com/v1/tools/search")
        assertThat(req.header("Authorization")).isEqualTo("Bearer sk-shared")
        assertThat(req.header("x-dsh-auth-token")).isNull()
    }

    @Test
    fun `shared key works even when the active provider is not deepseek`() {
        val provider = Provider(
            id = "other",
            name = "别的中转",
            baseUrl = "https://other.example/v1",
            defaultModel = "claude",
        )
        val req = request(ctx(provider, sharedKey = "sk-shared"))!!
        assertThat(req.url.toString()).isEqualTo("https://api.deepseek.com/v1/tools/search")
        assertThat(req.header("Authorization")).isEqualTo("Bearer sk-shared")
    }

    @Test
    fun `account channel uses x-dsh-auth-token against official endpoint`() {
        val provider = Provider(
            id = "deepseek-account",
            name = "DeepSeek（账号）",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-flash",
            accountAuth = true,
        )
        val req = request(ctx(provider, token = "acc-token-123"))!!
        assertThat(req.url.toString()).isEqualTo("https://api.deepseek.com/v1/tools/search")
        assertThat(req.header("x-dsh-auth-token")).isEqualTo("acc-token-123")
        assertThat(req.header("Authorization")).isNull()
    }

    @Test
    fun `account channel without token falls back to nothing`() {
        val provider = Provider(
            id = "deepseek-account",
            name = "DeepSeek（账号）",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-flash",
            accountAuth = true,
        )
        assertThat(request(ctx(provider, sharedKey = "", token = ""))).isNull()
    }

    @Test
    fun `deepseek api key channel keeps using its own base url`() {
        val provider = Provider(
            id = "deepseek-key",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com",
            defaultModel = "deepseek-chat",
        )
        val req = request(ctx(provider, providerKey = "sk-provider"))!!
        assertThat(req.url.toString()).isEqualTo("https://api.deepseek.com/v1/tools/search")
        assertThat(req.header("Authorization")).isEqualTo("Bearer sk-provider")
    }

    @Test
    fun `base url ending with v1 is not doubled`() {
        val provider = Provider(
            id = "deepseek-key",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1/",
            defaultModel = "deepseek-chat",
        )
        val req = request(ctx(provider, providerKey = "sk-provider"))!!
        assertThat(req.url.toString()).isEqualTo("https://api.deepseek.com/v1/tools/search")
    }

    @Test
    fun `non deepseek channel without shared key does not call official search`() {
        val provider = Provider(
            id = "other",
            name = "别的中转",
            baseUrl = "https://other.example/v1",
            defaultModel = "claude",
        )
        assertThat(request(ctx(provider, providerKey = "sk-other"))).isNull()
    }

    @Test
    fun `shared key takes priority over the deepseek channel key`() {
        val provider = Provider(
            id = "deepseek-key",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat",
        )
        val req = request(ctx(provider, sharedKey = "sk-shared", providerKey = "sk-provider"))!!
        assertThat(req.header("Authorization")).isEqualTo("Bearer sk-shared")
        assertThat(req.url.toString()).isEqualTo("https://api.deepseek.com/v1/tools/search")
    }
}
