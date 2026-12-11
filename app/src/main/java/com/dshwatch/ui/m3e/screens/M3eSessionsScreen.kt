package com.dshwatch.ui.m3e.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme as W3
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.model.Conversation
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.ui.components.ContextUsageDialog
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eChip
import com.dshwatch.ui.m3e.M3eConfirmDialog
import com.dshwatch.ui.m3e.M3eDialog
import com.dshwatch.ui.m3e.M3eDialogAction
import com.dshwatch.ui.m3e.M3eDialogRow
import com.dshwatch.ui.m3e.M3eEdgeButton
import com.dshwatch.ui.m3e.M3eEmptyState
import com.dshwatch.ui.m3e.M3eGhostButton
import com.dshwatch.ui.m3e.M3eIconTap
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eScaffold
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.screens.sessions.ExportDialog
import com.dshwatch.ui.screens.sessions.ImportDialog
import com.dshwatch.ui.screens.sessions.WorkDirDialog
import com.dshwatch.util.Fmt
import kotlinx.coroutines.launch

/**
 * M3E 的会话列表页 —— 独立实现。
 *
 * ## 每一行是一张官方 Card，不是"一行文字加个底"
 *
 * 经典页的 `ConversationRow` 是一个 `Row` + `glassSurface` 手绘的圆角背景，
 * 里面再摆标题、副标题和一颗更多按钮。M3E 这版直接是 `Card(onClick = ...)`：
 *
 * - 点击时整块卡片**形变**（`SurfaceTransformation`），这是官方组件的语言
 * - 涟漪、焦点、无障碍语义、表冠悬停高亮全部由组件负责
 * - 卡片本身带 26dp 圆角与容器色，不需要再手绘背景
 *
 * 「更多」那颗按钮仍然必须有 —— 长按在 Wear 上要 500ms，而列表项的长按
 * 又常被系统的滑动手势抢走。所以卡片里嵌一颗 32dp 的 `IconButton`：
 * 它自己吃掉点击事件，不会连带触发卡片的"打开会话"。
 *
 * ## 副行只保留两件事
 *
 * 经典页的副行是「时间 · 条数 · 目录 · token」四段拼接，在 200dp 宽里
 * 会被截成「3 小时前 · 12 条…」。M3E 这版只留**时间 + 条数**：
 * 目录和 token 是点进去之后才关心的，列表上它们只是噪音。
 */
