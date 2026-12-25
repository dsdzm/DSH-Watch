package com.dshwatch.ui.m3e.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.RevealValue
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwipeToReveal
import androidx.wear.compose.material3.SwipeToRevealDefaults
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.rememberRevealState
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.model.AgentMode
import com.dshwatch.domain.model.Conversation
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eActionSheetDialog
import com.dshwatch.ui.m3e.M3eConfirmDialog
import com.dshwatch.ui.m3e.M3eDialog
import com.dshwatch.ui.m3e.M3eDialogAction
import com.dshwatch.ui.m3e.M3eEdgeButton
import com.dshwatch.ui.m3e.M3eEmptyState
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.M3eSheetAction
import com.dshwatch.ui.m3e.M3eTextAction
import com.dshwatch.ui.m3e.M3eTextActionGroup
import com.dshwatch.ui.m3e.M3eTonalButton
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.screens.sessions.ExportDialog
import com.dshwatch.ui.screens.sessions.ImportDialog
import com.dshwatch.ui.screens.sessions.WorkDirDialog
import com.dshwatch.util.Fmt
import kotlinx.coroutines.launch

/**
 * Wear OS Material 3 Expressive 会话列表页（独立实现）。
 *
 * - 零固定顶栏，右滑即可返回；
 * - 列表项使用官方 `TitleCard` + `SwipeToReveal`（左滑露出「删除」「更多」，长按也能打开全屏操作表）；
 * - 底部贴弧 `EdgeButton` 在正常模式为「新建对话」，多选模式切换为「完成」或「删除所选」。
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
    val listState = rememberM3eListState(key = "m3e:sessions:$filterScene:$filterCardId")
    val jumpToMain = com.dshwatch.ui.m3e.LocalM3eJumpToMain.current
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

    fun startNewSession() {
        scope.launch {
            if (filtered) {
                container.engine.startNew(
                    settings = container.settings.value.copy(agentMode = AgentMode.OFF),
                    scene = filterScene,
                    roleCardId = filterCardId,
                    title = cardTitle,
                )
                nav.pop()
                nav.push(Screen.RoleplayChat)
            } else {
                container.engine.newConversation(container.settings.value)
                nav.toChat()
                jumpToMain()
            }
        }
    }

    val titleText = if (filtered && cardTitle.isNotBlank()) cardTitle else s.sessionsTitle
    val subtitleText = when {
        selecting -> "已选 ${selectedIds.size} / ${conversations.size}"
        conversations.isNotEmpty() -> "${conversations.size} 条对话 · 左滑管理"
        else -> null
    }

    M3eScreenScaffold(
        listState = listState,
        edgeButton = {
            when {
                selecting && selectedIds.isNotEmpty() -> M3eEdgeButton(
                    text = "${s.delete} (${selectedIds.size})",
                    icon = Icons.Outlined.DeleteOutline,
                    danger = true,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { confirmBatchDelete = true },
                )

                selecting -> M3eEdgeButton(
                    text = "完成",
                    icon = Icons.Filled.Done,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = {
                        selecting = false
                        selectedIds.clear()
                    },
                )

                else -> M3eEdgeButton(
                    text = s.newChat,
                    icon = Icons.Filled.Add,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { startNewSession() },
                )
            }
        },
    ) {
        M3eList(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            hasEdgeButton = true,
        ) {
            header(title = titleText, subtitle = subtitleText)

            if (conversations.isNotEmpty()) {
                item(key = "__toolbar__") {
                    if (selecting) {
                        M3eTextActionGroup(
                            actions = listOf(
                                M3eTextAction(
                                    label = if (selectedIds.size == conversations.size) "全不选" else "全选",
                                    icon = Icons.Outlined.SelectAll,
                                    onClick = {
                                        if (selectedIds.size == conversations.size) {
                                            selectedIds.clear()
                                        } else {
                                            selectedIds.clear()
                                            selectedIds.addAll(conversations.map { it.id })
                                        }
                                    },
                                ),
                                M3eTextAction(
                                    label = s.pin,
                                    icon = Icons.Outlined.PushPin,
                                    enabled = selectedIds.isNotEmpty(),
                                    onClick = {
                                        scope.launch {
                                            selectedIds.forEach { id ->
                                                container.conversationStore.setPinned(id, true)
                                            }
                                            selectedIds.clear()
                                            selecting = false
                                            reloadKey++
                                        }
                                    },
                                ),
                            ),
                        )
                    } else {
                        M3eTextActionGroup(
                            actions = listOf(
                                M3eTextAction(
                                    label = "导入 TXT",
                                    icon = Icons.Outlined.Upload,
                                    onClick = { showImport = true },
                                ),
                                M3eTextAction(
                                    label = "多选管理",
                                    icon = Icons.Outlined.Checklist,
                                    onClick = {
                                        selecting = true
                                        selectedIds.clear()
                                    },
                                ),
                            ),
                        )
                    }
                }
            } else {
                item(key = "__empty__") {
                    M3eEmptyState(
                        title = if (filtered) "还没有对话" else s.noSessions,
                        hint = "点击下方按钮新建，或导入一段 TXT 对话",
                        icon = Icons.Outlined.Forum,
                    )
                }
                nativeItem(key = "__import_empty__") { mod, tf ->
                    M3eTonalButton(
                        text = "导入 TXT",
                        icon = Icons.Outlined.Upload,
                        modifier = mod,
                        transformation = tf,
                        onClick = { showImport = true },
                    )
                }
            }

            nativeItems(conversations.size, key = { conversations[it].id }) { index, itemMod, transformation ->
                val conv = conversations[index]
                val isSelected = conv.id in selectedIds
                val onOpen: () -> Unit = {
                    if (selecting) {
                        if (!selectedIds.remove(conv.id)) selectedIds.add(conv.id)
                    } else {
                        scope.launch {
                            container.engine.open(conv.id)
                            if (filtered || (conv.scene.isNotBlank() && conv.scene != Scenes.CODING)) {
                                nav.pop()
                                nav.push(Screen.RoleplayChat)
                            } else {
                                nav.toChat()
                                jumpToMain()
                            }
                        }
                    }
                }

                if (selecting) {
                    SessionTitleCard(
                        conversation = conv,
                        selecting = true,
                        selected = isSelected,
                        modifier = itemMod,
                        transformation = transformation,
                        onClick = onOpen,
                        onLongClick = { menuTarget = conv },
                    )
                } else {
                    val revealState = rememberRevealState(initialValue = RevealValue.Covered)
                    SwipeToReveal(
                        modifier = itemMod.fillMaxWidth(),
                        revealState = revealState,
                        gestureInclusion = SwipeToRevealDefaults.gestureInclusion(revealState),
                        onSwipePrimaryAction = { deleteTarget = conv },
                        primaryAction = {
                            PrimaryActionButton(
                                onClick = {
                                    scope.launch { revealState.animateTo(RevealValue.Covered) }
                                    deleteTarget = conv
                                },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = s.delete,
                                    )
                                },
                                text = { Text(s.delete) },
                                containerColor = W3.colorScheme.errorContainer,
                                contentColor = W3.colorScheme.onErrorContainer,
                            )
                        },
                        secondaryAction = {
                            SecondaryActionButton(
                                onClick = {
                                    scope.launch { revealState.animateTo(RevealValue.Covered) }
                                    menuTarget = conv
                                },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Outlined.MoreHoriz,
                                        contentDescription = "更多操作",
                                    )
                                },
                            )
                        },
                    ) {
                        SessionTitleCard(
                            conversation = conv,
                            selecting = false,
                            selected = false,
                            modifier = Modifier.fillMaxWidth(),
                            transformation = transformation,
                            onClick = onOpen,
                            onLongClick = { menuTarget = conv },
                        )
                    }
                }
            }
        }
    }

    // ---------------- 全屏 M3E 操作表与弹窗 ----------------

    menuTarget?.let { conv ->
        M3eActionSheetDialog(
            title = conv.displayTitle,
            subtitle = "${Fmt.relative(conv.updatedAt)} · ${conv.messageCount} 条",
            onDismiss = { menuTarget = null },
            actions = listOf(
                M3eSheetAction(
                    title = s.renameSession,
                    icon = Icons.Outlined.DriveFileRenameOutline,
                    onClick = {
                        menuTarget = null
                        renameTarget = conv
                    },
                ),
                M3eSheetAction(
                    title = if (conv.pinned) s.unpin else s.pin,
                    icon = Icons.Outlined.PushPin,
                    selected = conv.pinned,
                    onClick = {
                        menuTarget = null
                        scope.launch {
                            container.conversationStore.setPinned(conv.id, !conv.pinned)
                            reloadKey++
                        }
                    },
                ),
                M3eSheetAction(
                    title = "导出对话",
                    icon = Icons.Outlined.IosShare,
                    onClick = {
                        menuTarget = null
                        exportTarget = conv
                    },
                ),
                M3eSheetAction(
                    title = s.sessionWorkDir,
                    icon = Icons.Outlined.FolderOpen,
                    onClick = {
                        menuTarget = null
                        dirTarget = conv
                    },
                ),
                M3eSheetAction(
                    title = "多选",
                    icon = Icons.Outlined.Checklist,
                    onClick = {
                        menuTarget = null
                        selecting = true
                        selectedIds.clear()
                        selectedIds.add(conv.id)
                    },
                ),
                M3eSheetAction(
                    title = s.deleteSession,
                    icon = Icons.Outlined.DeleteOutline,
                    danger = true,
                    onClick = {
                        menuTarget = null
                        deleteTarget = conv
                    },
                ),
            ),
        )
    }

    renameTarget?.let { conv ->
        var value by remember(conv.id) { mutableStateOf(conv.displayTitle) }
        M3eDialog(
            onDismissRequest = { renameTarget = null },
            title = s.renameSession,
            edgeButton = {
                androidx.wear.compose.material3.AlertDialogDefaults.EdgeButton(
                    onClick = { renameTarget = null },
                    colors = androidx.wear.compose.material3.ButtonDefaults.filledTonalButtonColors(),
                ) {
                    Text(
                        text = s.cancel,
                        style = W3.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            },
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
                        if (container.engine.conversation.value?.id == conv.id) {
                            container.engine.open(conv.id)
                        }
                        reloadKey++
                    }
                    renameTarget = null
                }
            },
        )
    }

    deleteTarget?.let { conv ->
        M3eConfirmDialog(
            title = s.deleteSession,
            text = conv.displayTitle,
            onConfirm = {
                scope.launch {
                    val wasCurrent = container.engine.conversation.value?.id == conv.id
                    container.conversationStore.delete(conv.id)
                    if (wasCurrent) {
                        val next = container.conversationStore.index().firstOrNull()
                        if (next != null) {
                            container.engine.open(next.id)
                        } else {
                            container.engine.newConversation(container.settings.value)
                        }
                    }
                    reloadKey++
                }
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        )
    }

    if (confirmBatchDelete) {
        val ids = selectedIds.toList()
        M3eConfirmDialog(
            title = "删除 ${ids.size} 条对话",
            text = "删除后无法恢复。",
            onConfirm = {
                confirmBatchDelete = false
                scope.launch {
                    val currentId = container.engine.conversation.value?.id
                    ids.forEach { id -> container.conversationStore.delete(id) }
                    if (currentId != null && currentId in ids) {
                        val next = container.conversationStore.index().firstOrNull()
                        if (next != null) {
                            container.engine.open(next.id)
                        } else {
                            container.engine.newConversation(container.settings.value)
                        }
                    }
                    selectedIds.clear()
                    selecting = false
                    reloadKey++
                }
            },
            onDismiss = { confirmBatchDelete = false },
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
                    reloadKey++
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
            scene = filterScene,
            cardId = filterCardId,
            onImported = { id, importedScene ->
                showImport = false
                reloadKey++
                scope.launch {
                    container.engine.open(id)
                    if (filtered || (importedScene.isNotBlank() && importedScene != Scenes.CODING)) {
                        nav.pop()
                        nav.push(Screen.RoleplayChat)
                    } else {
                        nav.toChat()
                        jumpToMain()
                    }
                }
            },
            onDismiss = { showImport = false },
        )
    }
}

@Composable
private fun SessionTitleCard(
    conversation: Conversation,
    selecting: Boolean,
    selected: Boolean,
    modifier: Modifier,
    transformation: SurfaceTransformation?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = if (selected) {
        CardDefaults.cardColors(
            containerColor = W3.colorScheme.primaryContainer,
            titleColor = W3.colorScheme.onPrimaryContainer,
            subtitleColor = W3.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
            timeColor = W3.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
        )
    } else {
        CardDefaults.cardColors()
    }

    TitleCard(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.fillMaxWidth(),
        colors = colors,
        transformation = transformation,
        time = {
            Text(
                text = Fmt.relative(conversation.updatedAt),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (selecting) {
                    Icon(
                        imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (selected) W3.colorScheme.onPrimaryContainer else W3.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                } else if (conversation.pinned) {
                    Icon(
                        imageVector = Icons.Outlined.PushPin,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = W3.colorScheme.primary,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = conversation.displayTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        },
        subtitle = {
            Text(
                text = buildString {
                    append("${conversation.messageCount} 条消息")
                    if (conversation.model.isNotBlank()) {
                        append(" · ")
                        append(conversation.model)
                    }
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}
