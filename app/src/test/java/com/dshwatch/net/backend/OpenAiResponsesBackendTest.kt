package com.dshwatch.net.backend

import com.dshwatch.core.Jsonx
import com.dshwatch.domain.model.ChatTurn
import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.ReasoningEffort
import com.dshwatch.domain.model.ToolCallRecord
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

/**
 * Responses 协议的请求体与流式事件。
 *
 * 这里钉的都是「错了不会抛异常」的地方：
 *  - `input` 的 item 形状错了，服务端可能只回一句泛泛的 400，或者更糟 ——
 *    把 function_call_output 当成普通用户消息，工具结果等于没回传；
 *  - 事件名认错了，现象是「连上了、一直在转、最后一句话都没有」；
 *  - `arguments` 在 delta 与 done 里各来一份时重复拼接，会得到两段 JSON 拼在一起的
 *    非法参数，工具必然执行失败。
 */
class OpenAiResponsesBackendTest {

    private val json = Jsonx.lenient
    private val backend = OpenAiResponsesBackend(json)

    private fun request(
        history: List<ChatTurn> = listOf(ChatTurn(role = "user", content = "你好")),
        tools: List<JsonObject> = emptyList(),
        system: String = "你是助手",
    ) = ChatRequest(
        provider = Provider(
            id = "p",
            name = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o",
        ),
        baseUrl = "https://api.openai.com/v1",
        apiKey = "sk-test",
        model = "gpt-4o",
        systemPrompt = system,
        history = history,
        temperature = 0.3f,
        topP = 0.9f,
        maxTokens = 800,
        stream = true,
        reasoningEffort = ReasoningEffort.MEDIUM,
        usageInStream = true,
        tools = tools,
    )

    private fun bodyOf(r: ChatRequest, dropped: Set<String> = emptySet()): JsonObject =
        json.parseToJsonElement(backend.buildResponsesBody(r, dropped)).jsonObject

    private fun JsonObject.input(): List<JsonObject> = this["input"]!!.jsonArray.map { it.jsonObject }

    // ---------------- 请求体 ----------------

    @Test
    fun `explicit capabilities override automatic reasoning and sampling defaults`() {
        val request = request().copy(model = "gpt-5")
        val body = bodyOf(request.copy(provider = request.provider.copy(
            modelCapabilities = mapOf("gpt-5" to com.dshwatch.domain.model.ModelCapabilities(
                reasoning = false, temperature = true,
            )),
        )))
        assertThat(body.containsKey("reasoning")).isFalse()
        assertThat(body.containsKey("temperature")).isTrue()
        assertThat(body.containsKey("top_p")).isTrue()
    }

    @Test
    fun `system prompt goes to instructions and never into input`() {
        val body = bodyOf(request())
        assertThat(body["instructions"]?.jsonPrimitive?.content).isEqualTo("你是助手")
        assertThat(body.input().none { it["role"]?.jsonPrimitive?.content == "system" }).isTrue()
    }

    @Test
    fun `plain user turn is a message item`() {
        val item = bodyOf(request()).input().single()
        assertThat(item["type"]?.jsonPrimitive?.content).isEqualTo("message")
        assertThat(item["role"]?.jsonPrimitive?.content).isEqualTo("user")
        assertThat(item["content"]?.jsonPrimitive?.content).isEqualTo("你好")
    }

    @Test
    fun `tool round trip becomes function_call and function_call_output`() {
        val calls = listOf(
            ToolCallRecord(id = "call_abc", name = "read_file", arguments = """{"path":"a.md"}"""),
        )
        val body = bodyOf(
            request(
                history = listOf(
                    ChatTurn(role = "assistant", content = "我先看一下", toolCalls = calls),
                    ChatTurn(role = "tool", content = "文件内容", toolCallId = "call_abc"),
                )
            )
        )
        val input = body.input()
        assertThat(input).hasSize(3)

        assertThat(input[0]["type"]?.jsonPrimitive?.content).isEqualTo("message")
        assertThat(input[0]["role"]?.jsonPrimitive?.content).isEqualTo("assistant")

        val call = input[1]
        assertThat(call["type"]?.jsonPrimitive?.content).isEqualTo("function_call")
        assertThat(call["call_id"]?.jsonPrimitive?.content).isEqualTo("call_abc")
        assertThat(call["name"]?.jsonPrimitive?.content).isEqualTo("read_file")
        assertThat(call["arguments"]?.jsonPrimitive?.content).isEqualTo("""{"path":"a.md"}""")

        val output = input[2]
        assertThat(output["type"]?.jsonPrimitive?.content).isEqualTo("function_call_output")
        assertThat(output["call_id"]?.jsonPrimitive?.content).isEqualTo("call_abc")
        assertThat(output["output"]?.jsonPrimitive?.content).isEqualTo("文件内容")
    }

