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
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Test

/**
 * Chat Completions 路径上的客户端标识。
 *
 * 之所以单独测：UA 与配套头是在请求构造里加的，写错位置（比如只加在 Responses
 * 分支、或只加了 UA 却漏了 `originator`）不会报错，只会让「切了 DSH / Codex
 * 还是被 403」这种问题继续存在 —— 而用户看到的现象和没改之前一模一样。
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

    private fun request(provider: Provider, base: String, sessionKey: String = "") = ChatRequest(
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
        sessionKey = sessionKey,
    )

    private fun record(p: Provider, sessionKey: String = ""): RecordedRequest {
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
                    request(p, server.url("/v1").toString().trimEnd('/'), sessionKey)
                ).collect { }
            }
            return server.takeRequest()
        } finally {
            server.shutdown()
        }
    }

    private fun send(p: Provider, sessionKey: String = ""): String =
        record(p, sessionKey).getHeader("User-Agent").orEmpty()

    @Test
    fun `default keeps the http library identity`() {
        assertThat(send(provider(UserAgentMode.DEFAULT))).startsWith("okhttp/")
    }

    @Test
    fun `dsh mode is actually sent on the wire`() {
        assertThat(send(provider(UserAgentMode.DSH))).isEqualTo(ClientUa.DSH)
    }

    @Test
    fun `dsh mode sends the session header on the wire`() {
        val req = record(provider(UserAgentMode.DSH), sessionKey = "conv-42")
        assertThat(req.getHeader("x-deepseek-harness-session-id")).isEqualTo("conv-42")
    }

    @Test
    fun `codex mode sends originator on the wire`() {
        val req = record(provider(UserAgentMode.CODEX))
        assertThat(req.getHeader("User-Agent")).isEqualTo(ClientUa.CODEX)
        assertThat(req.getHeader("originator")).isEqualTo(ClientUa.CODEX_ORIGINATOR)
    }

    @Test
    fun `custom mode is sanitized before it reaches the wire`() {
        // 带中文也不能让请求构造失败
        assertThat(send(provider(UserAgentMode.CUSTOM, "claude-cli/1.0.0 中文"))).isEqualTo("claude-cli/1.0.0")
    }

    @Test
    fun `custom mode does not inherit other clients' headers`() {
        val req = record(provider(UserAgentMode.CUSTOM, "claude-cli/1.0.0"))
        assertThat(req.getHeader("originator")).isNull()
    }
}
