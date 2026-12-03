package com.dshwatch.net.backend

import com.dshwatch.core.Jsonx
import com.dshwatch.domain.model.ChatTurn
import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.ReasoningEffort
import com.dshwatch.domain.model.UserAgentMode
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

/**
 * Chat Completions 路径上的客户端标识。
 *
 * 之所以单独测：UA 是在请求构造里加的，写错位置（比如只加在 Responses
 * 分支）不会报错，只会让「切了 DSH 还是被 403」这种问题继续存在。
 */
class OpenAiCompatBackendUaTest {

    private val backend = OpenAiCompatBackend(Jsonx.lenient)

    private fun provider(mode: UserAgentMode, ua: String = "") = Provider(
        id = "p",
        name = "p",
        baseUrl = "http://localhost/v1",
        defaultModel = "m",
        uaMode = mode,
        userAgent = ua,
    )

    private fun request(provider: Provider, base: String) = ChatRequest(
        provider = provider,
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

    private fun send(p: Provider): String {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """data: {"choices":[{"delta":{"content":"ok"}}]}""" + "\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()
        try {
            runBlocking {
                backend.streamChat(
                    request(p, server.url("/v1").toString().trimEnd('/'))
                ).collect { }
            }
            return server.takeRequest().getHeader("User-Agent").orEmpty()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `default keeps the http library identity`() {
        assertThat(send(provider(UserAgentMode.DEFAULT))).startsWith("okhttp/")
    }

    @Test
    fun `dsh mode is actually sent on the wire`() {
        assertThat(send(provider(UserAgentMode.DSH))).isEqualTo(ClientUa.DSH)
    }

    @Test
    fun `custom mode is sanitized before it reaches the wire`() {
        // 带中文也不能让请求构造失败
        assertThat(send(provider(UserAgentMode.CUSTOM, "claude-cli/1.0.0 中文"))).isEqualTo("claude-cli/1.0.0")
    }
}
