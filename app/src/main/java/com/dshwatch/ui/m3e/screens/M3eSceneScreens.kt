package com.dshwatch.ui.m3e.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import com.dshwatch.core.AppContainer
import com.dshwatch.core.Logx
import com.dshwatch.domain.model.AgentMode
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.ChatMessage
import com.dshwatch.domain.model.MessageStatus
import com.dshwatch.domain.model.Role
import com.dshwatch.domain.roleplay.RoleCard
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.domain.roleplay.isFishCard
import com.dshwatch.ui.components.ContextUsageDialog
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eActionSheetDialog
import com.dshwatch.ui.m3e.M3eEdgeButton
import com.dshwatch.ui.m3e.M3eEmptyState
import com.dshwatch.ui.m3e.M3eIconAction
import com.dshwatch.ui.m3e.M3eIconActionGroup
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eReportTimeStatus
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.M3eSheetAction
import com.dshwatch.ui.m3e.M3eStaticSurface
import com.dshwatch.ui.m3e.M3eTonalButton
import com.dshwatch.ui.m3e.M3eWearTokens
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.markdown.MarkdownText
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.screens.tavern.CardDetailSheet
import com.dshwatch.util.Fmt
import kotlinx.coroutines.launch

/**
 * Wear OS Material 3 Expressive 场景主页（酒馆角色卡 / 写作作品设定共用一套 M3E 范式）。
 *
 * - 无固定顶栏，列表首项采用官方 `ListHeader`；
 * - 每张角色/设定卡用官方 `TitleCard` + `SurfaceTransformation`：轻按即续聊/续写，长按呼出 M3E 操作表（新开、历史、编辑）；
 * - 底部贴弧 `EdgeButton` 为「新建角色卡」/「新建设定」。
 */
@Composable
fun M3eTavernScreen(
    container: AppContainer,
    settings: AppSettings,
    nav: WatchNavigator,
) {
    M3eRoleCardListScreen(
        scene = Scenes.TAVERN,
        title = "酒馆",
        emptyTitle = "还没有角色",
        emptyHint = "新建一个角色卡，或去社区看看大家写的角色",
        createLabel = "新建角色卡",
        resumeLabel = "继续对话",
        container = container,
        settings = settings,
        nav = nav,
    )
}

@Composable
fun M3eWritingScreen(
    container: AppContainer,
    settings: AppSettings,
    nav: WatchNavigator,
) {
    M3eRoleCardListScreen(
        scene = Scenes.WRITING,
        title = "写作",
        emptyTitle = "还没有作品设定",
        emptyHint = "新建一则作品设定即可开始续写故事",
        createLabel = "新建设定",
        resumeLabel = "继续写作",
        container = container,
        settings = settings,
        nav = nav,
    )
}

