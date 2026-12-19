package com.dshwatch.domain.agent.tools

import com.dshwatch.domain.agent.AgentTool
import com.dshwatch.domain.agent.Schema
import com.dshwatch.domain.agent.ToolContext
import com.dshwatch.domain.agent.ToolResult
import com.dshwatch.domain.agent.ToolSafety
import com.dshwatch.domain.agent.intOf
import com.dshwatch.domain.agent.strOf
import com.dshwatch.domain.agent.stringMapOf
import com.dshwatch.net.CustomHeaders
import com.dshwatch.net.Http
import com.dshwatch.net.backend.ApiHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 联网搜索。
 *
 * ## 为什么不再只走 DuckDuckGo
 *
 * 1.17 之前这里只有一个源：`lite.duckduckgo.com`。它在境外网络很好用，
 * 但在国内是**直接超时**——用户看到的是「连不上底层搜索源」，
 * 然后模型被迫退化成 http_fetch 抓某个它猜出来的网址。
 *
 * 现在的顺序是「先国内可达、再海外备选」：
 *
 *  1. `cn.bing.com`：国内直连，返回的是服务端渲染的 HTML（5 条自然结果），
 *     支持 site: / 引号 等语法，实测 0.3s 内返回；
 *  2. `lite.duckduckgo.com`：保留给能出去的设备，但**只给 10 秒**，
 *     免得一个不可达的源把整轮对话吊住。
 *
 * 百度没有进名单：它对非浏览器 UA 会返回 2MB 的「安全验证」页，
 * 解析出来全是空结果，比失败还误导人。
 *
 * ## 关于超时
 *
 * [Http.client] 的 readTimeout 是 180 秒 —— 那是给大模型流式响应用的。
 * 搜索必须快速失败换源，所以这里单独建一个 callTimeout=12s 的 client。
 */
object WebSearchTool : AgentTool {
    const val SEARCH_KEY_ID = "__deepseek_search__"
    private const val SEARCH_URL = "https://api.deepseek.com/v1/tools/search"

    override val name = "web_search"
    override val description =
                    "联网搜索，返回标题 + 链接 + 摘要。用于你不知道或可能过时的信息。" +
            "支持 site:、-site:、\"精确短语\"、after:/before: 等语法，多个条件空格组合；需要自定义请求头时传 headers。已知网址要精确取内容用 http_fetch。"
    override val safety = ToolSafety.NETWORK
    override val parameters = Schema.obj(
        properties = mapOf(
            "query" to Schema.str("搜索关键词，支持 site: / -site: / \"短语\" / after: / before: 语法"),
            "max_results" to Schema.int("最多返回多少条，默认 6", 1, 10),
            "headers" to Schema.strMap(
                "自定义请求头（键值对，值必须是字符串）。可覆盖默认的 User-Agent / Accept；" +
                    "部分搜索源会按 Referer 或 Cookie 返回不同结果"
            ),
        ),
        required = listOf("query"),
    )

    /** 一条搜索结果 */
    internal data class Hit(val title: String, val url: String, val snippet: String)

    /**
     * 一个搜索源。
     *
     * 解析函数单独抽出来，是为了能用固定的 HTML 片段做单测 ——
     * 搜索页结构会变，但至少「解析器认不认这份结构」这件事不该靠联网验证。
     */
    internal class Engine(
        val label: String,
        val buildUrl: (String) -> String,
        val parse: (String, Int) -> List<Hit>,
    )

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120 Mobile Safari/537.36"

    /** 顺序即优先级：国内可达的放前面 */
    internal val engines: List<Engine> = listOf(
        Engine(
            label = "bing",
            buildUrl = { q -> "https://cn.bing.com/search?q=${enc(q)}&count=10&setlang=zh-Hans" },
            parse = ::parseBing,
        ),
        Engine(
            label = "duckduckgo",
            buildUrl = { q -> "https://lite.duckduckgo.com/lite/?q=${enc(q)}" },
            parse = ::parseDuckDuckGo,
        ),
    )