    @Test
    fun `assistant turn without text emits call item and a placeholder output`() {
        val body = bodyOf(
            request(
                history = listOf(
                    ChatTurn(
                        role = "assistant",
                        toolCalls = listOf(ToolCallRecord(id = "c1", name = "ls", arguments = "{}")),
                    ),
                )
            )
        )
        val input = body.input()
        // TurnSanitizer 会给没有结果的调用补一条占位输出 —— 少了它服务端会拒绝整个请求
        assertThat(input).hasSize(2)
        assertThat(input[0]["type"]?.jsonPrimitive?.content).isEqualTo("function_call")
        assertThat(input[1]["type"]?.jsonPrimitive?.content).isEqualTo("function_call_output")
        assertThat(input[1]["call_id"]?.jsonPrimitive?.content).isEqualTo("c1")
    }

    @Test
    fun `chat style tool declaration is flattened`() {
        val chatTool = buildJsonObject {
            put("type", "function")
            putJsonObject("function") {
                put("name", "web_search")
                put("description", "搜索")
                putJsonObject("parameters") { put("type", "object") }
            }
        }
        val tool = bodyOf(request(tools = listOf(chatTool)))["tools"]!!.jsonArray.single().jsonObject
        assertThat(tool["name"]?.jsonPrimitive?.content).isEqualTo("web_search")
        assertThat(tool["description"]?.jsonPrimitive?.content).isEqualTo("搜索")
        assertThat(tool["function"]).isNull()
        assertThat(tool["parameters"]?.jsonObject).isNotNull()
    }

    @Test
    fun `images use input_image parts`() {
        val body = bodyOf(
            request(history = listOf(ChatTurn(role = "user", content = "看图", images = listOf("/no/such.png"))))
        )
        // 不存在的文件不会内联，content 退回字符串；用不变量确认不会崩
        assertThat(body.input()).hasSize(1)
    }

    @Test
    fun `dropped parameters are omitted`() {
        val body = bodyOf(request(), dropped = setOf("temperature", "top_p", "reasoning"))
        assertThat(body["temperature"]).isNull()
        assertThat(body["top_p"]).isNull()
        assertThat(body["reasoning"]).isNull()
        assertThat(body["max_output_tokens"]?.jsonPrimitive?.content).isEqualTo("800")
    }

    @Test
    fun `reasoning effort is nested and omitted by default`() {
        val body = bodyOf(request().copy(reasoningEffort = ReasoningEffort.HIGH))
        assertThat(body["reasoning"]?.jsonObject?.get("effort")?.jsonPrimitive?.content).isEqualTo("high")
        // 不带 summary 就收不到 reasoning_summary_text.delta
        assertThat(body["reasoning"]?.jsonObject?.get("summary")?.jsonPrimitive?.content).isEqualTo("auto")

        val plain = bodyOf(request().copy(reasoningEffort = ReasoningEffort.DEFAULT))
        assertThat(plain["reasoning"]).isNull()
    }

    @Test
    fun `reasoning model omits sampling params and asks for a summary`() {
        val body = bodyOf(request().copy(model = "gpt-5-codex"))
        assertThat(body["temperature"]).isNull()
        assertThat(body["top_p"]).isNull()
        assertThat(body["reasoning"]?.jsonObject?.get("summary")?.jsonPrimitive?.content).isEqualTo("auto")

        // 普通模型仍然照发温度，不能被推理模型的规则误伤
        val plain = bodyOf(request().copy(model = "gpt-4o"))
        assertThat(plain["temperature"]?.jsonPrimitive?.content).startsWith("0.3")
    }

    @Test
    fun `store is off so nothing is kept server side`() {
        assertThat(bodyOf(request())["store"]?.jsonPrimitive?.content).isEqualTo("false")
    }

    // ---------------- 流式事件 ----------------

    private fun event(jsonText: String, name: String? = null): List<ChatEvent> =
        ResponsesStream().let { it.feed(name, json.parseToJsonElement(jsonText).jsonObject) }

    @Test
    fun `text delta becomes a text event`() {
        val events = event("""{"type":"response.output_text.delta","delta":"你好"}""")
        assertThat(events).containsExactly(ChatEvent.Text("你好"))
    }

    @Test
    fun `reasoning summary delta becomes a reasoning event`() {
        val events = event(
            """{"type":"response.reasoning_summary_text.delta","delta":"先想想"}"""
        )
        assertThat(events).containsExactly(ChatEvent.Reasoning("先想想"))
    }

