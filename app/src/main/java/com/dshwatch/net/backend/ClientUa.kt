package com.dshwatch.net.backend

import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.UserAgentMode

/**
 * 供应商级的 `User-Agent`。
 *
 * 为什么需要它：相当一部分中转站按 UA 做准入判断，`okhttp/4.x` 会被当成
 * 脚本客户端直接 429 / 403 —— 而这类拒绝通常只回一句「拒绝访问」，
 * 看不出是 UA 的问题。代码里的 DeepSeek 账号登录也踩过同一个坑
 * （见 `DeepSeekLoginScreen` 里 WebView 设置 UA 的那段注释）。
 *
 * 三种取值：
 *  - [UserAgentMode.DEFAULT]：不设置，沿用 OkHttp 自带值；
 *  - [UserAgentMode.DSH]：声明成 DSH（DeepSeek Harness）客户端；
 *  - [UserAgentMode.CUSTOM]：用户自己填，按可见 ASCII 清洗后原样发送。
 *
 * 放在供应商而不是全局：同一个 App 常常一边连官方、一边连挑 UA 的中转站，
 * 全局开关会把官方的 UA 一起改掉。
 */
internal object ClientUa {

    /**
     * DSH CLI 的标识。
     *
     * 不带版本号以外的内容：服务端只按前缀认客户端，多写信息没有收益，
     * 反而容易和真实 DSH 的格式冲突。
     */
    const val DSH = "dsh/1.0.0 (deepseek-harness)"

    /** 头长度上限。超长的 UA 会被网关直接断开，截断比让请求失败好 */
    private const val MAX_LENGTH = 256

    fun of(provider: Provider): String? = when (provider.uaMode) {
        UserAgentMode.DEFAULT -> null
        UserAgentMode.DSH -> DSH
        UserAgentMode.CUSTOM -> sanitize(provider.userAgent)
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
