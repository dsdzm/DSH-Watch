package com.dshwatch.domain

import com.dshwatch.domain.model.ChatMessage
import com.dshwatch.domain.model.MessageStatus
import com.dshwatch.domain.model.Role
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 导出摘要与长文本导出。
 *
 * 摘要以前是「先把整段文本解析回 Turn 再统计」，长对话上等于白读一遍；
 * 现在随导出一起算。这里守住它报的数与实际导出的内容一致。
 */
class ChatTranscriptExportTest {

    private fun msg(role: Role, text: String, status: MessageStatus = MessageStatus.DONE) =
        ChatMessage(id = "id-" + text.take(4) + role.name, role = role, content = text, status = status)

    @Test
    fun `summary counts turns messages and characters`() {
        val out = ChatTranscript.export(
            listOf(
                msg(Role.USER, "你好"),
                msg(Role.ASSISTANT, "在。"),
            )
        )
        assertThat(out.text).isEqualTo(ChatTranscript.encode(listOf(msg(Role.USER, "你好"), msg(Role.ASSISTANT, "在。"))))
        assertThat(out.summary).isEqualTo("1 轮 · 2 条 · 4 字")
    }

    @Test
    fun `summary counts every merged step as a message`() {
        val out = ChatTranscript.export(
            listOf(
                msg(Role.USER, "跑一下"),
                msg(Role.ASSISTANT, "第一步"),
                msg(Role.ASSISTANT, "第二步"),
            )
        )
        // 两条助手消息合并成一段渲染，但条数仍是 3；合并处多两个换行
        assertThat(out.summary).isEqualTo("1 轮 · 3 条 · 11 字")
    }

    @Test
    fun `failed and streaming shells are not counted`() {
        val out = ChatTranscript.export(
            listOf(
                msg(Role.USER, "问"),
                msg(Role.ASSISTANT, "断在半截", MessageStatus.ERROR),
                msg(Role.ASSISTANT, "还在生成", MessageStatus.STREAMING),
                msg(Role.ASSISTANT, "答"),
            )
        )
        assertThat(out.summary).isEqualTo("1 轮 · 2 条 · 2 字")
        assertThat(out.text).doesNotContain("断在半截")
        assertThat(out.text).doesNotContain("还在生成")
    }

    @Test
    fun `long conversation exports its very first and last message`() {
        val messages = buildList {
            for (i in 1..600) {
                add(msg(if (i % 2 == 1) Role.USER else Role.ASSISTANT, "第 $i 条"))
            }
        }
        val out = ChatTranscript.export(messages)
        assertThat(out.text).contains("第 1 条")
        assertThat(out.text).contains("第 600 条")
        assertThat(out.summary).startsWith("300 轮 · 600 条")
    }
}