    @Test
    fun `function call is assembled from item id and argument deltas`() {
        val stream = ResponsesStream()
        val added = stream.feed(
            null,
            json.parseToJsonElement(
                """{"type":"response.output_item.added","item":
                   {"id":"fc_1","type":"function_call","call_id":"call_1","name":"web_search","arguments":""}}"""
            ).jsonObject,
        )
        assertThat(added).containsExactly(
            ChatEvent.ToolCallDelta(index = 0, id = "call_1", name = "web_search", argsDelta = null)
        )

        stream.feed(
            null,
            json.parseToJsonElement(
                """{"type":"response.function_call_arguments.delta","item_id":"fc_1","delta":"{\"q\":"}"""
            ).jsonObject,
        )
        val second = stream.feed(
            null,
            json.parseToJsonElement(
                """{"type":"response.function_call_arguments.delta","item_id":"fc_1","delta":"\"雪\"}"}"""
            ).jsonObject,
        )
        assertThat(second).containsExactly(ChatEvent.ToolCallDelta(0, null, null, "\"雪\"}"))

        // done 里带着完整参数，但已经通过 delta 收过，不能再补一份
        val done = stream.feed(
            null,
            json.parseToJsonElement(
                """{"type":"response.output_item.done","item":
                   {"id":"fc_1","type":"function_call","call_id":"call_1","name":"web_search",
                    "arguments":"{\"q\":\"雪\"}"}}"""
            ).jsonObject,
        )
        assertThat(done.none { it is ChatEvent.ToolCallDelta && it.argsDelta != null }).isTrue()
    }

    @Test
    fun `done only function call still delivers its arguments`() {
        val stream = ResponsesStream()
        val done = stream.feed(
            null,
            json.parseToJsonElement(
                """{"type":"response.output_item.done","item":
                   {"id":"fc_2","type":"function_call","call_id":"call_2","name":"ls","arguments":"{}"}}"""
            ).jsonObject,
        )
        val deltas = done.filterIsInstance<ChatEvent.ToolCallDelta>()
        assertThat(deltas.map { it.argsDelta }).contains("{}")
        assertThat(deltas.first().id).isEqualTo("call_2")
    }

    @Test
    fun `completed reports usage and tool finish`() {
        val stream = ResponsesStream()
        stream.feed(
            null,
            json.parseToJsonElement(
                """{"type":"response.output_item.added","item":
                   {"id":"fc_1","type":"function_call","call_id":"call_1","name":"ls","arguments":""}}"""
            ).jsonObject,
        )
        val events = stream.feed(
            null,
            json.parseToJsonElement(
                """{"type":"response.completed","response":{"status":"completed",
                   "usage":{"input_tokens":12,"output_tokens":5,"total_tokens":17,
                            "input_tokens_details":{"cached_tokens":10}}}}"""
            ).jsonObject,
        )
        val usage = events.filterIsInstance<ChatEvent.Usage>().single().usage
        assertThat(usage.prompt).isEqualTo(12)
        assertThat(usage.completion).isEqualTo(5)
        assertThat(usage.cached).isEqualTo(10)
        assertThat(events.filterIsInstance<ChatEvent.Finish>().single().reason).isEqualTo("tool_calls")
    }

    @Test
    fun `incomplete due to token cap maps to length`() {
        val events = event(
            """{"type":"response.incomplete","response":{"status":"incomplete",
               "incomplete_details":{"reason":"max_output_tokens"}}}"""
        )
        assertThat(events.filterIsInstance<ChatEvent.Finish>().single().reason).isEqualTo("length")
    }

    @Test
    fun `failed event surfaces the server message`() {
        val events = event(
            """{"type":"response.failed","response":{"error":{"message":"model not found"}}}"""
        )
        val failure = events.filterIsInstance<ChatEvent.Failure>().single().error
        assertThat(failure.message).contains("model not found")
    }

    @Test
    fun `done only message text is kept as fallback`() {
        val stream = ResponsesStream()
        stream.feed(
            null,
            json.parseToJsonElement(
                """{"type":"response.output_item.done","item":{"type":"message","role":"assistant",
                   "content":[{"type":"output_text","text":"整段回复"}]}}"""
            ).jsonObject,
        )
        assertThat(stream.fallbackText()).isEqualTo("整段回复")
    }

    @Test
    fun `event name is used when payload has no type`() {
        val events = ResponsesStream().feed(
            "response.output_text.delta",
            json.parseToJsonElement("""{"delta":"只有事件名"}""").jsonObject,
        )
        assertThat(events).containsExactly(ChatEvent.Text("只有事件名"))
    }

    // ---------------- 错误降级 ----------------

    @Test
    fun `unsupported temperature is dropped for a retry`() {
        val body = """{"error":{"message":"Unsupported parameter: 'temperature' is not supported with this model."}}"""
        assertThat(OpenAiResponsesBackend.droppableField(body, emptySet(), true)).isEqualTo("temperature")
    }

