package com.dshwatch.ui.screens.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dshwatch.core.AppContainer
import com.dshwatch.data.store.AlarmRecord
import com.dshwatch.domain.agent.*
import com.dshwatch.ui.components.SettingCard
import com.dshwatch.ui.components.SettingRow
import com.dshwatch.ui.components.TextRow
import com.dshwatch.ui.nav.WatchNavigator
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun TaskCenterScreen(container: AppContainer, nav: WatchNavigator) {
    val store = container.conversationStore.tasks
    val book by store.book.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf("") }
    var alarms by remember { mutableStateOf(emptyList<AlarmRecord>()) }
    var expanded by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(8) }
    var budgetOpen by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun action(block: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try { notice = block() }
            catch (e: Exception) { notice = e.message?.take(100) ?: "操作失败，请重试" }
            finally { busy = false }
        }
    }
    LaunchedEffect(store) {
        runCatching { store.load(); alarms = container.alarmStore.pending() }
            .onFailure { notice = "任务记录读取失败，请检查存储" }
    }
    val tasks = book.tasks.sortedBy { if (it.state.active) 0 else if (!it.state.terminal) 1 else 2 }
    SettingCard {
        SettingRow("执行预算", "${book.budget.minutes} 分钟 · ${book.budget.tools} 次工具", if (budgetOpen) "收起" else "调整") {
            budgetOpen = !budgetOpen
        }
        if (budgetOpen) {
            val b = book.budget
            var minutes by remember(b) { mutableStateOf(b.minutes.toString()) }
            var calls by remember(b) { mutableStateOf(b.tools.toString()) }
            var tokens by remember(b) { mutableStateOf(b.tokens.toString()) }
            var cost by remember(b) { mutableStateOf(b.cost.toString()) }
            TextRow("分钟 · 1–1440", minutes, { minutes = it }, keyboardType = KeyboardType.Number)
            TextRow("工具次数 · 1–5000", calls, { calls = it }, keyboardType = KeyboardType.Number)
            TextRow("Token · 0 不限", tokens, { tokens = it }, keyboardType = KeyboardType.Number)
            TextRow("费用 · 0 不限", cost, { cost = it }, keyboardType = KeyboardType.Decimal)
            Text("适用于新建和继续的任务，已用额度累计。费用按渠道单价估算，Token 和费用在每次请求后检查，单次请求可能超出预算。", style = MaterialTheme.typography.bodySmall)
            SettingRow("保存预算") {
                action {
                    val next = runCatching { TaskBudget(minutes.toInt(), calls.toInt(), tokens.toInt(), cost.toDouble()) }.getOrNull()
                    if (next == null) "请检查范围，Token 和费用不能为负" else {
                        store.configure(next)
                        budgetOpen = false
                        "已保存预算"
                    }
                }
            }
        }
        TextRow("新任务", draft, { draft = it }, placeholder = "输入目标，单独建立会话", singleLine = false)
        SettingRow("加入队列", "空闲时按顺序执行，重启后手动继续") {
            action { container.engine.enqueueTask(draft).also { if (it == "已加入队列") draft = "" } }
        }
        if (notice.isNotEmpty()) Text(notice, color = MaterialTheme.colorScheme.primary)
    }
    Text("进行中 ${tasks.count { it.state.active }} · 待处理 ${tasks.count { !it.state.terminal && !it.state.active }} · 已完成 ${tasks.count { it.state == TaskState.DONE }}")
    if (tasks.isEmpty()) Text("开启 Agent 后发送消息，任务进度会显示在这里。")
    tasks.take(count).forEach { t -> key(t.id) {
        SettingCard {
            SettingRow(t.title, "${t.state.label} · ${t.detail}", if (expanded == t.id) "收起" else "详情") {
                expanded = if (expanded == t.id) "" else t.id
            }
            if (t.state.active) SettingRow("暂停") { container.engine.pauseTask(t.id) }
            if (expanded == t.id) {
                val todos by container.todoBoard.state.collectAsStateWithLifecycle()
                var dir by remember { mutableStateOf("") }
                var cloud by remember { mutableStateOf("") }
                LaunchedEffect(t.conversation, t.state) {
                    dir = container.conversationStore.index().firstOrNull { it.id == t.conversation }?.workDir.orEmpty()
                    if (dir.isNotEmpty()) {
                        container.todoBoard.get(dir)
                        cloud = container.cloudRunStore.latest(dir)?.let { "最近云端运行 #${it.runId} · ${it.conclusion.ifBlank { it.status }}" }.orEmpty()
                    }
                }
                Text("${t.model} · ${t.rounds} 轮 · ${t.elapsed / 1000} 秒\n工具 ${t.calls}/${t.budget.tools} · ${t.tokens} Token\n按渠道单价估算 ${"%.4f".format(t.cost)}", style = MaterialTheme.typography.bodySmall)
                val steps = todos[dir].orEmpty()
                if (steps.isNotEmpty()) {
                    Text("会话清单 ${steps.count { it.done }}/${steps.size}")
                    steps.forEach { Text((if (it.done) "✓ " else "○ ") + it.text) }
                }
                if (cloud.isNotEmpty()) Text(cloud)
                SettingRow("查看会话", "切换会话会暂停当前任务") {
                    action { container.engine.open(t.conversation); nav.toChat(); "" }
                }
                if (!t.state.terminal && !t.state.active) {
                    var verified by remember(t.pendingTool) { mutableStateOf(false) }
                    if (t.pendingTool.isNotBlank() && !verified) {
                        SettingRow("已核实操作结果", "${t.pendingTool} 可能已执行，请先检查目标状态再确认。") { verified = true }
                    } else {
                        fun resume(replan: Boolean) = action {
                            container.engine.resumeTask(t.id, replan, verified).also { if (it == "已打开原会话") nav.toChat() }
                        }
                        SettingRow("继续执行") { resume(false) }
                        if (t.state != TaskState.QUEUED) SettingRow("重新规划", "保留已有结果和消耗") { resume(true) }
                    }
                }
                if (!t.state.terminal) {
                    var confirm by remember { mutableStateOf(false) }
                    SettingRow(if (confirm) "确认终止任务" else "终止任务", "保留会话，不能续作") {
                        if (!confirm) confirm = true else action {
                            if (t.state.active) container.engine.stopTask(t.id) else store.abandon(t.id)
                            "已终止"
                        }
                    }
                }
            }
        }
    } }
    if (tasks.size > count) SettingRow("显示更多任务") { count += 8 }
    SettingCard {
        SettingRow("定时提醒 · ${alarms.size}", "点此刷新") { action { alarms = container.alarmStore.pending(); "" } }
        alarms.forEach { SettingRow(it.label, DateFormat.getDateTimeInstance().format(Date(it.triggerAt))) }
    }
}
