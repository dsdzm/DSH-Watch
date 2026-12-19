package com.dshwatch

import com.dshwatch.data.store.ConversationStore
import com.dshwatch.data.store.StoredConversation
import com.dshwatch.domain.agent.*
import com.dshwatch.domain.agent.tools.WebSearchTool
import com.dshwatch.domain.model.*
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `restart preserves uncertain operation and tool tail without rewriting long history`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = tmp.newFolder()
        fun open() = ConversationStore(dir, Json, dispatcher)
        val first = open()
        val conv = ConversationStore.newConversation("p", "model", "")
        val origin = ConversationStore.newMessage(Role.USER, "目标")
        val call = ToolCallRecord("c1", "write_file")
        val msg = ConversationStore.newMessage(Role.ASSISTANT, "").copy(toolCalls = listOf(call))
        val messages = List(500) { ConversationStore.newMessage(Role.USER, "历史 $it") } + origin + msg
        first.save(StoredConversation(conv, messages))
        val base = dir.resolve("${conv.id}.json").readBytes()
        val task = AgentTask(origin.id, conv.id, origin.content, "p", "model", TaskBudget(), pendingTool = call.name)
        first.tasks.save(task)
        val updated = msg.copy(toolCalls = listOf(call.copy(status = ToolStatus.SUCCESS, result = "ok")))
        first.saveToolTail(conv.id, updated)
        assertThat(dir.resolve("${conv.id}.json").readBytes()).isEqualTo(base)
        val reopened = open()
        val saved = reopened.tasks.load().tasks.single()
        assertThat(saved.state).isEqualTo(TaskState.INTERRUPTED)
        assertThat(saved.pendingTool).isEqualTo(call.name)
        val restored = reopened.load(conv.id)!!
        assertThat(restored.messages).hasSize(502)
        assertThat(restored.messages.last()).isEqualTo(updated)
        reopened.save(restored)
        assertThat(dir.resolve("${conv.id}.tail").exists()).isFalse()
        reopened.delete(conv.id)
        assertThat(open().tasks.load().tasks).isEmpty()
    }

    @Test fun `accumulated budgets stop further work including missing pricing`() {
        val provider = Provider(id = "p", name = "test", priceInPerMillion = 1.0, priceOutPerMillion = 3.0)
        val task = AgentTask("a", "b", "c", "p", "m", TaskBudget(cost = 0.5))
        val used = task.charge(TokenUsage(prompt = 200000, completion = 100000), provider)
        assertThat(used.limit(provider)).contains("费用")
        assertThat(task.limit(provider.copy(priceInPerMillion = 0.0))).contains("单价")
        assertThat(used.copy(budget = TaskBudget(tokens = 300000)).limit(provider)).contains("Token")
        assertThat(task.copy(elapsed = 1800000).limit(provider)).contains("时间")
    }

    @Test fun `search removes invalid or duplicate links before counting and caps response bytes`() {
        val items = listOf("javascript:void(0)", "https://a.example/1", "https://a.example/1#same", "https://b.example/2", "https://c.example/3")
            .map { buildJsonObject { put("url", it) } }
        val output = WebSearchTool.formatOfficial("测试", items, 2)!!
        assertThat(output).contains("https://b.example/2")
        assertThat(output).doesNotContain("#same")
        assertThat(output).doesNotContain("javascript:")
        assertThat(output).doesNotContain("c.example")
        assertThat(runCatching { WebSearchTool.boundedBody(ByteArray(2097153).toResponseBody()) }.exceptionOrNull()).isInstanceOf(java.io.IOException::class.java)
        assertThat(WebSearchTool.boundedBody("正常".toResponseBody())).isEqualTo("正常")
    }
}
