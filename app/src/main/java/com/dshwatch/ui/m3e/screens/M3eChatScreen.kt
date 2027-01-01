package com.dshwatch.ui.m3e.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.SurfaceTransformation
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.Choices
import com.dshwatch.domain.LiveDelta
import com.dshwatch.domain.Panels
import com.dshwatch.domain.model.AgentMode
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.ChatMessage
import com.dshwatch.domain.model.MessageStatus
import com.dshwatch.domain.model.Role
import com.dshwatch.domain.model.ToolStatus
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.ui.components.AgentModeDialog
import com.dshwatch.ui.components.AskUserDialog
import com.dshwatch.ui.components.ChoiceButtons
import com.dshwatch.ui.components.PanelCard
import com.dshwatch.ui.components.ShareResult
import com.dshwatch.ui.components.shareFile
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eActionSheetDialog
import com.dshwatch.ui.m3e.M3eConfirmDialog
import com.dshwatch.ui.m3e.M3eDialog
import com.dshwatch.ui.m3e.M3eDialogAction
import com.dshwatch.ui.m3e.M3eEdgeButton
import com.dshwatch.ui.m3e.M3eEmptyState
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eReportTimeStatus
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.M3eSheetAction
import com.dshwatch.ui.m3e.M3eStaticSurface
import com.dshwatch.ui.m3e.M3eTextAction
import com.dshwatch.ui.m3e.M3eTextActionGroup
import com.dshwatch.ui.m3e.M3eTonalButton
import com.dshwatch.ui.m3e.M3eWearTokens
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.markdown.MarkdownText
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.screens.chat.AgentWorkBlock
import com.dshwatch.ui.screens.chat.artifactSizeOf
import com.dshwatch.ui.screens.chat.assistantBodyOf
import com.dshwatch.ui.screens.chat.groupMessages
import com.dshwatch.ui.screens.chat.openScreen
import com.dshwatch.ui.screens.chat.rememberTokensPerSecond
import com.dshwatch.util.Fmt
import com.dshwatch.util.findActivity
import kotlinx.coroutines.launch

/**
 * Wear OS Material 3 Expressive 对话主屏（全新规范实现，零旧布局残留）。
 *
 * ## 核心结构与操作逻辑
 * - **无固定顶栏**：全屏留给对话消息流；流式速率直接上报给全局弧形 `TimeText`；
 * - **主操作贴底弧 (`EdgeButton`)**：闲置为「输入」、生成中平滑切换为红色「停止」、无供应商为「添加供应商」；
 * - **导航零图标栏**：在顶层三屏工作区中，向右滑直达「控制中枢 & 最近会话」、向左滑直达「系统设置」；
 * - **清爽阅读 + 全屏操作表**：仅点击消息右上角「…」呼出操作表。
 */