@Composable
fun M3eSessionsScreen(
    container: AppContainer,
    nav: WatchNavigator,
    filterScene: String = "",
    filterCardId: String = "",
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val listState = rememberM3eListState()
    val filtered = filterScene.isNotBlank()

    var conversations by remember { mutableStateOf<List<Conversation>>(emptyList()) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var menuTarget by remember { mutableStateOf<Conversation?>(null) }
    var renameTarget by remember { mutableStateOf<Conversation?>(null) }
    var deleteTarget by remember { mutableStateOf<Conversation?>(null) }
    var dirTarget by remember { mutableStateOf<Conversation?>(null) }
    var exportTarget by remember { mutableStateOf<Conversation?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var cardTitle by remember { mutableStateOf("") }
    /*
     * 多选。
     *
     * 入口放在会话菜单里，而不是顶栏再挂一颗图标：顶栏现在是「返回 + 新建」，
     * 加第三颗会把标题挤成两三个字。和经典页一样，多选是低频动作，
     * 不值得常驻。
     */
    var selecting by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<String>() }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    LaunchedEffect(reloadKey, filterScene, filterCardId) {
        conversations = if (filtered) {
            container.conversationStore.listFor(filterScene, filterCardId)
        } else {
            container.conversationStore.index()
        }
        if (filtered && cardTitle.isBlank()) {
            cardTitle = runCatching { container.roleCardStore.load(filterCardId)?.displayName }
                .getOrNull().orEmpty()
        }
    }

    /*
     * 空态的主操作走 `EdgeButton`（官方 CTA 形态）。
     *
     * 顶栏那颗 + 也在，但空屏上用户的处境是「什么都没有，从哪开始」——
     * 底边那颗沿圆屏弧线展开的按钮，是这一屏唯一该被一眼看到的东西。
     * 有会话之后它就撤掉，不和列表抢底部空间。
     *
     * lambda 必须先落到带 `@Composable` 的局部类型：直接写
     * `if (...) { { ... } } else null` 会被推断成普通 `() -> Unit`，
     * 编译器随后报「不能在非 composable 上下文调用」（养鱼页踩过同一个坑）。
     */
    val emptyCta: (@Composable () -> Unit)? = if (!filtered && conversations.isEmpty()) {
        {
            M3eEdgeButton(
                text = s.newChat,
                icon = Icons.Filled.Add,
                onClick = {
                    scope.launch {
                        container.engine.newConversation(container.settings.value)
                        nav.toChat()
                    }
                },
            )
        }
    } else {
        null
    }

    M3eScaffold(
        title = if (filtered && cardTitle.isNotBlank()) cardTitle else s.sessionsTitle,
        onBack = { nav.pop() },
        // 列表自己带横向内边距（TransformingLazyColumn 的 6dp），骨架不再叠加
        horizontalInset = 0.dp,
        listState = listState,
        edgeButton = emptyCta,
        actions = {
            if (selecting) {
                M3eIconTap(icon = Icons.Filled.Done, contentDescription = "完成", onClick = {
                    selecting = false
                    selectedIds.clear()
                })
            } else {
                M3eIconTap(icon = Icons.Filled.Add, contentDescription = s.newChat, onClick = {
                    scope.launch {
                        if (filtered) {
                            container.engine.startNew(
                                settings = container.settings.value.copy(
                                    agentMode = com.dshwatch.domain.model.AgentMode.OFF,
                                ),
                                scene = filterScene,
                                roleCardId = filterCardId,
                                title = cardTitle,
                            )
                            nav.pop()
                            nav.push(Screen.RoleplayChat)
                        } else {
                            container.engine.newConversation(container.settings.value)
                            nav.toChat()
                        }
                    }
                })
            }
        },
    ) {
        M3eList(state = listState, modifier = Modifier.weight(1f)) {
            if (conversations.isEmpty()) {
                item(key = "__empty__") {
                    M3eEmptyState(
                        title = if (filtered) "还没有对话" else s.noSessions,
                        hint = "发第一条消息，或者从下面导入一段 TXT",
                    )
                }
            }

            /*
             * 选择条放列表**第一项**，不做底部浮层。
             *
             * 手表上一屏只露三四条，浮层会盖住最后两条；而列表第一项是
             * 「滚到顶就能看见」的位置，选中之后用户本来就要往上翻。
             * 这也是经典页的选择条位置 —— 两套界面在同一个功能上不该有两种肌肉记忆。
             */
            if (selecting && conversations.isNotEmpty()) {
                item(key = "__select_bar__") {
                    SelectionBar(
                        count = selectedIds.size,
                        total = conversations.size,
                        onSelectAll = {
                            if (selectedIds.size == conversations.size) {
                                selectedIds.clear()
                            } else {
                                selectedIds.clear()
                                selectedIds.addAll(conversations.map { it.id })
                            }
                        },
                        onPin = {
                            scope.launch {
                                selectedIds.forEach { id -> container.conversationStore.setPinned(id, true) }
                                selectedIds.clear()
                                selecting = false
                                reloadKey++
                            }
                        },
                        onDelete = { confirmBatchDelete = true },
                    )
                }
            }

            items(conversations.size, key = { conversations[it].id }) { index ->
                val conv = conversations[index]
                SessionCard(
                    conversation = conv,
                    selecting = selecting,
                    selected = conv.id in selectedIds,
                    onClick = {
                        if (selecting) {
                            if (!selectedIds.remove(conv.id)) selectedIds.add(conv.id)
                        } else {
                            scope.launch {
                                container.engine.open(conv.id)
                                // 打开之后去哪由会话自己的场景决定，不看「从哪进来」：
                                // 全局列表里点开一个酒馆会话，跳到编程对话页会没有角色名、
                                // 也没有记忆入口，看起来像内容丢了。
                                if (filtered ||
                                    (conv.scene.isNotBlank() && conv.scene != Scenes.CODING)
                                ) {
                                    nav.pop()
                                    nav.push(Screen.RoleplayChat)
                                } else {
                                    nav.toChat()
                                }
                            }
                        }
                    },
                    onMore = { menuTarget = conv },
                )
            }

            item(key = "__import__") {
                M3eGhostButton(
                    text = "导入 TXT",
                    icon = Icons.Outlined.Upload,
                    onClick = { showImport = true },
                )
            }

            item(key = "__tail__") { Spacer(Modifier.height(6.dp)) }
        }
    }

    menuTarget?.let { conv ->
        M3eDialog(
            onDismissRequest = { menuTarget = null },
            title = conv.displayTitle,
            content = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                M3eDialogRow(s.renameSession) {
                    menuTarget = null
                    renameTarget = conv
                }
                M3eDialogRow("导出对话") {
                    menuTarget = null
                    exportTarget = conv
                }
                M3eDialogRow(s.sessionWorkDir) {
                    menuTarget = null
                    dirTarget = conv
                }
                M3eDialogRow("多选") {
                    menuTarget = null
                    selecting = true
                    selectedIds.clear()
                    selectedIds.add(conv.id)
                }
                M3eDialogRow(if (conv.pinned) s.unpin else s.pin) {
                    menuTarget = null
                    scope.launch {
                        container.conversationStore.setPinned(conv.id, !conv.pinned)
                        reloadKey++
                    }
                }
                M3eDialogRow(s.deleteSession) {
                    menuTarget = null
                    deleteTarget = conv
                }
            }
            },
            buttons = {
                M3eDialogAction(s.cancel, primary = false) { menuTarget = null }
            },
        )
    }

    renameTarget?.let { conv ->
        var value by remember(conv.id) { mutableStateOf(conv.displayTitle) }
        M3eDialog(
            onDismissRequest = { renameTarget = null },
            title = s.renameSession,
            /*
             * 表上唯一的文本输入在这一处。
             *
             * 用 `OutlinedTextField` 而不是继续自绘输入行：系统键盘弹出后
             * 输入框会被顶到圆心以上，官方 TextField 自己带光标可见性处理，
             * 自绘的不会 —— 光标跑到可视区外时用户完全不知道自己在打什么。
             */
            content = {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = W3.typography.bodySmall,
                )
            },
            buttons = {
                M3eDialogAction(s.save, primary = true) {
                    val title = value.trim().ifBlank { "新对话" }
                    scope.launch {
                        container.conversationStore.rename(conv.id, title)
                        container.engine.refreshConversation()
                        reloadKey++
                    }
                    renameTarget = null
                }
                M3eDialogAction(s.cancel, primary = false) { renameTarget = null }
            },
        )
    }

    dirTarget?.let { conv ->
        WorkDirDialog(
            container = container,
            conversation = conv,
            onPicked = { newDir ->
                scope.launch {
                    container.conversationStore.updateMeta(conv.id) { it.copy(workDir = newDir) }
                    container.engine.refreshConversation()
                    conversations = container.conversationStore.index()
                }
                dirTarget = null
            },
            onDismiss = { dirTarget = null },
        )
    }

    exportTarget?.let { conv ->
        ExportDialog(
            container = container,
            conversation = conv,
            onDismiss = { exportTarget = null },
        )
    }

    if (showImport) {
        ImportDialog(
            container = container,
            scene = if (filtered) filterScene else Scenes.CODING,
            cardId = if (filtered) filterCardId else "",
            onImported = { id, scene ->
                showImport = false
                reloadKey++
                scope.launch {
                    container.engine.open(id)
                    if (filtered || scene != Scenes.CODING) {
                        nav.pop()
                        nav.push(Screen.RoleplayChat)
                    } else {
                        nav.toChat()
                    }
                }
            },
            onDismiss = { showImport = false },
        )
    }

    deleteTarget?.let { conv ->
        M3eConfirmDialog(
            title = s.deleteSession,
            text = s.deleteSessionConfirm,
            onConfirm = {
                scope.launch {
                    container.engine.deleteConversation(conv.id)
                    conversations = container.conversationStore.index()
                }
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        )
    }

    if (confirmBatchDelete) {
        M3eConfirmDialog(
            title = "删除 ${selectedIds.size} 条对话",
            text = "删掉之后找不回来。消息、用量记录都会一起没有。",
            onConfirm = {
                scope.launch {
                    val ids = selectedIds.toList()
                    selectedIds.clear()
                    selecting = false
                    confirmBatchDelete = false
                    // 逐条删而不是批量接口：存储层本来就是一条一个文件，
                    // 「批量」只是界面上的概念，这里没有第二个真值来源要对齐
                    ids.forEach { id -> container.engine.deleteConversation(id) }
                    reloadKey++
                }
            },
            onDismiss = { confirmBatchDelete = false },
        )
    }
}

