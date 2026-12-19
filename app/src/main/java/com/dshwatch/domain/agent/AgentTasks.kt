package com.dshwatch.domain.agent

import com.dshwatch.data.usage.UsageRepository
import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.TokenUsage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class TaskBudget(
    val minutes: Int = 30,
    val tools: Int = 100,
    val tokens: Int = 0,
    val cost: Double = 0.0,
) {
    init {
        require(minutes in 1..1440 && tools in 1..5000 && tokens >= 0 && cost.isFinite() && cost >= 0)
    }
}

@Serializable
enum class TaskState(val label: String) {
    QUEUED("排队中"), RUNNING("执行中"), APPROVAL("等待授权"), INPUT("等待回答"), PAUSED("已暂停"),
    INTERRUPTED("执行中断"), BUDGET("达到预算"), FAILED("失败"), DONE("已完成"), ABANDONED("已终止");

    val active get() = this == RUNNING || this == APPROVAL || this == INPUT
    val terminal get() = this == DONE || this == ABANDONED
}

/** 一个任务绑定原始用户消息。工具参数和输出只保留在会话里。 */
@Serializable
data class AgentTask(
    val id: String,
    val conversation: String,
    val title: String,
    val provider: String,
    val model: String,
    val budget: TaskBudget,
    val state: TaskState = TaskState.RUNNING,
    val detail: String = "准备模型请求",
    val rounds: Int = 0,
    val calls: Int = 0,
    val tokens: Long = 0,
    val cost: Double = 0.0,
    val elapsed: Long = 0,
    val pendingTool: String = "",
    val updated: Long = System.currentTimeMillis(),
) {
    fun limit(provider: Provider, beforeTool: Boolean = false): String? = when {
        elapsed >= budget.minutes * 60_000L -> "执行时间已用完"
        beforeTool && calls >= budget.tools -> "工具次数已用完"
        budget.tokens > 0 && tokens >= budget.tokens -> "Token 预算已用完"
        budget.cost > 0 && !(provider.priceInPerMillion > 0 && provider.priceOutPerMillion > 0 &&
            provider.priceInPerMillion.isFinite() && provider.priceOutPerMillion.isFinite()) -> "请先配置渠道输入和输出单价"
        budget.cost > 0 && cost >= budget.cost -> "费用预算已用完"
        else -> null
    }

    fun charge(usage: TokenUsage, provider: Provider): AgentTask {
        val amount = UsageRepository.costOf(usage, provider.priceInPerMillion, provider.priceOutPerMillion)
        return copy(tokens = tokens + usage.prompt.coerceAtLeast(0) + usage.completion.coerceAtLeast(0),
            cost = cost + (amount.takeIf { it.isFinite() && it > 0 } ?: 0.0))
    }
}

@Serializable
data class TaskBook(val budget: TaskBudget = TaskBudget(), val tasks: List<AgentTask> = emptyList())

/** 原子替换，写入成功后才发布状态。进程被回收时不自动重放未确认的操作。 */
class TaskStore(private val file: File, private val json: Json, private val io: CoroutineDispatcher) {
    private val mutex = Mutex()
    private val data = MutableStateFlow(TaskBook())
    val book = data.asStateFlow()
    private var loaded = false

    private suspend fun change(edit: (TaskBook) -> TaskBook) = withContext(io) {
        mutex.withLock {
            val old = if (loaded || !file.exists()) data.value else json.decodeFromString(TaskBook.serializer(), file.readText())
            val current = if (loaded) old else old.copy(tasks = old.tasks.map {
                if (it.state.active) it.copy(state = TaskState.INTERRUPTED, detail = "进程中断，请检查最近的操作") else it
            })
            val next = edit(current)
            if (next != old) {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(json.encodeToString(TaskBook.serializer(), next))
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
            data.value = next
            loaded = true
            next
        }
    }

    suspend fun load() = change { it }
    suspend fun configure(budget: TaskBudget) = change { it.copy(budget = budget) }
    suspend fun removeConversation(id: String) = change { book -> book.copy(tasks = book.tasks.filterNot { it.conversation == id }) }
    suspend fun clear() = change { TaskBook() }
    suspend fun abandon(id: String) = change { book -> book.copy(tasks = book.tasks.map {
        if (it.id == id && !it.state.active && !it.state.terminal) it.copy(state = TaskState.ABANDONED, detail = "用户终止") else it
    }) }

    suspend fun save(task: AgentTask) = change { book ->
        val all = listOf(task) + book.tasks.filterNot { it.id == task.id }
        var completed = 0
        book.copy(tasks = all.filter { !it.state.terminal || ++completed <= 60 })
    }
}

class BudgetReached(val reason: String) : Exception(reason)

class TaskRun(private val store: TaskStore, initial: AgentTask, private val provider: Provider) {
    private var tick = System.nanoTime()
    var task = initial
        private set

    suspend fun record(next: AgentTask) {
        val now = System.nanoTime()
        val delta = if (task.state == TaskState.APPROVAL || task.state == TaskState.INPUT) 0L else (now - tick) / 1_000_000
        tick = now
        task = next.copy(elapsed = task.elapsed + delta, updated = System.currentTimeMillis())
        store.save(task)
    }

    fun checkBudget(beforeTool: Boolean = false) {
        task.limit(provider, beforeTool)?.let { throw BudgetReached(it) }
    }

    suspend fun status(state: TaskState, detail: String) = record(task.copy(state = state, detail = detail))
}

internal suspend fun <T : Any> TaskRun?.timed(block: suspend () -> T): T {
    if (this == null || task.state == TaskState.INPUT) return block()
    val remaining = task.budget.minutes * 60_000L - task.elapsed
    return kotlinx.coroutines.withTimeoutOrNull(remaining) { block() } ?: throw BudgetReached("执行时间已用完")
}
