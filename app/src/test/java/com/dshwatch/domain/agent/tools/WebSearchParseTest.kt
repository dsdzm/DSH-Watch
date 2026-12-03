package com.dshwatch.domain.agent.tools

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

/**
 * 搜索结果的解析。
 *
 * 这里不联网：搜索页结构一变，最先坏的就是解析，而联网测试既慢又不稳，
 * 定位不到是「网络不通」还是「正则不认新结构」。所以用固定的 HTML 片段，
 * 守住三件在真机上踩过的事：
 *
 *  1. 必应的标题在 `h2`、摘要在 `p.b_lineclamp*`，链接要跳过 bing.com 自己的跳转；
 *  2. 同一个链接重复出现时只留一条（必应会在下面再挂一次「相关搜索」）；
 *  3. DuckDuckGo 的 `uddg=` 重定向要还原成真实地址，否则模型拿到的是一串跳转。
 */
class WebSearchParseTest {

    private val bingHtml = """
        <ol id="b_results">
        <li class="b_algo" data-id iid=SERP.1><div class="b_tpcn"><a class="tilk" href="https://book.kotlincn.net/text/getting-started.html"><h2>入门 · <strong>Kotlin</strong> 官方文档 中文版</h2></a></div><div class="b_caption"><p class="b_lineclamp3" data-rslinkclamp-iid="">Kotlin 入门 最新 Kotlin 版本： 2.1.21 Kotlin 是一门现代但已成熟的编程语言。</p></div></li>
        <li class="b_algo" data-id iid=SERP.2><div class="b_tpcn"><a class="tilk" href="https://www.runoob.com/kotlin/kotlin-tutorial.html"><h2>Kotlin 教程 | 菜鸟教程</h2></a></div><div class="b_caption"><p class="b_lineclamp2">Kotlin 是一门运行在 Java 虚拟机上的静态类型编程语言。</p></div></li>
        <li class="b_algo" data-id iid=SERP.3><div><a href="https://www.bing.com/images/search?q=kotlin"><h2>Kotlin 图片</h2></a></div></li>
        <li class="b_algo" data-id iid=SERP.4><div><a href="https://www.runoob.com/kotlin/kotlin-tutorial.html"><h2>Kotlin 教程 | 菜鸟教程</h2></a></div></li>
        </ol>
    """.trimIndent()

    @Test
    fun `bing parses title link and snippet`() {
        val hits = WebSearchTool.parseBing(bingHtml, 6)
        assertThat(hits).hasSize(2)
        assertThat(hits[0].title).isEqualTo("入门 · Kotlin 官方文档 中文版")
        assertThat(hits[0].url).isEqualTo("https://book.kotlincn.net/text/getting-started.html")
        assertThat(hits[0].snippet).contains("2.1.21")
        assertThat(hits[1].url).isEqualTo("https://www.runoob.com/kotlin/kotlin-tutorial.html")
    }

    @Test
    fun `bing skips its own redirect links and duplicates`() {
        val urls = WebSearchTool.parseBing(bingHtml, 6).map { it.url }
        assertThat(urls).containsNoDuplicates()
        assertThat(urls.any { it.contains("bing.com") }).isFalse()
        // SERP.3 是必应自己的图片搜索，SERP.4 是重复链接，都不该出现
        assertThat(urls).hasSize(2)
    }

    @Test
    fun `limit is respected`() {
        assertThat(WebSearchTool.parseBing(bingHtml, 1)).hasSize(1)
    }

    @Test
    fun `duckduckgo unwraps uddg redirect`() {
        val html = """
            <a href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2F&rut=abc" class="result-link">Kotlin Programming Language</a>
            <a href="https://duckduckgo.com/settings">设置</a>
            <a href="https://example.com/a">Example Domain</a>
        """.trimIndent()
        val hits = WebSearchTool.parseDuckDuckGo(html, 6)
        assertThat(hits).hasSize(2)
        assertThat(hits[0].url).isEqualTo("https://kotlinlang.org/")
        assertThat(hits[1].url).isEqualTo("https://example.com/a")
    }

    @Test
    fun `plain strips tags and collapses whitespace`() {
        assertThat(WebSearchTool.plain("<strong>Kotlin</strong>   协程 &amp; 流"))
            .isEqualTo("Kotlin 协程 & 流")
    }

    @Test
    fun `empty page yields no hits instead of throwing`() {
        assertThat(WebSearchTool.parseBing("", 6)).isEmpty()
        assertThat(WebSearchTool.parseDuckDuckGo("", 6)).isEmpty()
    }

    @Test
    fun `every engine builds an absolute https url`() {
        WebSearchTool.engines.forEach { engine ->
            val url = engine.buildUrl("kotlin 协程")
            assertThat(url).startsWith("https://")
            assertThat(url).contains("kotlin")
        }
    }

