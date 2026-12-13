package com.dshwatch.net.backend

import com.dshwatch.core.Logx
import com.dshwatch.domain.model.Provider
import com.dshwatch.net.HtmlText
import com.dshwatch.net.Http
import kotlinx.coroutines.Dispatchers
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * 两条直连协议共用的 HTTP 细节：鉴权头、客户端标识、地址容错。
 *
 * 抽出来的理由是**一致性**：聊天、模型列表、四步诊断是三个入口，
 * 任何一个少带一个头，用户看到的就是「测试能过、发消息失败」——
 * 这类问题在手表上几乎无法自查。所以这里只有一份实现，谁都绕不过去。
 */
internal object ApiHttp {

    private const val TAG = "ApiHttp"

    /**
     * 凭据落到哪个头。
     *
     * 只有一个地方决定这件事：账号 token 走 `x-dsh-auth-token`，
     * API Key 走 `Authorization: Bearer`。**不要两个都发** ——
     * 服务端见到 Authorization 会优先按 API Key 校验，账号 token 直接被判无效。
     */
    fun applyAuth(builder: Request.Builder, credential: String, account: Boolean) {
        if (account) builder.header("x-dsh-auth-token", credential)
        else builder.header("Authorization", "Bearer $credential")
    }

    suspend fun get(url: String, apiKey: String, provider: Provider): Pair<Int, String> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url)
            applyAuth(builder, apiKey, provider.accountAuth)
            ClientUa.applyTo(builder, provider, url)
            OpencodeSession.apply(builder, url, OpencodeSession.FALLBACK)
            val req = builder.header("Accept", "application/json").get().build()
            Http.client.newCall(req).execute().use { r -> r.code to r.body?.string().orEmpty() }
        }

    suspend fun post(
        url: String,
        apiKey: String,
        provider: Provider,
        body: String,
        accept: String,
    ): Pair<Int, String> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url)
        applyAuth(builder, apiKey, provider.accountAuth)
        ClientUa.applyTo(builder, provider, url)
        OpencodeSession.apply(builder, url, OpencodeSession.FALLBACK)
        val req = builder
            .header("Accept", accept)
            .post(body.toRequestBody(Http.JSON_MEDIA))
            .build()
        Http.client.newCall(req).execute().use { r -> r.code to r.body?.string().orEmpty() }
    }

    /**
     * 地址容错：先按填的原样发，拿到网页再补 `/v1` 发一次。
     *
     * 只在「响应体是网页」时触发 —— 这既不是鉴权失败也不是参数错误，
     * 而是**路径没落到接口上**。站点对认不出的路径普遍回 200 + 首页，
     * 而不是 404，于是 Base URL 写成 `https://站点`（少了 `/v1`）时
     * 只会拿到一坨 HTML。补一版再试是唯一可能的自救，两次都是网页才放弃。
     */
    suspend fun fetchWithVersionFallback(
        baseUrl: String,
        path: String,
        call: suspend (String) -> Pair<Int, String>,
    ): Pair<Int, String> {
        val primary = OpenAiCompatBackend.endpointOf(baseUrl, path)
        val first = call(primary)
        if (!HtmlText.isHtml("", first.second)) return first
        val alt = OpenAiCompatBackend.altWithV1(baseUrl, path)
            ?: throw DshError.NotApi(primary, first.second)
        Logx.w(TAG, "地址返回网页，按 /v1 前缀重试：$alt")
        val second = call(alt)
        if (HtmlText.isHtml("", second.second)) throw DshError.NotApi(alt, second.second)
        return second
    }

    /** 只认 content-type：流式响应读不了 body，内容判断留给读得到 body 的路径 */
    fun looksLikeHtml(resp: Response): Boolean =
        resp.header("Content-Type")?.contains("html", ignoreCase = true) == true
}