    /** 搜索专用 client：整次调用 12 秒封顶，失败立刻换源 */
    private val client by lazy {
        Http.client.newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 官方搜索单独一个 client，给 30 秒。
     *
     * 官方接口要现抓网页再重排，冷门语种（西里尔文、小语种长句）经常在 10 秒以上；
     * 跟着 HTML 源用 12 秒，会在最需要它的时候先超时，然后悄悄退回 Bing ——
     * 用户看到的是「搜出来一堆无关页」，而不是「官方超时了」。
     */
    private val officialClient by lazy {
        Http.client.newBuilder()
            // OkHttp 跨域重定向时不会自动移除账号的自定义认证头。
            .followRedirects(false)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val query = args.strOf("query")?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolResult.fail("缺少 query 参数")
        val limit = (args.intOf("max_results") ?: 6).coerceIn(1, 10)
        val custom = CustomHeaders.sanitize(args.stringMapOf("headers"))

        /*
         * 优先走 DeepSeek 官方搜索接口。
         *
         * 为什么把它放第一位：这是**模型自己那家**的搜索，返回的是已经排好序的
         * 结构化结果（标题 / 链接 / 600~800 字的长摘要 / 发布时间 / 权威度），
         * 而下面那两条路抓的是搜索页 HTML，解析器一遇到改版就空手而归。
         * 按次计费（约 0.005 元/次），比省下来的失败重试便宜。
         *
         * 优先使用独立搜索 Key，否则沿用 DeepSeek 渠道的凭据。自定义请求头只用于 HTML 源。
         * （带了 headers 说明他要的是「原样抓某个源」，不该被换掉）。
         *
         * 官方失败时**必须留下原因**：不然用户只看到首行的 (bing)，
         * 无从判断是「这个版本没接官方」还是「接了但这台设备调不通」。
         */
        var officialNote = ""
        if (custom.values.isEmpty()) {
            val attempt = runCatching { searchDeepSeek(query, limit, ctx) }.getOrElse { e ->
                if (e is CancellationException) throw e
                // 请求头格式异常可能包含凭据原文。
                SearchAttempt(null, "官方搜索未使用：${e.javaClass.simpleName}")
            }
            attempt.result?.let { return it }
            officialNote = attempt.note
        } else {
            officialNote = "官方搜索未使用：调用带了自定义请求头，按原样抓取"
        }

        val failures = ArrayList<String>()
        var emptySource: String? = null
        var unrelated: String? = null

        for (engine in engines) {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { fetch(engine, query, custom.values) }
            }
            outcome.onFailure { e ->
                if (e is CancellationException) throw e
                failures += "${engine.label}: ${e.javaClass.simpleName}"
            }
            val html = outcome.getOrNull() ?: continue
            val hits = runCatching { engine.parse(html, 10) }.getOrDefault(emptyList())
                .filter { validLink(it.url) }.distinctBy { it.url.substringBefore('#') }.take(limit)
            if (hits.isEmpty()) {
                emptySource = engine.label
                continue
            }
            // 无结果时必应会把「热门站点」填进 li.b_algo（抖音、B 站、向日葵这类）。
            // 它们结构合法、解析得出来，但和 query 一个字都不重合 ——
            // 直接交给模型，等于把广告页当答案。
            if (allUnrelated(query, hits)) {
                unrelated = "${engine.label} 返回的 ${hits.size} 条与关键词没有词重合，" +
                    "判定为该源无结果（通常是搜索量太低时的推荐位）"
                continue
            }
            return ToolResult.ok(
                buildString {
                    if (custom.rejected.isNotEmpty()) {
                        append(CustomHeaders.rejectedNote(custom.rejected)).append('\n')
                    }
                    append("搜索「").append(query).append("」的结果（")
                        .append(engine.label).append("）：\n")
                    hits.forEachIndexed { i, h ->
                        append(i + 1).append(". ").append(h.title).append('\n')
                        append("   ").append(h.url).append('\n')
                        if (h.snippet.isNotBlank()) append("   ").append(h.snippet).append('\n')
                    }
                    append("（如需完整内容，用 http_fetch 抓上面某个链接）")
                    if (officialNote.isNotBlank()) append('（').append(officialNote).append('）')
                }
            )
        }

        // 全都失败：把每个源的原因列出来，模型才能判断是「网络不通」还是「关键词没结果」
        val officialLine = if (officialNote.isNotBlank()) officialNote + "。" else ""
        if (failures.isNotEmpty()) {
            return ToolResult.fail(
                officialLine +
                    "搜索失败：所有搜索源都不可用（" + failures.joinToString("；") + "）。" +
                    "这台设备可能访问不了这些服务，请改用 http_fetch 直接抓已知网址，" +
                    "或基于已有知识回答并说明不确定性。"
            )
        }
        return ToolResult.ok(
            officialLine +
                (unrelated?.let { "没有搜到「$query」的结果：$it。" }
                    ?: "没有搜到「$query」的结果（${emptySource ?: "搜索源"} 返回了空页面，可能无结果或页面结构变了）。")
        )
    }