    // ---------------- 无结果时的推荐位识别 ----------------

    /** 实测抓到的必应兜底块：俄语 query 回的是向日葵、百度网盘这类导航/推广页 */
    private fun fallbackHits() = listOf(
        WebSearchTool.Hit("向日葵远程控制软件 远程控制电脑手机", "https://sunlogin.oray.com/zh_CN/download/", "由于此网站的设置，我们无法提供该页面的具体描述。"),
        WebSearchTool.Hit("百度网盘", "https://pan.baidu.com/s/1b6dbATaO1PkVkf9DEHNj3A", ""),
    )

    @Test
    fun `cyrillic query against chinese fallback blocks is unrelated`() {
        // 这正是用户遇到的情形：query 一个字都不出现在结果里，却结构合法、能解析出来
        assertThat(
            WebSearchTool.allUnrelated("Паустовский Снег рассказ Петровна", fallbackHits())
        ).isTrue()
    }

    @Test
    fun `chinese query against brand pages with a shared word is not filtered`() {
        // 「西蒙诺夫」和「西蒙电气」只共用一个「西蒙」，按整词比对不重合；
        // 但只要有一条结果真的对上词，就不能整批丢掉
        val hits = listOf(
            WebSearchTool.Hit("西蒙电气 - 官网", "https://www.simon.com.cn/", "开关插座"),
            WebSearchTool.Hit("西蒙诺夫《雪》原文", "https://example.org/sneg", "彼得洛芙娜"),
        )
        assertThat(WebSearchTool.allUnrelated("西蒙诺夫 短篇 雪 彼得洛芙娜", hits)).isFalse()
    }

    @Test
    fun `mixed language result that keeps the latin name survives`() {
        val hits = listOf(WebSearchTool.Hit("深度求索 DeepSeek 官方文档", "https://api-docs.deepseek.com/", "搜索接口"))
        assertThat(WebSearchTool.allUnrelated("deepseek search api", hits)).isFalse()
    }

    @Test
    fun `single character or punctuation only query never triggers filtering`() {
        assertThat(WebSearchTool.allUnrelated("雪", fallbackHits())).isFalse()
        assertThat(WebSearchTool.allUnrelated("  ", fallbackHits())).isFalse()
    }

    // ---------------- 官方结果排版 ----------------

    private fun json(vararg pairs: Pair<String, String>) = buildJsonObject {
        pairs.forEach { (k, v) -> put(k, v) }
    }

    @Test
    fun `official results carry site date and long summary`() {
        val items = listOf(
            json(
                "title" to "Снег — Паустовский",
                "url" to "https://lib.misto.kiev.ua/PROZA/PAUSTOWSKIJ/sneg.dhtml",
                "site_name" to "lib.misto.kiev.ua",
                "date" to "2026-06-01T00:00:00+00:00",
                "summary" to "Старик Потапов и Татьяна Петровна…",
                "rerank_score" to "2.4",
            )
        )
        val text = WebSearchTool.formatOfficial("Паустовский Снег", items).orEmpty()
        assertThat(text).contains("DeepSeek 搜索")
        assertThat(text).contains("lib.misto.kiev.ua")
        assertThat(text).contains("2026-06-01")
        assertThat(text).contains("Татьяна Петровна")
    }

    @Test
    fun `official formatter drops entries without url and reports empty`() {
        assertThat(WebSearchTool.formatOfficial("q", listOf(json("title" to "无链接")))).isNull()
        assertThat(WebSearchTool.formatOfficial("q", emptyList())).isNull()
    }

    @Test
    fun `official formatter falls back to snippet when summary is missing`() {
        val text = WebSearchTool.formatOfficial(
            "q",
            listOf(json("title" to "t", "url" to "https://e.com/a", "snippet" to "短摘要")),
        ).orEmpty()
        assertThat(text).contains("短摘要")
    }

    // ---------------- query 长度上限 ----------------

    @Test
    fun `query is clipped to 128 unicode characters`() {
        val long = "雪".repeat(200)
        assertThat(WebSearchTool.clipQuery(long).length).isEqualTo(128)
        // 128 以内原样返回
        assertThat(WebSearchTool.clipQuery("Паустовский Снег")).isEqualTo("Паустовский Снег")
    }

    @Test
    fun `clipping never splits a surrogate pair`() {
        // 每个 emoji 占两个 UTF-16 char；按 char 截会切出半个代理对
        val emoji = "🌨".repeat(200)
        val clipped = WebSearchTool.clipQuery(emoji)
        assertThat(clipped.codePointCount(0, clipped.length)).isEqualTo(128)
        assertThat(clipped.last().isHighSurrogate()).isFalse()
    }
}
