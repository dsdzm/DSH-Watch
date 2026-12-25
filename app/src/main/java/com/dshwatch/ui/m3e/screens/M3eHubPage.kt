package com.dshwatch.ui.m3e.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.LinearProgressIndicator
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.Conversation
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.ui.components.AgentModeDialog
import com.dshwatch.ui.components.ContextUsageDialog
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eActionSheetDialog
import com.dshwatch.ui.m3e.M3eCardRow
import com.dshwatch.ui.m3e.M3eEdgeButton
import com.dshwatch.ui.m3e.M3eIconAction
import com.dshwatch.ui.m3e.M3eIconActionGroup
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.M3eSheetAction
import com.dshwatch.ui.m3e.M3eTonalButton
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.util.Fmt
import kotlinx.coroutines.launch

/**
 * Wear OS Material 3 Expressive 顶层左屏：快捷控制中枢 & 最近会话快切。
 *
 * 彻底取代旧版对话页顶部硬塞 3~5 颗小图标的操作模式：
 * 从主对话页向右轻滑即达中枢，集中承载场景切换、模型与 Agent 控制、
 * 上下文占用监控、工作区直达、最近会话一键切换与底部贴弧主操作。
 */
@Composable
fun M3eHubPage(
    container: AppContainer,
    settings: AppSettings,
    nav: WatchNavigator,
    onJumpToMain: () -> Unit,
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val listState = rememberM3eListState(key = "m3e:hub")
    val engine = container.engine

    val currentConv by engine.conversation.collectAsStateWithLifecycle()
    val ctxSnapshot by engine.context.collectAsStateWithLifecycle()
    val ctxInsight = ctxSnapshot?.takeIf { it.conversationId == currentConv?.id }?.insight

    val currentScene = Scenes.of(settings.useScene)
    val codingScene = Scenes.usesAgent(currentScene)
    val provider = settings.activeProvider
    val activeModel = currentConv?.model?.ifBlank { provider?.defaultModel.orEmpty() }
        .orEmpty()
        .ifBlank { provider?.name ?: s.entryProviderUnset }

    var recent by remember { mutableStateOf<List<Conversation>>(emptyList()) }
    var showSceneSheet by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showAgentDialog by remember { mutableStateOf(false) }
    var showContext by remember { mutableStateOf(false) }

    LaunchedEffect(currentConv?.id, currentConv?.updatedAt, nav.depth) {
        recent = runCatching { container.conversationStore.index().take(4) }.getOrDefault(emptyList())
    }

    M3eScreenScaffold(
        listState = listState,
        edgeButton = {
            when (currentScene) {
                Scenes.TAVERN -> M3eEdgeButton(
                    text = "新建角色",
                    icon = Icons.Filled.Add,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { nav.push(Screen.CardEdit(Scenes.TAVERN, "")) },
                )

                Scenes.WRITING -> M3eEdgeButton(
                    text = "新建设定",
                    icon = Icons.Filled.Add,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { nav.push(Screen.CardEdit(Scenes.WRITING, "")) },
                )

                Scenes.FISH -> M3eEdgeButton(
                    text = "她的动态",
                    icon = Icons.Outlined.AutoAwesome,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { nav.push(Screen.FishMoments) },
                )

                else -> M3eEdgeButton(
                    text = s.newChat,
                    icon = Icons.Filled.Add,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = {
                        scope.launch {
                            engine.newConversation(settings, scene = Scenes.CODING)
                            onJumpToMain()
                        }
                    },
                )
            }
        },
    ) {
        M3eList(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            hasEdgeButton = true,
        ) {
            header(
                title = "DSH 中枢",
                subtitle = "${Scenes.label(currentScene)}模式",
            )

            // 核心三键 Expressive ButtonGroup：场景切换 / 上下文 / 工作区
            item(key = "__hub_actions__") {
                M3eIconActionGroup(
                    actions = listOf(
                        M3eIconAction(
                            icon = Icons.Outlined.SwapHoriz,
                            contentDescription = "切换场景",
                            primary = true,
                            onClick = { showSceneSheet = true },
                        ),
                        M3eIconAction(
                            icon = Icons.Outlined.PieChart,
                            contentDescription = s.ctxTitle,
                            onClick = { showContext = true },
                        ),
                        M3eIconAction(
                            icon = Icons.Outlined.FolderOpen,
                            contentDescription = s.navWorkspace,
                            onClick = { nav.push(Screen.Workspace) },
                        ),
                    ),
                )
            }

            subHeader(title = "当前会话", key = "__hdr_now__")

            nativeItem(key = "__model_card__") { mod, tf ->
                M3eCardRow(
                    icon = Icons.Outlined.Tune,
                    title = s.switchModel,
                    subtitle = activeModel,
                    modifier = mod,
                    transformation = tf,
                    onClick = {
                        if (provider == null) nav.push(Screen.Providers) else showModelSheet = true
                    },
                )
            }

            if (codingScene) {
                nativeItem(key = "__agent_card__") { mod, tf ->
                    M3eCardRow(
                        icon = Icons.Outlined.SmartToy,
                        title = s.agentMode,
                        subtitle = settings.agentMode.label,
                        modifier = mod,
                        transformation = tf,
                        onClick = { showAgentDialog = true },
                    )
                }
            }

            if (ctxInsight != null) {
                nativeItem(key = "__ctx_card__") { mod, tf ->
                    TitleCard(
                        onClick = { showContext = true },
                        modifier = mod.fillMaxWidth(),
                        transformation = tf,
                        time = { Text("${(ctxInsight.ratio * 100).toInt()}%") },
                        title = { Text(s.ctxTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        subtitle = {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${Fmt.tokens(ctxInsight.total)} / ${Fmt.tokens(ctxInsight.usable)}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                LinearProgressIndicator(
                                    progress = { ctxInsight.ratio.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        },
                    )
                }
            }

            if (recent.isNotEmpty()) {
                subHeader(title = "最近对话", key = "__hdr_recent__")
                nativeItems(recent.size, key = { "rec_${recent[it].id}" }) { index, mod, tf ->
                    val conv = recent[index]
                    val active = conv.id == currentConv?.id
                    TitleCard(
                        onClick = {
                            scope.launch {
                                engine.open(conv.id)
                                if (conv.scene.isNotBlank() && conv.scene != Scenes.CODING) {
                                    nav.push(Screen.RoleplayChat)
                                } else {
                                    if (currentScene != Scenes.CODING) {
                                        container.settingsRepo.update { it.copy(useScene = Scenes.CODING) }
                                    }
                                    onJumpToMain()
                                }
                            }
                        },
                        modifier = mod.fillMaxWidth(),
                        transformation = tf,
                        colors = if (active) {
                            CardDefaults.cardColors(
                                containerColor = W3.colorScheme.primaryContainer,
                                titleColor = W3.colorScheme.onPrimaryContainer,
                                subtitleColor = W3.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                timeColor = W3.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                            )
                        } else {
                            CardDefaults.cardColors()
                        },
                        time = { Text(Fmt.relative(conv.updatedAt), maxLines = 1) },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (conv.pinned) {
                                    Icon(
                                        imageVector = Icons.Outlined.PushPin,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    text = conv.displayTitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        subtitle = {
                            Text(
                                text = "${conv.messageCount} 条消息",
                                maxLines = 1,
                            )
                        },
                    )
                }
            }

            nativeItem(key = "__all_sessions__") { mod, tf ->
                M3eTonalButton(
                    text = s.sessionsTitle,
                    subtitle = "完整历史 · 导入与管理",
                    icon = Icons.Outlined.History,
                    modifier = mod,
                    transformation = tf,
                    onClick = { nav.push(Screen.Sessions) },
                )
            }
        }
    }

    // ---------------- 全屏 M3E 弹窗 ----------------

    if (showSceneSheet) {
        M3eActionSheetDialog(
            title = "切换场景",
            subtitle = "当前：${Scenes.label(currentScene)}",
            onDismiss = { showSceneSheet = false },
            actions = Scenes.all.map { id ->
                M3eSheetAction(
                    title = Scenes.label(id),
                    subtitle = Scenes.desc(id),
                    selected = id == currentScene,
                    onClick = {
                        showSceneSheet = false
                        if (id != currentScene) {
                            scope.launch { container.settingsRepo.update { it.copy(useScene = id) } }
                        }
                        onJumpToMain()
                    },
                )
            },
        )
    }

    if (showModelSheet && provider != null) {
        val models = provider.models.take(16)
        M3eActionSheetDialog(
            title = s.switchModel,
            subtitle = provider.name,
            onDismiss = { showModelSheet = false },
            actions = if (models.isEmpty()) {
                listOf(M3eSheetAction(title = s.none, enabled = false, onClick = { showModelSheet = false }))
            } else {
                models.map { m ->
                    M3eSheetAction(
                        title = m,
                        selected = m == activeModel,
                        onClick = {
                            showModelSheet = false
                            scope.launch { engine.overrideModel(m) }
                        },
                    )
                }
            },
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