@Composable
private fun M3eRoleCardListScreen(
    scene: String,
    title: String,
    emptyTitle: String,
    emptyHint: String,
    createLabel: String,
    resumeLabel: String,
    container: AppContainer,
    settings: AppSettings,
    nav: WatchNavigator,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberM3eListState()
    var cards by remember { mutableStateOf<List<RoleCard>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var menuCard by remember { mutableStateOf<RoleCard?>(null) }

    val depth = nav.depth
    LaunchedEffect(depth, scene) {
        cards = runCatching { container.roleCardStore.index(scene) }
            .onFailure { Logx.e("M3eScene", "读取列表失败: $scene", it) }
            .getOrDefault(emptyList())
            .let { list -> if (scene == Scenes.TAVERN) list.filterNot { it.isFishCard } else list }
        loaded = true
    }

    fun startOrResume(card: RoleCard, forceNew: Boolean) {
        scope.launch {
            container.settingsRepo.update {
                if (scene == Scenes.TAVERN) it.copy(lastTavernCardId = card.id)
                else it.copy(lastWritingCardId = card.id)
            }
            val latest = if (forceNew) null else container.conversationStore.latestFor(scene, card.id)
            if (latest != null) {
                container.engine.open(latest.id)
            } else {
                container.engine.startNew(
                    settings = settings.copy(agentMode = AgentMode.OFF),
                    scene = scene,
                    roleCardId = card.id,
                    title = card.displayName,
                )
            }
            nav.push(Screen.RoleplayChat)
        }
    }

    M3eScreenScaffold(
        listState = listState,
        edgeButton = {
            M3eEdgeButton(
                text = createLabel,
                icon = Icons.Filled.Add,
                buttonSize = EdgeButtonSize.Small,
                onClick = { nav.push(Screen.CardEdit(scene, "")) },
            )
        },
    ) {
        M3eList(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            hasEdgeButton = true,
        ) {
            header(
                title = title,
                subtitle = if (cards.isEmpty()) "右滑中枢 · 左滑设置" else "${cards.size} 张卡 · 长按管理",
            )

            if (loaded && cards.isEmpty()) {
                item(key = "__empty__") {
                    M3eEmptyState(
                        title = emptyTitle,
                        hint = emptyHint,
                        icon = if (scene == Scenes.TAVERN) Icons.Outlined.AutoAwesome else Icons.Outlined.Book,
                    )
                }
            }

            nativeItems(cards.size, key = { cards[it].id }) { index, mod, tf ->
                val card = cards[index]
                TitleCard(
                    onClick = { startOrResume(card, false) },
                    onLongClick = { menuCard = card },
                    modifier = mod.fillMaxWidth(),
                    transformation = tf,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(W3.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = card.displayName.take(1),
                                    style = W3.typography.labelMedium,
                                    color = W3.colorScheme.onPrimaryContainer,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = card.displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    subtitle = card.tagline.takeIf { it.isNotBlank() }?.let { tag ->
                        {
                            Text(
                                text = tag,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                )
            }

            nativeItem(key = "__community__") { mod, tf ->
                M3eTonalButton(
                    text = "角色社区",
                    subtitle = "发现并导入大家创作的卡片",
                    icon = Icons.Outlined.Public,
                    modifier = mod,
                    transformation = tf,
                    onClick = { nav.push(Screen.Community) },
                )
            }
        }
    }

    menuCard?.let { card ->
        M3eActionSheetDialog(
            title = card.displayName,
            subtitle = card.tagline.takeIf { it.isNotBlank() },
            onDismiss = { menuCard = null },
            actions = listOf(
                M3eSheetAction(
                    title = resumeLabel,
                    icon = Icons.Outlined.PlayArrow,
                    selected = true,
                    onClick = {
                        menuCard = null
                        startOrResume(card, false)
                    },
                ),
                M3eSheetAction(
                    title = "新开一段对话",
                    icon = Icons.Filled.Add,
                    onClick = {
                        menuCard = null
                        startOrResume(card, true)
                    },
                ),
                M3eSheetAction(
                    title = "历史记录",
                    icon = Icons.Outlined.History,
                    onClick = {
                        menuCard = null
                        nav.push(Screen.SceneSessions(scene, card.id))
                    },
                ),
                M3eSheetAction(
                    title = "编辑设定",
                    icon = Icons.Outlined.Edit,
                    onClick = {
                        menuCard = null
                        nav.push(Screen.CardEdit(scene, card.id))
                    },
                ),
            ),
        )
    }
}

/**
 * Wear OS Material 3 Expressive 角色扮演 / 写作对话页。
 */
@Composable
fun M3eRoleplayChatScreen(
    container: AppContainer,
    settings: AppSettings,
    nav: WatchNavigator,
) {
    val engine = container.engine
    val scope = rememberCoroutineScope()
    val s = LocalStrings.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    val conversation by engine.conversation.collectAsStateWithLifecycle()
    val messages by engine.messages.collectAsStateWithLifecycle()
    val live by engine.live.collectAsStateWithLifecycle()
    val streaming by engine.streaming.collectAsStateWithLifecycle()
    val banner by engine.banner.collectAsStateWithLifecycle()
    val ctxSnapshot by engine.context.collectAsStateWithLifecycle()

    val scene = Scenes.of(conversation?.scene)
    if (scene == Scenes.FISH) {
        com.dshwatch.ui.screens.fish.FishWatchScreen(
            container = container,
            settings = settings,
            nav = nav,
        )
        return
    }

    val isWriting = scene == Scenes.WRITING
    val listState = rememberM3eListState()
    val ctxInsight = ctxSnapshot?.takeIf { it.conversationId == conversation?.id }?.insight

    var card by remember { mutableStateOf<RoleCard?>(null) }
    var showInfo by remember { mutableStateOf(false) }
    var memoryText by remember { mutableStateOf("") }
    var showContext by remember { mutableStateOf(false) }
    var actionMsg by remember { mutableStateOf<ChatMessage?>(null) }

    val cardId = conversation?.roleCardId.orEmpty()
    LaunchedEffect(cardId) {
        card = if (cardId.isBlank()) null else runCatching { container.roleCardStore.load(cardId) }.getOrNull()
        memoryText = if (cardId.isBlank()) "" else container.memoryStore.render(cardId)
    }

    M3eReportTimeStatus(status = if (streaming) s.generating else null)

    var landedAtTail by remember(conversation?.id) { mutableStateOf(false) }
    val lastUserId = messages.lastOrNull { it.role == Role.USER }?.id
    var seenUserId by remember(conversation?.id) { mutableStateOf(lastUserId) }
    LaunchedEffect(conversation?.id, messages.size, lastUserId) {
        if (messages.isEmpty()) return@LaunchedEffect
        val newUserMessage = seenUserId != lastUserId
        seenUserId = lastUserId
        val tailVisible = listState.layoutInfo.visibleItems.any { it.index == listState.layoutInfo.totalItemsCount - 1 }
        if (!landedAtTail || newUserMessage || (!streaming && settings.autoScroll && tailVisible && !listState.isScrollInProgress)) {
            listState.requestScrollToItem(messages.size + 1)
            landedAtTail = true
        }
    }

    LaunchedEffect(streaming, messages.size) {
        if (streaming || messages.isEmpty()) return@LaunchedEffect
        if (card?.longTermMemory != true || cardId.isBlank()) return@LaunchedEffect
        val provider = settings.activeProvider ?: return@LaunchedEffect
        container.memoryCompressor.maybeCompress(
            conversationId = conversation?.id.orEmpty(),
            cardId = cardId,
            scene = scene,
            contextWindow = provider.contextWindow,
            model = conversation?.model.orEmpty(),
        )
    }

    M3eScreenScaffold(
        listState = listState,
        edgeButton = {
            if (showInfo) {
                M3eEdgeButton(
                    text = "返回对话",
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { showInfo = false },
                )
            } else if (streaming) {
                M3eEdgeButton(
                    text = s.stop,
                    icon = Icons.Filled.Stop,
                    danger = true,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { engine.stop() },
                )
            } else {
                M3eEdgeButton(
                    text = if (isWriting) "继续写" else "说点什么",
                    icon = Icons.Outlined.Keyboard,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { nav.push(Screen.Input()) },
                )
            }
        },
    ) {
        if (showInfo) {
            M3eList(state = listState, modifier = Modifier.fillMaxSize(), hasEdgeButton = true) {
                header(title = card?.displayName ?: "设定与记忆")
                card?.let { shown ->
                    item(key = "__detail__") {
                        M3eStaticSurface {
                            Box(Modifier.padding(12.dp)) {
                                CardDetailSheet(card = shown, isWriting = isWriting)
                            }
                        }
                    }
                }
                nativeItem(key = "__edit_card__") { mod, tf ->
                    M3eTonalButton(
                        text = "编辑设定",
                        icon = Icons.Outlined.Edit,
                        modifier = mod,
                        transformation = tf,
                        onClick = {
                            showInfo = false
                            nav.push(Screen.CardEdit(scene, cardId))
                        },
                    )
                }
                if (card?.longTermMemory == true) {
                    nativeItem(key = "__compress__") { mod, tf ->
                        M3eTonalButton(
                            text = "立即整理记忆",
                            icon = Icons.Outlined.Memory,
                            modifier = mod,
                            transformation = tf,
                            onClick = {
                                scope.launch {
                                    val provider = settings.activeProvider
                                    container.memoryCompressor.maybeCompress(
                                        conversationId = conversation?.id.orEmpty(),
                                        cardId = cardId,
                                        scene = scene,
                                        contextWindow = provider?.contextWindow ?: 8000,
                                        force = true,
                                        model = conversation?.model.orEmpty(),
                                    )
                                    memoryText = container.memoryStore.render(cardId)
                                }
                            },
                        )
                    }
                    item(key = "__mem_preview__") {
                        M3eStaticSurface {
                            Text(
                                text = memoryText.ifBlank { "还没有写进记忆的内容" }.take(280),
                                style = W3.typography.bodySmall,
                                color = W3.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    nativeItem(key = "__mem_doc__") { mod, tf ->
                        M3eTonalButton(
                            text = "打开完整记忆文档",
                            icon = Icons.Outlined.Book,
                            modifier = mod,
                            transformation = tf,
                            onClick = {
                                showInfo = false
                                nav.push(Screen.MemoryDoc(cardId))
                            },
                        )
                    }
                }
            }
            return@M3eScreenScaffold
        }

        M3eList(state = listState, modifier = Modifier.fillMaxSize(), hasEdgeButton = true) {
            item(key = "__rp_header__") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ListHeader(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = card?.displayName ?: if (isWriting) "写作" else "酒馆",
                            style = W3.typography.titleMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    M3eIconActionGroup(
                        actions = listOf(
                            M3eIconAction(
                                icon = Icons.Outlined.Memory,
                                contentDescription = "设定与记忆",
                                primary = true,
                                onClick = {
                                    scope.launch {
                                        memoryText = if (cardId.isBlank()) "" else container.memoryStore.render(cardId)
                                    }
                                    showInfo = true
                                },
                            ),
                            M3eIconAction(
                                icon = Icons.Outlined.PieChart,
                                contentDescription = s.ctxTitle,
                                onClick = { showContext = true },
                            ),
                            M3eIconAction(
                                icon = Icons.Outlined.Settings,
                                contentDescription = s.navSettings,
                                onClick = { nav.push(Screen.Settings) },
                            ),
                        ),
                    )
                    banner?.let { b ->
                        Text(
                            text = b.text,
                            style = W3.typography.labelSmall,
                            color = W3.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (messages.isEmpty()) {
                item(key = "__rp_opening__") {
                    M3eStaticSurface {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = card?.displayName ?: if (isWriting) "新故事" else "开场白",
                                style = W3.typography.labelMedium,
                                color = W3.colorScheme.primary,
                            )
                            Text(
                                text = card?.greeting?.takeIf { it.isNotBlank() }
                                    ?: if (isWriting) "点击下方按钮写下第一段，AI 会沿设定继续创作。" else "点击下方按钮开启你们的对话。",
                                style = W3.typography.bodyMedium,
                                color = W3.colorScheme.onSurface,
                            )
                        }
                    }
                }
            } else {
                items(messages.size, key = { messages[it].id }) { index ->
                    val msg = messages[index]
                    val isLive = live.messageId == msg.id
                    val isUser = msg.role == Role.USER
                    val text = if (isLive) live.text else msg.content
                    val speaker = if (isUser) "我" else (card?.displayName ?: "角色")
                    val bg = if (isUser) W3.colorScheme.primaryContainer else W3.colorScheme.surfaceContainerHigh
                    val fg = if (isUser) W3.colorScheme.onPrimaryContainer else W3.colorScheme.onSurface

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(M3eWearTokens.cardShape)
                            .background(bg)
                            .then(
                                if (!isLive && text.isNotBlank()) Modifier.clickable { actionMsg = msg } else Modifier,
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Icon(
                                imageVector = if (isUser) Icons.Outlined.Person else Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = fg.copy(alpha = 0.72f),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = speaker,
                                style = W3.typography.labelSmall,
                                color = fg.copy(alpha = 0.75f),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!isLive && text.isNotBlank()) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreHoriz,
                                    contentDescription = "操作",
                                    modifier = Modifier.size(16.dp),
                                    tint = fg.copy(alpha = 0.65f),
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        CompositionLocalProvider(LocalContentColor provides fg) {
                            SelectionContainer {
                                if (isUser) {
                                    Text(text = text, style = W3.typography.bodyMedium, color = fg)
                                } else {
                                    MarkdownText(text = text.ifBlank { if (isLive) "…" else "" })
                                }
                            }
                        }
                        if (msg.status == MessageStatus.ERROR && msg.error.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(text = msg.error, style = W3.typography.labelSmall, color = W3.colorScheme.error)
                        }
                    }
                }
            }

            item(key = "__rp_tail__") { Spacer(Modifier.height(4.dp)) }
        }
    }

    actionMsg?.let { msg ->
        M3eActionSheetDialog(
            title = if (msg.role == Role.USER) "我的发言" else (card?.displayName ?: "回复"),
            subtitle = Fmt.preview(msg.content, 40),
            onDismiss = { actionMsg = null },
            actions = buildList {
                add(
                    M3eSheetAction(
                        title = s.copy,
                        icon = Icons.Outlined.ContentCopy,
                        onClick = {
                            clipboard.setText(AnnotatedString(msg.content))
                            actionMsg = null
                        },
                    ),
                )
                if (msg.role != Role.USER) {
                    add(
                        M3eSheetAction(
                            title = s.regenerate,
                            icon = Icons.Outlined.Refresh,
                            onClick = {
                                actionMsg = null
                                engine.regenerate(msg.id)
                            },
                        ),
                    )
                    add(
                        M3eSheetAction(
                            title = "继续生成",
                            icon = Icons.Outlined.PlayArrow,
                            onClick = {
                                actionMsg = null
                                engine.continueGeneration(msg.id)
                            },
                        ),
                    )
                }
            },
        )
    }

    if (showContext) {
        if (ctxInsight != null) {
            ContextUsageDialog(insight = ctxInsight, onDismiss = { showContext = false })
        } else {
            M3eActionSheetDialog(
                title = s.ctxTitle,
                subtitle = "当前会话的上下文构成会在下一次发送后计算。",
                onDismiss = { showContext = false },
                actions = emptyList(),
                cancelLabel = s.close,
            )
        }
    }
}