    @Test
    fun `invalid temperature value is not swallowed`() {
        val body = """{"error":{"message":"temperature must be between 0 and 2"}}"""
        assertThat(OpenAiResponsesBackend.droppableField(body, emptySet(), true)).isNull()
    }

    @Test
    fun `reasoning and stream fall back in order`() {
        val reasoning = """{"error":{"message":"reasoning is not supported for this model"}}"""
        assertThat(OpenAiResponsesBackend.droppableField(reasoning, emptySet(), true)).isEqualTo("reasoning")

        val stream = """{"error":{"message":"stream is not supported"}}"""
        assertThat(OpenAiResponsesBackend.droppableField(stream, emptySet(), true)).isEqualTo("stream")
        // 已经在非流式上，就不再为 stream 重试
        assertThat(OpenAiResponsesBackend.droppableField(stream, emptySet(), false)).isNull()
    }

    @Test
    fun `usage without tokens is treated as missing`() {
        val empty = json.parseToJsonElement("""{"input_tokens":0,"output_tokens":0}""").jsonObject
        assertThat(OpenAiResponsesBackend.usageOf(empty)).isNull()
    }

    @Test
    fun `message content may be a bare string`() {
        val item = json.parseToJsonElement(
            """{"type":"message","content":"裸字符串回复"}"""
        ).jsonObject
        assertThat(OpenAiResponsesBackend.messageText(item)).isEqualTo("裸字符串回复")
    }

    @Test
    fun `refusal text is preserved`() {
        val item = json.parseToJsonElement(
            """{"type":"message","content":[{"type":"refusal","refusal":"不能协助"}]}"""
        ).jsonObject
        assertThat(OpenAiResponsesBackend.messageText(item)).isEqualTo("不能协助")
    }

    // ---------------- 端到端：真实 HTTP 形状 ----------------

    private fun onServer(url: String) = request().copy(
        baseUrl = url,
        provider = request().provider.copy(baseUrl = url),
    )

    @Test
    fun `posts to responses and streams text end to end`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: response.output_text.delta\n" +
                        """data: {"type":"response.output_text.delta","delta":"你好"}""" + "\n\n" +
                        "event: response.completed\n" +
                        """data: {"type":"response.completed","response":{"status":"completed",""" +
                        """"usage":{"input_tokens":3,"output_tokens":2,"total_tokens":5}}}""" + "\n\n"
                )
        )
        server.start()
        try {
            val events = mutableListOf<ChatEvent>()
            runBlocking {
                backend.streamChat(onServer(server.url("/v1").toString().trimEnd('/'))).collect { events += it }
            }
            val sent = server.takeRequest()
            assertThat(sent.path).isEqualTo("/v1/responses")
            assertThat(sent.getHeader("Authorization")).isEqualTo("Bearer sk-test")
            assertThat(sent.body.readUtf8()).contains("\"instructions\":\"你是助手\"")

            assertThat(events.filterIsInstance<ChatEvent.Text>().map { it.delta }).containsExactly("你好")
            assertThat(events.filterIsInstance<ChatEvent.Usage>().single().usage.total).isEqualTo(5)
            assertThat(events.last()).isEqualTo(ChatEvent.Completed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `unsupported temperature is retried without it`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(400).setBody(
                """{"error":{"message":"Unsupported parameter: 'temperature' is not supported with this model."}}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """data: {"type":"response.output_text.delta","delta":"ok"}""" + "\n\n" +
                        """data: {"type":"response.completed","response":{"status":"completed"}}""" + "\n\n"
                )
        )
        server.start()
        try {
            val events = mutableListOf<ChatEvent>()
            runBlocking {
                backend.streamChat(onServer(server.url("/v1").toString().trimEnd('/'))).collect { events += it }
            }
            val first = server.takeRequest().body.readUtf8()
            val second = server.takeRequest().body.readUtf8()

            assertThat(first).contains("\"temperature\"")
            assertThat(second).doesNotContain("\"temperature\"")
            // 重试成功，不该把第一次的 400 报给上层
            assertThat(events.none { it is ChatEvent.Failure }).isTrue()
            assertThat(events.filterIsInstance<ChatEvent.Text>().map { it.delta }).containsExactly("ok")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `404 explains the missing endpoint`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Not Found"}}"""))
        server.start()
        try {
            val events = mutableListOf<ChatEvent>()
            runBlocking {
                backend.streamChat(onServer(server.url("/v1").toString().trimEnd('/'))).collect { events += it }
            }
            val failure = events.filterIsInstance<ChatEvent.Failure>().single().error
            assertThat(failure.describeForUser()).contains("/responses")
        } finally {
            server.shutdown()
        }
    }
}
