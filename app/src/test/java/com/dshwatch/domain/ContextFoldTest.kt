package com.dshwatch.domain

import com.dshwatch.domain.model.ChatTurn
import com.dshwatch.domain.model.ToolCallRecord
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 上下文折叠的行为约定。
 *
 * 三条底线，错了任何一条都会让请求直接 400 或被模型当成没做过：
 *  1. 结构不许变 —— guest(tool_calls) 与 tool 的配对必须完整；
 *  2. `arguments` 不许动 —— 协议要求原样回传；
 *  3. 最近几组不许折 —— 正在做的事被折掉，模型立刻开始瞎猜。
 */
class ContextFoldTest {

    private fun user(text: String) = ChatTurn(role = "user", content = text)

    private fun toolCall(id: String, name: String = "read_file", args: String = """{"path":"a.txt"}""") =
        ChatTurn(
            role = "assistant",
            content = "",
            toolCalls = listOf(ToolCallRecord(id = id, name = name, arguments = args)),
        )

    private fun toolResult(id: String, content: String) =
        ChatTurn(role = "tool", content = content, toolCallId = id)

    /** 造 n 组 [assistant(tool_calls), tool]，每组结果约 bodyChars 个字 */
    private fun rounds(n: Int, bodyChars: Int = 800, tag: String = "r"): List<ChatTurn> {
        val out = ArrayList<ChatTurn>(n * 2)
        repeat(n) { i ->
            out.add(toolCall("$tag$i"))
            out.add(toolResult("$tag$i", "第 $i 次 " + "内容".repeat(bodyChars / 2)))
        }
        return out
    }

    @Test
    fun `没超阈值时一条不动`() {
        val history = listOf(user("你好")) + rounds(3)

        val result = TokenEstimator.foldToBudget(
            systemTokens = 100,
            history = history,
            contextWindow = 100_000,
            maxOutputTokens = 1_000,
            ratio = 0.6f,
        )

        assertThat(result.foldedGroups).isEqualTo(0)
        assertThat(result.turns).isEqualTo(history)
    }

    @Test
    fun `超阈值时折叠早期工具输出并保留头部`() {
        val history = listOf(user("把项目读一遍")) + rounds(12, bodyChars = 2_000)

        val result = TokenEstimator.foldToBudget(
            systemTokens = 500,
            history = history,
            contextWindow = 6_000,
            maxOutputTokens = 1_000,
            ratio = 0.6f,
        )

        assertThat(result.foldedGroups).isGreaterThan(0)
        val foldedTool = result.turns.first { it.toolCallId.isNotBlank() && it.content.contains("已折叠") }
        // 头部还在：模型据此知道"读过这个文件、开头长这样"
        assertThat(foldedTool.content).startsWith("第 0 次")
        assertThat(foldedTool.content.length).isLessThan(400)
    }

    @Test
    fun `折叠后估算真的下降`() {
        // 这条挡的是「按 estimateTurn 算」的老 bug：call.result 不进请求，
        // 用它估算会让 foldedGroups > 0 但数字纹丝不动
        val history = rounds(12, bodyChars = 2_000)
        val before = TokenEstimator.estimateSentTurns(history)

        val result = TokenEstimator.foldToBudget(
            systemTokens = 0,
            history = history,
            contextWindow = 6_000,
            maxOutputTokens = 1_000,
            ratio = 0.6f,
        )

        assertThat(TokenEstimator.estimateSentTurns(result.turns)).isLessThan(before)
        assertThat(result.savedTokens).isGreaterThan(0)
    }

    @Test
    fun `最近几组永远保持完整`() {
        val history = rounds(12, bodyChars = 2_000, tag = "k")

        val result = TokenEstimator.foldToBudget(
            systemTokens = 0,
            history = history,
            contextWindow = 6_000,
            maxOutputTokens = 1_000,
            ratio = 0.6f,
            keepRecentGroups = 4,
        )

        // 最后 4 组 = 最后 4 条 tool 消息，一条都不许被折
        val tail = result.turns.takeLast(8).filter { it.toolCallId.isNotBlank() }
        assertThat(tail).hasSize(4)
        assertThat(tail.none { it.content.contains("已折叠") }).isTrue()
    }

    @Test
    fun `折叠不动结构与参数`() {
        val history = rounds(10, bodyChars = 2_000)

        val result = TokenEstimator.foldToBudget(
            systemTokens = 0,
            history = history,
            contextWindow = 6_000,
            maxOutputTokens = 1_000,
            ratio = 0.6f,
        )

        // 条数不变：协议配对靠它
        assertThat(result.turns).hasSize(history.size)
        // 每组的 assistant 都在原位，arguments 原样
        result.turns.forEachIndexed { i, turn ->
            assertThat(turn.toolCallId).isEqualTo(history[i].toolCallId)
            assertThat(turn.toolCalls.map { it.arguments })
                .isEqualTo(history[i].toolCalls.map { it.arguments })
        }
    }

    @Test
    fun `ratio 为 0 时等于关闭`() {
        val history = rounds(12, bodyChars = 2_000)
        val result = TokenEstimator.foldToBudget(
            systemTokens = 0,
            history = history,
            contextWindow = 6_000,
            maxOutputTokens = 1_000,
            ratio = 0f,
        )
        assertThat(result.foldedGroups).isEqualTo(0)
        assertThat(result.turns).isEqualTo(history)
    }

    @Test
    fun `短结果不值得折`() {
        // 省不下几个字，反而多一行占位符；重复折叠还会把保留的头部吃掉
        val history = rounds(10, bodyChars = 100)
        val result = TokenEstimator.foldToBudget(
            systemTokens = 0,
            history = history,
            contextWindow = 100,
            maxOutputTokens = 50,
            ratio = 0.9f,
        )
        assertThat(result.foldedGroups).isEqualTo(0)
    }

    @Test
    fun `已折叠的不会二次折叠`() {
        val once = TokenEstimator.foldToBudget(
            systemTokens = 0,
            history = rounds(12, bodyChars = 2_000),
            contextWindow = 6_000,
            maxOutputTokens = 1_000,
            ratio = 0.6f,
        ).turns

        val twice = TokenEstimator.foldToBudget(
            systemTokens = 0,
            history = once,
            contextWindow = 6_000,
            maxOutputTokens = 1_000,
            ratio = 0.3f,
        )

        val folded = twice.turns.filter { it.content.contains("已折叠") }
        assertThat(folded).isNotEmpty()
        // 二次折会把「…省略 N 字〕」再截一次，标记会叠加两遍
        folded.forEach { assertThat(it.content.split("已折叠")).hasSize(2) }
    }

    @Test
    fun `窗口比输出上限还小时不折`() {
        val history = rounds(5)
        val result = TokenEstimator.foldToBudget(
            systemTokens = 0,
            history = history,
            contextWindow = 500,
            maxOutputTokens = 1_000,
            ratio = 0.6f,
        )
        assertThat(result.foldedGroups).isEqualTo(0)
    }
}