    override fun summarize(args: JsonObject) = "搜 ${args.strOf("query")}"

    // ------------------------------------------------------------------
    // DeepSeek 官方搜索
    // ------------------------------------------------------------------

    /**
     * 一次官方搜索尝试的结果。
     *
     * [result] 为空时 [note] 说明「为什么没用上」，由调用方附在回落结果末尾 ——
     * 静默回落是上一版最大的问题：用户只看到 (bing)，没法区分「这个版本没接官方」
     * 和「接了、但这台设备调不通」。
     */
    private data class SearchAttempt(val result: ToolResult?, val note: String = "")

    /** 独立 Key 和账号令牌只发往官方。兼容网关仍只使用自己的 Key 和地址。 */
    internal fun searchBuilder(ctx: ToolContext): Request.Builder? {
        val shared = ctx.apiKeyOf(SEARCH_KEY_ID).trim()
        val builder = Request.Builder().url(SEARCH_URL)
        if (shared.isNotEmpty()) {
            ApiHttp.applyAuth(builder, shared, account = false)
            return builder
        }
        val provider = ctx.settings().activeProvider ?: return null
        val credential = if (provider.accountAuth) {
            ctx.deepSeekToken()
        } else {
            val base = provider.normalizedBaseUrl().trimEnd('/')
            if (!com.dshwatch.domain.DeepSeekPricing.isDeepSeek(base, provider.defaultModel, provider.name)) return null
            builder.url(if (base.endsWith("/v1")) "$base/tools/search" else "$base/v1/tools/search")
            ctx.apiKeyOf(provider.id)
        }
        if (credential.isBlank()) return null
        ApiHttp.applyAuth(builder, credential, provider.accountAuth)
        return builder
    }

    /**
     * 调 `POST /v1/tools/search`。
     *
     * 返回 [SearchAttempt.result] 为 null 表示「这次不该走它 / 走不通」，
     * 由调用方原样回落到 HTML 源 —— 搜索失败不该让整个工具报错，
     * 那会让模型以为「这台设备不能联网」。
     */
    private suspend fun searchDeepSeek(query: String, limit: Int, ctx: ToolContext): SearchAttempt =
        withContext(Dispatchers.IO) {
            val builder = searchBuilder(ctx)
                ?: return@withContext SearchAttempt(null, "官方搜索未使用：未配置搜索 Key 且当前渠道没有可用的 DeepSeek 凭据")
            // 官方对 query 的硬上限是 128 个 Unicode 字符，超了整个请求 400。
            // 长 query 往往后半段是修饰语，截断后再搜比直接退回抓页面更接近用户本意。
            val asked = clipQuery(query)
            val body = buildJsonObject {
                put("query", asked)
                put("count", limit)
                // 打开正文会把整页塞进结果，token 立刻翻十倍；摘要已经够模型判断相关性
                put("need_content", false)
            }
            val request = builder
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody(Http.JSON_MEDIA))
                .build()

