package com.dshwatch.net.backend

import com.dshwatch.BuildConfig
import okhttp3.Request
import java.net.URI

/**
 * OpenCode Go（Console Go）的两条硬要求。
 *
 * `https://opencode.ai/zen/go/v1` 用「会话」决定把请求路由到哪台缓存节点。
 * 自 2026-09 起，缺 `x-opencode-session` 的请求会被直接拒绝：
 *
 * ```text
 * 400 {"type":"MissingSessionID","message":"Request is missing x-opencode-session …"}
 * ```
 *
 * 值不要求格式，只要求**非空、同一会话稳定、不同会话不同**。
 * 同时它要求客户端用一个真实的 UA 标识自己，`okhttp/4.x` 这种泛型库名
 * 正是被它归类为「通用 SDK 流量」的特征之一。
 *
 * 所以这两件事都不该让用户去「自定义请求头」里手填：
 * 只要地址是 opencode.ai，就在这里自动补齐。
 */
internal object OpencodeSession {

    /**
     * 后台请求（摘要、标题、记忆整理、诊断）没有会话可言。
     * 用固定值 —— 文档只要求非空且稳定，**不能每个请求随机生成**，那会毁掉路由缓存。
     */
    const val FALLBACK = "dsh-watch"

    private val ua: String by lazy { "dsh-watch/${BuildConfig.VERSION_NAME}" }

    fun isOpencode(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty() }.getOrDefault("")
        return host.equals("opencode.ai", true) || host.endsWith(".opencode.ai", true)
    }

    /**
     * 补 `x-opencode-session`。
     *
     * 不是 opencode 的地址原样返回：别的网关见到没见过的头，严格一点的会直接 400，
     * 我们没理由让所有供应商陪着一起冒险。
     */
    fun apply(builder: Request.Builder, url: String, key: String): Request.Builder {
        if (!isOpencode(url)) return builder
        return builder.header("x-opencode-session", key.ifBlank { FALLBACK })
    }

    /**
     * 没配 UA 时不要用 `okhttp/4.x` 去见它。
     *
     * 用户自己选过 DSH / 自定义 UA 就尊重用户的选择。
     */
    fun userAgent(configured: String?, url: String): String? =
        configured ?: if (isOpencode(url)) ua else null
}