@Composable
fun M3eChatScreen(
    container: AppContainer,
    settings: AppSettings,
    nav: WatchNavigator,
) {
    val s = LocalStrings.current
    val engine = container.engine
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activityView = LocalView.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    val conversation by engine.conversation.collectAsStateWithLifecycle()
    val messages by engine.messages.collectAsStateWithLifecycle()
    val live by engine.live.collectAsStateWithLifecycle()
    val streaming by engine.streaming.collectAsStateWithLifecycle()
    val banner by engine.banner.collectAsStateWithLifecycle()
    val pendingQuestion by engine.question.collectAsStateWithLifecycle()
    val tps = rememberTokensPerSecond(engine, streaming)

    val chatScrollKey = "m3e:chat:${conversation?.id.orEmpty()}"
    val hasSavedScroll = remember(chatScrollKey) { com.dshwatch.ui.wear.ScrollMemory.hasItem(chatScrollKey) }
    val listState = rememberM3eListState(key = chatScrollKey)

    val provider = settings.activeProvider
    val codingScene = Scenes.usesAgent(settings.useScene)
    val activeModelName = remember(provider, conversation?.model) {
        val m = conversation?.model?.ifBlank { provider?.defaultModel.orEmpty() }.orEmpty()
        m.ifBlank { provider?.name.orEmpty() }
    }

    var showModelPicker by remember { mutableStateOf(false) }
    var showAgentDialog by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<MessageActionTarget?>(null) }
    var pendingDelete by remember { mutableStateOf<ChatMessage?>(null) }
    var editing by remember { mutableStateOf<ChatMessage?>(null) }

    val turns = remember(messages) { groupMessages(messages) }

    // 流式生成状态直接汇报给全局弧顶 TimeText，不抢占表盘阅读区
    M3eReportTimeStatus(
        status = if (streaming) {
            if (tps > 0) "$tps t/s" else s.generating
        } else {
            null
        },
    )

    // 首次进入自动打开最近会话
    LaunchedEffect(Unit) {
        if (engine.conversation.value == null) {
            container.conversationStore.index().firstOrNull()?.let { engine.open(it.id) }
        }
    }

    // 接通 Agent UI 动作回调
    DisposableEffect(Unit) {
        container.uiActions.previewFile = { path -> nav.push(Screen.WorkspacePreview(path)) }
        container.uiActions.openScreen = { key -> openScreen(nav, key) }
        container.uiActions.minimize = { context.findActivity()?.moveTaskToBack(true) }
        onDispose {
            container.uiActions.previewFile = null
            container.uiActions.openScreen = null
            container.uiActions.minimize = null
        }
    }

    LaunchedEffect(streaming, settings.keepScreenOn) {
        activityView.keepScreenOn = streaming && settings.keepScreenOn
    }

    var landedAtTail by remember(conversation?.id) { mutableStateOf(hasSavedScroll) }
    val lastUserId = messages.lastOrNull { it.role == Role.USER }?.id
    var seenUserId by remember(conversation?.id) {
        mutableStateOf(com.dshwatch.ui.wear.ScrollMemory.markerOf(chatScrollKey) ?: lastUserId)
    }
    LaunchedEffect(conversation?.id, turns.size, lastUserId) {
        if (turns.isEmpty()) return@LaunchedEffect
        val newUserMessage = seenUserId != lastUserId
        seenUserId = lastUserId
        if (lastUserId != null) com.dshwatch.ui.wear.ScrollMemory.putMarker(chatScrollKey, lastUserId)
        val tailVisible = listState.layoutInfo.visibleItems.any { it.index == listState.layoutInfo.totalItemsCount - 1 }
        if (!landedAtTail || newUserMessage || (!streaming && settings.autoScroll && tailVisible && !listState.isScrollInProgress)) {
            listState.requestScrollToItem(turns.size + 1)
            landedAtTail = true
        }
    }

    val hasArtifact = remember(messages) {
        messages.any { msg -> msg.toolCalls.any { it.name == "build_project" && it.status == ToolStatus.SUCCESS } }
    }

    M3eScreenScaffold(
        listState = listState,
        edgeButton = {
            when {
                provider == null -> M3eEdgeButton(
                    text = s.addProvider,
                    icon = Icons.Filled.Add,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { nav.push(Screen.Providers) },
                )

                streaming -> M3eEdgeButton(
                    text = s.stop,
                    icon = Icons.Filled.Stop,
                    danger = true,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { engine.stop() },
                )

                else -> M3eEdgeButton(
                    text = s.inputHint,
                    icon = Icons.Outlined.Keyboard,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { nav.push(Screen.Input()) },
                )
            }
        },
    ) {
        if (provider == null) {
            M3eList(state = listState, modifier = Modifier.fillMaxSize(), hasEdgeButton = true) {
                header(title = s.appName, subtitle = "Material 3 Expressive")
                item(key = "__no_provider__") {
                    M3eEmptyState(
                        title = "还没有配置供应商",
                        hint = "点击下方按钮添加供应商，或向左滑进入设置",
                        icon = Icons.Outlined.SmartToy,
                    )
                }
            }
            return@M3eScreenScaffold
        }

        if (messages.isEmpty()) {
            M3eList(state = listState, modifier = Modifier.fillMaxSize(), hasEdgeButton = true) {
                header(
                    title = if (codingScene) s.chatEmptyTitle else s.roleplayEmptyTitle,
                    subtitle = activeModelName.ifBlank { null },
                )
                banner?.let { b ->
                    item(key = "__empty_banner__") {
                        M3eBannerCard(text = b.text, onDismiss = { engine.dismissBanner() })
                    }
                }
                item(key = "__welcome_controls__") {
                    M3eTextActionGroup(
                        actions = buildList {
                            add(
                                M3eTextAction(
                                    label = activeModelName.take(10).ifBlank { s.switchModel },
                                    icon = Icons.Outlined.Tune,
                                    primary = true,
                                    onClick = { showModelPicker = true },
                                ),
                            )
                            if (codingScene) {
                                add(
                                    M3eTextAction(
                                        label = settings.agentMode.label,
                                        icon = Icons.Outlined.AutoAwesome,
                                        primary = settings.agentMode != AgentMode.OFF,
                                        onClick = { showAgentDialog = true },
                                    ),
                                )
                            }
                        },
                    )
                }
                if (settings.biliEnabled && codingScene) {
                    nativeItem(key = "__bili__") { mod, tf ->
                        M3eTonalButton(
                            text = "刷一轮 B站",
                            subtitle = "按关注关键词挑好片写日报",
                            icon = Icons.Outlined.Videocam,
                            modifier = mod,
                            transformation = tf,
                            onClick = {
                                engine.send(
                                    "刷一轮 B站：按我关注的关键词挑几条真正值得看的，读字幕判断，" +
                                        "把挑中的写进今天的日报",
                                )
                            },
                        )
                    }
                }
                item(key = "__gesture_hint__") {
                    M3eStaticSurface {
                        Text(
                            text = "右滑中枢切换会话 · 左滑直达设置",
                            style = W3.typography.labelSmall,
                            color = W3.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }
            return@M3eScreenScaffold
        }

        M3eList(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            hasEdgeButton = true,
            transform = false,
        ) {
            // 列表首项：滚走式会话头 + 模型/Agent 快捷组（阅读最新消息时不占固定高度）
            item(key = "__info__") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ListHeader(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = conversation?.displayTitle ?: s.appName,
                            style = W3.typography.titleSmall,
                            color = W3.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    M3eTextActionGroup(
                        actions = buildList {
                            add(
                                M3eTextAction(
                                    label = activeModelName.take(10).ifBlank { s.switchModel },
                                    icon = Icons.Outlined.Tune,
                                    primary = true,
                                    onClick = { showModelPicker = true },
                                ),
                            )
                            if (codingScene) {
                                add(
                                    M3eTextAction(
                                        label = settings.agentMode.label,
                                        icon = Icons.Outlined.AutoAwesome,
                                        primary = settings.agentMode != AgentMode.OFF,
                                        onClick = { showAgentDialog = true },
                                    ),
                                )
                            }
                        },
                    )
                    if (hasArtifact) {
                        M3eTonalButton(
                            text = s.navWorkspace,
                            icon = Icons.Outlined.FolderOpen,
                            onClick = { nav.push(Screen.Workspace) },
                        )
                    }
                }
            }

            items(turns.size, key = { turns[it].key }) { index ->
                val turn = turns[index]
                val isLast = index == turns.lastIndex
                val msgs = turn.messages
                val last = msgs.last()
                val isLive = live.messageId == last.id
                M3eTurn(
                    messages = msgs,
                    live = if (isLive) live else null,
                    settings = settings,
                    showWork = codingScene,
                    canPick = isLast,
                    onChoose = { c -> if (c.custom) nav.push(Screen.Input()) else engine.send(c.raw) },
                    onOpenActions = { body ->
                        actionTarget = MessageActionTarget(
                            first = msgs.first(),
                            last = last,
                            isUser = msgs.first().role == Role.USER,
                            body = body,
                        )
                    },
                    onSwitchVersion = { i -> engine.switchVersion(last.id, i) },
                    container = container,
                    onOpenArtifact = { path -> nav.push(Screen.WorkspacePreview(path)) },
                    onExportArtifact = { path ->
                        val result = shareFile(context, container.workspaceStore.resolveForUi(path))
                        if (result is ShareResult.Fail) {
                            android.widget.Toast.makeText(context, result.reason, android.widget.Toast.LENGTH_LONG).show()
                        }
                    },
                    onOpenHtml = { html -> nav.push(Screen.HtmlView(html)) },
                    onScrollBy = { d -> listState.dispatchRawDelta(d) },
                )
            }

            banner?.let { b ->
                item(key = "__banner__") {
                    M3eBannerCard(text = b.text, onDismiss = { engine.dismissBanner() })
                }
            }

            item(key = "__tail__") { Spacer(Modifier.height(4.dp)) }
        }
    }

    // ---------------- 全屏 M3E 弹窗 ----------------

    actionTarget?.let { target ->
        M3eActionSheetDialog(
            title = if (target.isUser) "我的消息" else "DSH 回复",
            subtitle = Fmt.preview(target.body, 40),
            onDismiss = { actionTarget = null },
            actions = buildList {
                if (target.body.isNotBlank()) add(
                    M3eSheetAction(
                        title = s.copy,
                        icon = Icons.Outlined.ContentCopy,
                        onClick = {
                            clipboard.setText(AnnotatedString(target.body))
                            actionTarget = null
                        },
                    ),
                )
                if (target.isUser && target.body.isNotBlank()) {
                    add(
                        M3eSheetAction(
                            title = "编辑并重答",
                            icon = Icons.Outlined.Edit,
                            onClick = {
                                actionTarget = null
                                editing = target.first
                            },
                        ),
                    )
                } else if (!target.isUser && target.body.isNotBlank()) {
                    add(
                        M3eSheetAction(
                            title = s.regenerate,
                            icon = Icons.Outlined.Refresh,
                            onClick = {
                                actionTarget = null
                                engine.regenerate(target.last.id)
                            },
                        ),
                    )
                    add(
                        M3eSheetAction(
                            title = "继续生成",
                            icon = Icons.Outlined.PlayArrow,
                            onClick = {
                                actionTarget = null
                                engine.continueGeneration(target.last.id)
                            },
                        ),
                    )
                }
                add(
                    M3eSheetAction(
                        title = s.delete,
                        icon = Icons.Outlined.DeleteOutline,
                        danger = true,
                        onClick = {
                            actionTarget = null
                            pendingDelete = target.last
                        },
                    ),
                )
            },
        )
    }

    editing?.let { target ->
        M3eEditPromptDialog(
            initial = target.content,
            onConfirm = { text ->
                editing = null
                if (text != target.content) {
                    scope.launch { engine.editMessage(target.id, text) }
                }
            },
            onDismiss = { editing = null },
        )
    }

    pendingDelete?.let { target ->
        M3eConfirmDialog(
            title = s.deleteMessage,
            text = "${s.deleteTurnWarning}\n${Fmt.preview(target.content, 60)}".trimEnd(),
            onConfirm = {
                scope.launch { container.engine.deleteMessage(target.id) }
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }

    pendingQuestion?.let { q ->
        AskUserDialog(
            question = q,
            onAnswer = { engine.answerQuestion(it) },
            onSkip = { engine.skipQuestion() },
        )
    }

    if (showAgentDialog) {
        AgentModeDialog(
            current = settings.agentMode,
            onPickMode = { mode ->
                scope.launch { container.settingsRepo.update { it.copy(agentMode = mode) } }
            },
            onDismiss = { showAgentDialog = false },
        )
    }

    if (showModelPicker) {
        val models = provider?.models.orEmpty().take(16)
        M3eActionSheetDialog(
            title = s.switchModel,
            subtitle = provider?.name,
            onDismiss = { showModelPicker = false },
            actions = if (models.isEmpty()) {
                listOf(
                    M3eSheetAction(
                        title = s.none,
                        enabled = false,
                        onClick = { showModelPicker = false },
                    ),
                )
            } else {
                models.map { model ->
                    M3eSheetAction(
                        title = model,
                        selected = model == activeModelName,
                        onClick = {
                            showModelPicker = false
                            scope.launch { engine.overrideModel(model) }
                        },
                    )
                }
            },
        )
    }
}

private data class MessageActionTarget(
    val first: ChatMessage,
    val last: ChatMessage,
    val isUser: Boolean,
    val body: String,
)

@Composable
private fun M3eTurn(
    messages: List<ChatMessage>,
    live: LiveDelta?,
    settings: AppSettings,
    showWork: Boolean,
    canPick: Boolean,
    onChoose: (Choices.Choice) -> Unit,
    onOpenActions: (String) -> Unit,
    onSwitchVersion: (Int) -> Unit,
    container: AppContainer,
    onOpenArtifact: (String) -> Unit,
    onExportArtifact: (String) -> Unit,
    onOpenHtml: (String) -> Unit,
    onScrollBy: (Float) -> Unit,
) {
    val last = messages.last()
    val first = messages.first()
    val single = messages.size == 1
    val isUser = first.role == Role.USER
    val isStreaming = live != null
    val body = assistantBodyOf(messages, live)
    val reasoning = live?.reasoning ?: last.reasoning

    val allCalls = if (showWork) messages.flatMap { it.toolCalls } else emptyList()
    val showsWork = showWork && !isUser && (allCalls.isNotEmpty() || (settings.showReasoning && reasoning.isNotBlank()))
    val segments = if (showsWork) {
        com.dshwatch.ui.screens.chat.turnSegmentsOf(
            messages = messages,
            liveId = live?.messageId,
            liveText = live?.text,
            liveReasoning = live?.reasoning,
            showReasoning = settings.showReasoning,
        )
    } else {
        emptyList()
    }
    val lastTextSegment = segments.lastOrNull { it is com.dshwatch.ui.screens.chat.TurnSegment.Text }
        as? com.dshwatch.ui.screens.chat.TurnSegment.Text
    val displayBody = if (showsWork) lastTextSegment?.text.orEmpty() else body

    val htmlDoc = remember(displayBody, isStreaming) {
        if (isStreaming) null else com.dshwatch.ui.html.HtmlBlocks.findRenderable(displayBody)
    }
    val rawText = if (htmlDoc != null) com.dshwatch.ui.html.HtmlBlocks.strip(displayBody, htmlDoc) else displayBody
    val panelRes = remember(rawText, isStreaming) {
        if (isStreaming) Panels.Result(rawText, emptyList()) else Panels.extract(rawText)
    }
    val afterPanel = if (panelRes.panels.isNotEmpty()) panelRes.body else rawText
    val parsed = remember(afterPanel) { Choices.parse(afterPanel) }
    val bodyText = if (parsed.hasChoices) parsed.body else afterPanel
    var viewingMedia by remember(last.id) {
        mutableStateOf<com.dshwatch.domain.model.MediaRef?>(null)
    }

    val canAct = !isStreaming

    M3eMessageCard(
        isUser = isUser,
        label = if (isUser) "我" else "DSH",
        streaming = isStreaming,
        streamingLabel = if (reasoning.isNotBlank() && body.isBlank()) LocalStrings.current.thinking else LocalStrings.current.generating,
        stepIndex = if (single) last.stepIndex else 0,
        errorText = when {
            last.status == MessageStatus.ERROR -> last.error.ifBlank { LocalStrings.current.sendFailed }
            last.status == MessageStatus.STOPPED -> LocalStrings.current.stopped
            else -> ""
        },
        onMore = if (canAct) ({ onOpenActions(body) }) else null,
    ) {
        if (first.attachments.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                first.attachments.forEach { att ->
                    Text(
                        text = "${att.name} · ${att.summary()}",
                        style = W3.typography.labelSmall,
                        color = if (att.ok) {
                            if (isUser) W3.colorScheme.onPrimaryContainer else W3.colorScheme.primary
                        } else {
                            W3.colorScheme.error
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (bodyText.isNotBlank()) Spacer(Modifier.height(6.dp))
        }

        if (last.media.isNotEmpty()) {
            com.dshwatch.ui.media.MediaStrip(media = last.media, onOpen = { viewingMedia = it })
            if (bodyText.isNotBlank()) Spacer(Modifier.height(6.dp))
        }

        if (showsWork) {
            segments.forEachIndexed { idx, seg ->
                if (idx > 0) Spacer(Modifier.height(6.dp))
                when (seg) {
                    is com.dshwatch.ui.screens.chat.TurnSegment.Work -> AgentWorkBlock(
                        blockKey = seg.key,
                        steps = seg.steps,
                        isStreaming = isStreaming && idx == segments.lastIndex,
                        showReasoning = settings.showReasoning,
                        sizeOf = { path -> artifactSizeOf(container, path) },
                        onOpenArtifact = onOpenArtifact,
                        onExportArtifact = onExportArtifact,
                    )
                    is com.dshwatch.ui.screens.chat.TurnSegment.Text -> {
                        val isFinalText = seg.key == lastTextSegment?.key
                        if (isFinalText && htmlDoc != null) {
                            com.dshwatch.ui.html.InlineHtml(
                                html = htmlDoc.html,
                                onOpenFull = onOpenHtml,
                                onDrag = onScrollBy,
                            )
                            if (bodyText.isNotBlank()) Spacer(Modifier.height(6.dp))
                        }
                        val textToRender = if (isFinalText) bodyText else seg.text
                        if (textToRender.isNotBlank()) {
                            SelectionContainer {
                                Box(modifier = Modifier.fillMaxWidth()) { MarkdownText(text = textToRender) }
                            }
                        }
                    }
                }
            }
            if (segments.none { it is com.dshwatch.ui.screens.chat.TurnSegment.Text } && isStreaming) {
                Spacer(Modifier.height(6.dp))
                Text(text = "…", style = W3.typography.bodyMedium, color = W3.colorScheme.onSurfaceVariant)
            }
        } else {
            if (htmlDoc != null) {
                com.dshwatch.ui.html.InlineHtml(
                    html = htmlDoc.html,
                    onOpenFull = onOpenHtml,
                    onDrag = onScrollBy,
                )
                if (bodyText.isNotBlank()) Spacer(Modifier.height(6.dp))
            }

            if (bodyText.isNotBlank()) {
                SelectionContainer {
                    if (isUser) {
                        Text(
                            text = bodyText,
                            style = W3.typography.bodyMedium,
                            color = LocalContentColor.current,
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxWidth()) { MarkdownText(text = bodyText) }
                    }
                }
            } else if (isStreaming) {
                Text(text = "…", style = W3.typography.bodyMedium, color = W3.colorScheme.onSurfaceVariant)
            }
        }

        panelRes.panels.forEach { p ->
            Spacer(Modifier.height(6.dp))
            PanelCard(panel = p)
        }

        if (!isUser && parsed.hasChoices && !isStreaming) {
            Spacer(Modifier.height(6.dp))
            ChoiceButtons(choices = parsed.choices, enabled = canPick, onPick = onChoose)
        }

        if (!isStreaming && last.hasVersions) {
            Spacer(Modifier.height(6.dp))
            M3eVersionBar(
                index = last.versionIndex,
                total = last.versions.size,
                onPick = onSwitchVersion,
            )
        }

        viewingMedia?.let { ref ->
            com.dshwatch.ui.media.MediaViewer(ref = ref, onClose = { viewingMedia = null })
        }
    }
}

@Composable
internal fun M3eMessageMenuButton(tint: Color, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(M3eWearTokens.compactTouchTarget)) {
        Icon(
            imageVector = Icons.Outlined.MoreHoriz,
            contentDescription = "更多操作",
            modifier = Modifier.size(20.dp),
            tint = tint,
        )
    }
}

/**
 * Wear OS M3E 全宽表达性消息卡片。
 *
 * 靠色板语义（用户 `primaryContainer` vs 助手 `surfaceContainerHigh`）区分说话人，
 * 右上角提供轻盈的圆形「…」按钮呼出 52dp 大触控区操作表，阅读区零杂乱文字按钮行。
 */
@Composable
private fun M3eMessageCard(
    isUser: Boolean,
    label: String,
    streaming: Boolean,
    streamingLabel: String,
    stepIndex: Int,
    errorText: String,
    onMore: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val containerColor = if (isUser) W3.colorScheme.primaryContainer else W3.colorScheme.surfaceContainerHigh
    val contentColor = if (isUser) W3.colorScheme.onPrimaryContainer else W3.colorScheme.onSurface
    val metaColor = if (isUser) {
        W3.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
    } else {
        W3.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(M3eWearTokens.cardShape)
            .background(containerColor)
            .padding(start = 14.dp, end = 12.dp, top = if (onMore == null) 10.dp else 0.dp, bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (isUser) Icons.Outlined.Person else Icons.Outlined.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = metaColor,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = W3.typography.labelSmall,
                color = metaColor,
            )
            if (stepIndex > 0) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "· 第 $stepIndex 步",
                    style = W3.typography.labelSmall,
                    color = metaColor,
                )
            }
            if (streaming) {
                Spacer(Modifier.width(6.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = streamingLabel,
                    style = W3.typography.labelSmall,
                    color = W3.colorScheme.secondary,
                )
            }
            Spacer(Modifier.weight(1f))
            if (onMore != null) {
                M3eMessageMenuButton(tint = metaColor, onClick = onMore)
            }
        }
        if (onMore == null) Spacer(Modifier.height(5.dp))
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Column(content = content)
        }
        if (errorText.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = errorText,
                style = W3.typography.labelSmall,
                color = W3.colorScheme.error,
            )
        }
    }
}

/** 版本切换器：胶囊微条，支持弹性形变 */
@Composable
private fun M3eVersionBar(index: Int, total: Int, onPick: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(W3.colorScheme.surfaceContainer)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        FilledTonalIconButton(
            onClick = { if (index > 0) onPick(index - 1) },
            enabled = index > 0,
            modifier = Modifier.size(32.dp),
            shapes = IconButtonDefaults.animatedShapes(),
        ) {
            Icon(Icons.Filled.ChevronLeft, contentDescription = "上一版本", modifier = Modifier.size(18.dp))
        }
        Text(
            text = "${index + 1} / $total",
            style = W3.typography.labelSmall,
            color = W3.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        FilledTonalIconButton(
            onClick = { if (index < total - 1) onPick(index + 1) },
            enabled = index < total - 1,
            modifier = Modifier.size(32.dp),
            shapes = IconButtonDefaults.animatedShapes(),
        ) {
            Icon(Icons.Filled.ChevronRight, contentDescription = "下一版本", modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun M3eEditPromptDialog(
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    var draft by remember(initial) { mutableStateOf(initial) }
    M3eDialog(
        onDismissRequest = onDismiss,
        title = "编辑这条提问",
        edgeButton = {
            androidx.wear.compose.material3.AlertDialogDefaults.EdgeButton(
                onClick = onDismiss,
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
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                textStyle = W3.typography.bodySmall,
                minLines = 3,
                maxLines = 4,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "改完会重新回答，这条之后的对话会被清掉。",
                style = W3.typography.labelSmall,
                color = W3.colorScheme.error,
            )
        },
        buttons = {
            M3eDialogAction("保存并重答", primary = true) {
                val text = draft.trim()
                if (text.isNotBlank()) onConfirm(text)
            }
        },
    )
}

@Composable
private fun M3eBannerCard(text: String, onDismiss: () -> Unit) {
    FilledTonalButton(
        onClick = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = W3.colorScheme.errorContainer,
            contentColor = W3.colorScheme.onErrorContainer,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        label = {
            Text(
                text = text,
                style = W3.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = {
            Text(
                text = "轻按关闭",
                style = W3.typography.labelSmall,
                maxLines = 1,
            )
        },
    )
}