/**
 * 多选状态下的操作条。
 *
 * 三个动作各占一颗 chip：全选 / 置顶 / 删除。不放「取消置顶」——
 * 置顶本来就是低频管理动作，再分出一个反向操作，三个按钮会变成四个，
 * 在 200dp 宽里必然换行。
 */
@Composable
private fun SelectionBar(
    count: Int,
    total: Int,
    onSelectAll: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(26.dp))
            .background(W3.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (count == 0) "选几条要一起处理的" else "已选 $count / $total",
            style = W3.typography.labelSmall,
            color = W3.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            M3eChip(
                text = if (count == total && total > 0) "清空" else "全选",
                onClick = onSelectAll,
            )
            M3eChip(text = "置顶", selected = count > 0, onClick = { if (count > 0) onPin() })
            M3eChip(text = "删除", selected = count > 0, onClick = { if (count > 0) onDelete() })
        }
    }
}

/**
 * 一条会话。
 *
 * 结构：卡片 → Row(内容列 + 更多按钮)。
 * 内容列两行：标题（带置顶星标）、副行（相对时间 · 条数）。
 */
@Composable
private fun SessionCard(
    conversation: Conversation,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val s = LocalStrings.current
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        // 选中时整块换底色，比只在左边画个勾更醒目 —— 圆屏上扫一眼就能看出选了几条
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = W3.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = if (selecting) 6.dp else 12.dp,
            end = 2.dp,
            top = 7.dp,
            bottom = 7.dp,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                Icon(
                    imageVector = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (selected) W3.colorScheme.primary else W3.colorScheme.outline,
                )
                Spacer(Modifier.width(6.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (conversation.pinned) {
                        Text(
                            text = "★",
                            style = W3.typography.labelSmall,
                            color = W3.colorScheme.primary,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = conversation.displayTitle,
                        style = W3.typography.bodyMedium,
                        color = if (selected) W3.colorScheme.onPrimaryContainer else W3.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = Fmt.relative(conversation.updatedAt) +
                        " · " + conversation.messageCount + " " + s.messagesCount,
                    style = W3.typography.labelSmall,
                    color = if (selected) {
                        W3.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    } else {
                        W3.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            /*
             * 更多按钮不用 M3eIconTap（44dp 命中区）：卡片内容高只有 56dp 左右，
             * 44dp 的方形命中区会把卡片撑高，还会把标题挤到左边一小条。
             * 32dp 是「能点中、又不撑高」的折中，图标仍是 20dp。
             *
             * 选择模式下整行就是「选中 / 取消」，⋯ 一并收起来 —— 留着它等于多一个
             * 「点了会跳菜单」的误触区。
             */
            if (!selecting) {
                Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    IconButton(onClick = onMore, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = s.more,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