            val text = try {
                officialClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        // 402 余额、429 限流、401 换 Key —— 都不该打断对话，交给 HTML 源接手
                        return@withContext SearchAttempt(
                            null,
                            "官方搜索未使用：HTTP ${resp.code} ${officialHint(resp.code)}",
                        )
                    }
                    boundedBody(resp.body)
                }
            } catch (e: IOException) {
                return@withContext SearchAttempt(
                    null,
                    "官方搜索未使用：${e.javaClass.simpleName} ${e.message.orEmpty().take(40)}",
                )
            }

            val root = runCatching {
                com.dshwatch.core.Jsonx.lenient.parseToJsonElement(text).jsonObject
            }.getOrNull() ?: return@withContext SearchAttempt(null, "官方搜索未使用：响应不是 JSON")

            val items = (root["results"] as? JsonArray).orEmpty()
                .mapNotNull { it as? JsonObject }
            if (items.isEmpty()) {
                return@withContext SearchAttempt(null, "官方搜索未使用：官方返回 0 条结果")
            }

            val formatted = formatOfficial(asked, items, limit)
                ?: return@withContext SearchAttempt(null, "官方搜索未使用：结果里没有可用链接")

            val clippedNote = if (asked != query) "（query 超过 128 字符，已截断后再搜）\n" else ""
            SearchAttempt(ToolResult.ok(clippedNote + formatted))
        }

    /**
     * 截到官方允许的 128 个 **Unicode 字符**。
     *
     * 不能用 `take(128)`：Kotlin 的 String 是 UTF-16，emoji 占两个 char，
     * 那样截会切在代理对中间，拼出一个非法字符。
     */
    internal fun clipQuery(q: String): String =
        if (q.codePointCount(0, q.length) <= 128) q
        else q.substring(0, q.offsetByCodePoints(0, 128))

    /**
     * 把官方结果排成给模型读的文本。抽成纯函数是为了能离线测 ——
     * 字段名（summary / site_name / date）写错一个，表现是「搜索有结果但摘要全空」，
     * 不报错、只是安静地变差。
     */
    internal fun formatOfficial(query: String, items: List<JsonObject>, limit: Int = 10): String? {
        val seen = HashSet<String>()
        val sb = StringBuilder()
        sb.append("搜索「").append(query).append("」的结果（DeepSeek 搜索）：\n")
        var n = 0
        items.forEach { item ->
            val url = item.str("url").orEmpty().trim()
            if (n >= limit || !validLink(url) || !seen.add(url.substringBefore('#'))) return@forEach
            n++
            sb.append(n).append(". ").append(item.str("title").orEmpty()).append('\n')
            sb.append("   ").append(url).append('\n')
            val site = item.str("site_name").orEmpty()
            val date = item.str("date").orEmpty().take(10)
            val meta = listOf(site, date).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) sb.append("   ").append(meta).append('\n')
            // summary 是给模型读的长摘要；没有就退回 snippet
            val digest = item.str("summary")?.takeIf { it.isNotBlank() }
                ?: item.str("snippet").orEmpty()
            if (digest.isNotBlank()) sb.append("   ").append(digest.take(600)).append('\n')
        }
        if (n == 0) return null
        sb.append("（如需完整内容，用 http_fetch 抓上面某个链接）")
        return sb.toString()
    }

    /** 官方接口的状态码翻译。只取用户能据此行动的那几个 */
    private fun officialHint(code: Int): String = when (code) {
        401 -> "凭据无效（API Key 或账号登录已过期）"
        402 -> "余额不足"
        429 -> "限流"
        400 -> "参数被拒（query 限 1~128 字符）"
        in 500..599 -> "服务端错误"
        else -> ""
    }

    private fun fetch(engine: Engine, query: String, headers: Map<String, String>): String {
        val builder = Request.Builder()
            .url(engine.buildUrl(query))
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        CustomHeaders.apply(builder, headers)
        client.newCall(builder.get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            return boundedBody(resp.body)
        }
    }

    private fun validLink(url: String) = runCatching {
        val uri = java.net.URI(url)
        uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
    }.getOrDefault(false)

    internal fun boundedBody(body: okhttp3.ResponseBody?): String {
        if (body == null) return ""
        val max = 2L * 1024 * 1024
        if (body.contentLength() > max || body.source().request(max + 1)) throw IOException("搜索响应过大")
        return body.string()
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** 取字符串字段；非字符串或缺失都当空 */
    private fun JsonObject.str(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content

    // ------------------------------------------------------------------
    // Bing
    // ------------------------------------------------------------------

    private val BING_ITEM = Regex(
        """<li class="b_algo".*?</li>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val H2 = Regex(
        """<h2[^>]*>(.*?)</h2>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val BING_SNIPPET = Regex(
        """<p class="b_lineclamp[^"]*"[^>]*>(.*?)</p>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val HREF = Regex("""href="(https?://[^"]+)"""", RegexOption.IGNORE_CASE)

    /**
     * 解析必应结果页。
     *
     * 结构是 `li.b_algo` 一条结果，标题在 `h2` 里，摘要在 `p.b_lineclamp*` 里。
     * 链接取块内第一个非必应域名 —— 必应会插自己的「图片/视频/翻译」链接，
     * 但那些都在 `bing.com` 下，按域名排掉即可。
     */
    internal fun parseBing(html: String, limit: Int): List<Hit> {
        val out = ArrayList<Hit>()
        val seen = HashSet<String>()
        BING_ITEM.findAll(html).forEach { m ->
            if (out.size >= limit) return@forEach
            val block = m.value
            val url = HREF.findAll(block).map { it.groupValues[1] }
                .firstOrNull { u ->
                    !u.contains("bing.com") && !u.contains("microsoft.com") && !u.contains("msn.com")
                } ?: return@forEach
            val title = H2.find(block)?.groupValues?.get(1)?.let(::plain).orEmpty()
            if (title.length < 2) return@forEach
            if (!seen.add(url)) return@forEach
            val snippet = BING_SNIPPET.find(block)?.groupValues?.get(1)?.let(::plain).orEmpty()
            out += Hit(title, url, snippet)
        }
        return out
    }

    // ------------------------------------------------------------------
    // 兜底页识别
    // ------------------------------------------------------------------

    private val WORD_SPLIT = Regex("[^\\p{L}\\p{N}]+")

    /**
     * 这批结果与 query 是否**一个词都不重合**。
     *
     * 用来识别"无结果时回填的推荐位"：必应遇到冷门/西里尔文 query 时，
     * 会把抖音、B 站、向日葵这类站点的推广块塞进 `li.b_algo`，结构与自然结果
     * 完全一样，解析器照单全收。它们和 query 没有任何词重合 ——
     * 交给模型就是拿广告页当答案，还会顺着编下去。
     *
     * 判定刻意保守：只要有一条结果对上一个词就放过。宁可留下一条弱相关，
     * 也不误杀「英文 query + 中文结果」这种正常情况。
     */
    internal fun allUnrelated(query: String, hits: List<Hit>): Boolean {
        val words = WORD_SPLIT.split(query.lowercase())
            .filter { it.length >= 2 }
            .distinct()
        if (words.isEmpty()) return false
        return hits.none { hit ->
            val hay = (hit.title + " " + hit.snippet).lowercase()
            words.any { hay.contains(it) }
        }
    }

    // ------------------------------------------------------------------
    // DuckDuckGo lite
    // ------------------------------------------------------------------

    private val ANCHOR = Regex(
        """<a\b[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    internal fun parseDuckDuckGo(html: String, limit: Int): List<Hit> {
        val out = ArrayList<Hit>()
        val seen = HashSet<String>()
        ANCHOR.findAll(html).forEach { m ->
            if (out.size >= limit) return@forEach
            var href = m.groupValues[1]
            val title = plain(m.groupValues[2])

            // lite 端点会包一层跳转：//duckduckgo.com/l/?uddg=<编码后的真实地址>
            if (href.contains("uddg=")) {
                href = runCatching {
                    val e = href.substringAfter("uddg=").substringBefore('&')
                    URLDecoder.decode(e, "UTF-8")
                }.getOrDefault(href)
            } else if (href.startsWith("//")) {
                href = "https:$href"
            }
            if (!href.startsWith("http")) return@forEach
            if (href.contains("duckduckgo.com")) return@forEach
            if (title.length < 3) return@forEach
            if (!seen.add(href)) return@forEach
            out += Hit(title, href, "")
        }
        return out
    }

    // ------------------------------------------------------------------

    private val TAGS = Regex("<[^>]+>")
    private val SPACES = Regex("\\s+")

    /** 去标签 + 还原实体 + 压空白；结果里混着 `<strong>` 高亮，不去掉会干扰阅读 */
    internal fun plain(s: String): String = SPACES.replace(
        unescape(TAGS.replace(s, "")).trim(),
        " ",
    )

    private fun unescape(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
        .replace("&#183;", "·").replace("&mdash;", "—")
}
