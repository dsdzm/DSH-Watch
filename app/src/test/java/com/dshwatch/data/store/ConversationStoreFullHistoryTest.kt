package com.dshwatch.data.store

import com.dshwatch.domain.ChatTranscript
import com.dshwatch.domain.model.ChatMessage
import com.dshwatch.domain.model.MessageStatus
import com.dshwatch.domain.model.Role
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 长会话的完整落盘与导出。
 *
 * 旧实现保存时 `takeLast(400)`，导出的又是从盘上重新读的那份 ——
 * 于是超过 400 条的会话，导出永远缺开头，用户还以为是自己看错了。
 * 这里守住「存多少、读回多少、导多少」。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationStoreFullHistoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store() = ConversationStore(
        dir = tmp.newFolder("convs"),
        json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
        io = UnconfinedTestDispatcher(),
    )

    private fun message(i: Int, role: Role): ChatMessage = ChatMessage(
        id = "m-$i",
        role = role,
        content = "第 $i 条消息",
        createdAt = 1_000L + i,
        status = MessageStatus.DONE,
    )

    private fun longConversation(turns: Int): StoredConversation {
        val conv = ConversationStore.newConversation(
            providerId = "p",
            model = "m",
            presetId = "vibe_coding",
        )
        val messages = ArrayList<ChatMessage>(turns)
        for (i in 1..turns) {
            messages += message(i, if (i % 2 == 1) Role.USER else Role.ASSISTANT)
        }
        return StoredConversation(meta = conv, messages = messages)
    }

    @Test
    fun `save keeps every message beyond the old 400 limit`() = runTest {
        val s = store()
        val src = longConversation(600)
        s.save(src)

        val loaded = s.load(src.meta.id)
        assertThat(loaded).isNotNull()
        assertThat(loaded!!.messages).hasSize(600)
        assertThat(loaded.messages.first().content).isEqualTo("第 1 条消息")
        assertThat(loaded.messages.last().content).isEqualTo("第 600 条消息")
        assertThat(loaded.meta.messageCount).isEqualTo(600)

        val meta = s.index().single()
        assertThat(meta.messageCount).isEqualTo(600)
    }

    @Test
    fun `export after reload starts from the very first message`() = runTest {
        val s = store()
        val src = longConversation(600)
        s.save(src)

        val text = ChatTranscript.export(s.load(src.meta.id)!!.messages).text
        assertThat(text).contains("第 1 条消息")
        assertThat(text).contains("第 600 条消息")
        assertThat(text.indexOf("第 1 条消息")).isLessThan(text.indexOf("第 600 条消息"))
    }

    @Test
    fun `rename and updateMeta do not shrink stored history`() = runTest {
        val s = store()
        val src = longConversation(520)
        s.save(src)

        s.rename(src.meta.id, "改名后的会话")
        s.updateMeta(src.meta.id) { it.copy(workDir = "progress/abc") }

        val loaded = s.load(src.meta.id)!!
        assertThat(loaded.messages).hasSize(520)
        assertThat(loaded.meta.title).isEqualTo("改名后的会话")
        assertThat(loaded.meta.workDir).isEqualTo("progress/abc")
        assertThat(loaded.meta.messageCount).isEqualTo(520)
    }

    @Test
    fun `resaving keeps the latest full list`() = runTest {
        val s = store()
        val src = longConversation(500)
        s.save(src)

        val more = src.messages + message(501, Role.USER)
        s.save(StoredConversation(meta = src.meta, messages = more))

        val loaded = s.load(src.meta.id)!!
        assertThat(loaded.messages).hasSize(501)
        assertThat(loaded.messages.last().id).isEqualTo("m-501")
    }
}
