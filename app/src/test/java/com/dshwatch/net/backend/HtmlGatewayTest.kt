package com.dshwatch.net.backend

import com.dshwatch.core.Jsonx
import com.dshwatch.domain.model.ChatTurn
import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.ReasoningEffort
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

/**
 * 「地址打到站点首页」这一类的故障。
 *
 * 起因是一张真机截图：编辑供应商时「对话接口」失败，报的是
 * `返回的不是对话结果：<!DOCTYPE html><html class="chatgpt-theme" …`。
 * 站点对认不出的路径不回 404，而是 200 + 自己的前端页面 ——
 * 用户看到的只有一屏 HTML 标签，根本看不出是 Base URL 少了 `/v1`。
 *
 * 现在的行为：先按填的原样发，拿到网页就补 `/v1` 再发一次；两次都是网页才报
 * [DshError.NotApi]，并且说清真正请求的 URL。
 */
class HtmlGatewayTest {

    private val backend = OpenAiCompatBackend(Jsonx.lenient)

    private val homepage = """<!DOCTYPE html><html class="chatgpt-theme" lang="zh">
        <head><title>K 站</title></head><body><div id="root"></div></body></html>"""

    private val sse = """data: {"choices":[{"delta":{"content":"ok"}}]}""" + "\n\n" + "data: [DONE]\n\n"

    private fun provider() = Provider(
        id = "p",
        name = "k站",
        baseUrl = "http://localhost/v1",
        defaultModel = "m",
    )

    private fun request(base: String) = ChatRequest(
        provider = provider(),
        baseUrl = base,
        apiKey = "sk-test",
        model = "m",
        systemPrompt = "",
        history = listOf(ChatTurn(role = "user", content = "hi")),
        temperature = 0.7f,
        topP = 1f,
        maxTokens = 16,
        stream = true,
        reasoningEffort = ReasoningEffort.DEFAULT,
        usageInStream = false,
    )

    private data class Outcome(val text: String, val failure: DshError?, val paths: List<String>)

    private fun run(baseIsVersioned: Boolean): Outcome {
        val server = MockWebServer()
        server.enqueue(html())
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sse)
        )
        server.start()
        try {
            val base = server.url(if (baseIsVersioned) "/v1" else "/").toString().trimEnd('/')
            var text = ""
            var failure: DshError? = null
            runBlocking {
                backend.streamChat(request(base)).collect { ev ->
                    when (ev) {
                        is ChatEvent.Text -> text += ev.delta
                        is ChatEvent.Failure -> failure = ev.error
                        else -> Unit
                    }
                }
            }
            val paths = (0 until server.requestCount).map { server.takeRequest().path.orEmpty() }
            return Outcome(text, failure, paths)
        } finally {
            server.shutdown()
        }
    }

    private fun html() = MockResponse().setResponseCode(200)
        .setHeader("Content-Type", "text/html; charset=utf-8")
        .setBody(homepage)

    @Test
    fun `homepage at the un-versioned path is retried with v1`() {
        val out = run(baseIsVersioned = false)
        assertThat(out.failure).isNull()
        assertThat(out.text).isEqualTo("ok")
        assertThat(out.paths).containsExactly("/chat/completions", "/v1/chat/completions").inOrder()
    }

    @Test
    fun `a versioned base is never doubled`() {
        // Base URL 里已经有 /v1，就不能再补一层 —— /v1/v1/chat/completions 是真的 404
        assertThat(OpenAiCompatBackend.altWithV1("https://k.example.com/v1", "chat/completions"))
            .isNull()
        assertThat(OpenAiCompatBackend.altWithV1("https://open.bigmodel.cn/api/paas/v4", "chat/completions"))
            .isNull()
        assertThat(OpenAiCompatBackend.altWithV1("https://k.example.com", "chat/completions"))
            .isEqualTo("https://k.example.com/v1/chat/completions")
    }

    @Test
    fun `two homepages report the real url instead of dumping html`() {
        val server = MockWebServer()
        server.enqueue(html())
        server.enqueue(html())
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            var failure: DshError? = null
            runBlocking {
                backend.streamChat(request(base)).collect { ev ->
                    if (ev is ChatEvent.Failure) failure = ev.error
                }
            }
            assertThat(failure).isInstanceOf(DshError.NotApi::class.java)
            val shown = failure!!.describeForUser()
            assertThat(shown).contains("地址不是接口")
            // 关键：给出真正请求的 URL，而不是把一屏 HTML 丢给用户
            assertThat(shown).contains("/chat/completions")
            assertThat(shown).doesNotContain("<!DOCTYPE")
        } finally {
            server.shutdown()
        }
    }
}
