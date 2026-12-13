package com.dshwatch.net.backend

import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.UserAgentMode
import okhttp3.Request

/**
 * 供应商级的**客户端标识**。
 *
 * 为什么需要它：相当一部分中转站按「你是什么客户端」做准入判断。
 * `okhttp/4.x` 会被当成脚本客户端直接 429 / 403 —— 而这类拒绝往往只回一句
 * 「拒绝访问」，或者干脆把站点首页丢回来，从聊天界面根本看不出是标识的问题。
 *
 * ## 只有 `User-Agent` 是不够的（1.24.2-beta.37 修正）
 *
 * 这一版之前只发一个 UA 字符串，用户那边「选了 DSH 照样被拦」。
 * 问题不在发送环节（UA 确实上路了，`OpenAiCompatBackendUaTest` 一直守着），
 * 而在于**真实的编程客户端从来不是只靠 UA 表明身份**：
 *
 *  - Codex CLI 除 UA `codex_cli_rs/<版本> (系统 版本; 架构) <终端>` 之外，
 *    还带 `originator: codex_cli_rs`（`codex-rs/login/src/auth/default_client.rs`
 *    的 `DEFAULT_ORIGINATOR`）；网关正是按这个头判断「是不是 Codex」。
 *  - DeepSeek Harness 的 UA 是 `产品/版本 (+地址) dsh-profile/<profile>`，
 *    带会话时再加 `x-deepseek-harness-session-id`（见其
 *    `deepseek-llm-api-wire-extensions` 文档）。只抄半截 `dsh/…` 反而不像真客户端。
 *
 * 所以这里返回的是**一整套标识**（UA + 配套头），而不是一个字符串。
 * 三档的取值都对着源码/协议文档抄，不是猜的。
 */
internal object ClientUa {

    /**
     * DeepSeek Harness（`deepseek-ai/deepseek-harness`）。
     *
     * 格式来自官方 wire extensions 文档：`product/version (+url) dsh-profile/<profile>`。
     * 版本写 0.2.x 这一代，profile 用 `web` —— 我们走的是 HTTP 接口，不是桌面端。
     */
    const val DSH =
        "deepseek-harness/0.2.1 (+https://github.com/deepseek-ai/deepseek-harness) dsh-profile/web"

    /** UA 形状同 `get_codex_user_agent()`；系统信息那一段没有等价物，省略不影响前缀匹配 */
    const val CODEX = "codex_cli_rs/0.147.0"

    /** `codex-rs/login/src/auth/default_client.rs`：`DEFAULT_ORIGINATOR` */
    const val CODEX_ORIGINATOR = "codex_cli_rs"

    /** 头长度上限。超长的 UA 会被网关直接断开，截断比让请求失败好 */
    private const val MAX_LENGTH = 256

    /**
     * 一套客户端标识。
     *
     * [userAgent] 为 null 表示「不表态」，交给 OkHttp 默认值
     * （唯一例外是 OpenCode，见 [OpencodeSession.userAgent]）。
     */
    data class Identity(
        val userAgent: String?,
        val headers: Map<String, String> = emptyMap(),
    )

    /**
     * @param sessionKey 本地会话 id；只有 DSH 这一档用得上（会话标识头）。
     *   摘要、标题这类后台请求没有会话，留空即可 —— 真 harness 在没有会话时
     *   也是省略这个头，而不是发个空串。
     */
    fun of(provider: Provider, sessionKey: String = ""): Identity = when (provider.uaMode) {
        UserAgentMode.DEFAULT -> Identity(null)

        UserAgentMode.DSH -> Identity(
            DSH,
            if (sessionKey.isBlank()) {
                emptyMap()
            } else {
                mapOf("x-deepseek-harness-session-id" to sessionKey)
            },
        )

        UserAgentMode.CODEX -> Identity(CODEX, mapOf("originator" to CODEX_ORIGINATOR))

        UserAgentMode.CUSTOM -> Identity(sanitize(provider.userAgent))
    }

    /**
     * 落到请求上。
     *
     * 先写配套头再写 UA：UA 可能被 [OpencodeSession] 换成它自己的值，
     * 换的时候只该动 UA 这一个头，不能把 `originator` 一起卷进来。
     */
    fun applyTo(
        builder: Request.Builder,
        provider: Provider,
        url: String,
        sessionKey: String = "",
    ) {
        val id = of(provider, sessionKey)
        id.headers.forEach { (name, value) -> builder.header(name, value) }
        OpencodeSession.userAgent(id.userAgent, url)?.let { builder.header("User-Agent", it) }
    }

    /**
     * OkHttp 对 header 值是强校验：出现非 ASCII 或控制字符会直接抛
     * `IllegalArgumentException`，整个请求发不出去。用户从别处复制 UA 时
     * 很容易带上全角字符或换行，这里静默清掉而不是让聊天崩掉。
     */
    fun sanitize(raw: String): String? {
        val cleaned = raw.filter { it.code in 0x20..0x7E }.trim()
        return cleaned.take(MAX_LENGTH).takeIf { it.isNotEmpty() }
    }
}
