package com.dshwatch.ui.m3e.screens

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.Text
import com.dshwatch.core.AppContainer
import com.dshwatch.data.workspace.WorkspaceStore
import com.dshwatch.domain.agent.build.ProjectBuilder
import com.dshwatch.ui.components.ShareResult
import com.dshwatch.ui.components.canPreview
import com.dshwatch.ui.components.shareFile
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eActionSheetDialog
import com.dshwatch.ui.m3e.M3eCaption
import com.dshwatch.ui.m3e.M3eConfirmDialog
import com.dshwatch.ui.m3e.M3eEdgeButton
import com.dshwatch.ui.m3e.M3eEmptyState
import com.dshwatch.ui.m3e.M3eIconAction
import com.dshwatch.ui.m3e.M3eIconActionGroup
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.M3eSegmentedRow
import com.dshwatch.ui.m3e.M3eSheetAction
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.theme.MonoSmall
import com.dshwatch.util.Fmt
import kotlinx.coroutines.launch
import java.io.File

/**
 * Wear OS Material 3 Expressive 本地工作空间页面。
 *
 * 使用 `M3eScreenScaffold` + `M3eList` (`TransformingLazyColumn`) + 表达性动作组 + 贴弧 `EdgeButton`，
 * 单文件操作通过全屏滚屏 `M3eActionSheetDialog` 展开，避免在圆屏小卡片内塞入多个圆形按钮。
 */
@Composable
fun M3eWorkspaceScreen(
    container: AppContainer,
    nav: WatchNavigator,
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val store = container.workspaceStore
    val listState = rememberM3eListState(key = "m3e:workspace")

    var entries by remember { mutableStateOf<List<WorkspaceStore.Entry>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var filter by remember { mutableIntStateOf(0) }
    var totalBytes by remember { mutableStateOf(0L) }
    var building by remember { mutableStateOf(false) }
    var buildMessage by remember { mutableStateOf<String?>(null) }
    var buildOk by remember { mutableStateOf(true) }
    var selectedEntry by remember { mutableStateOf<WorkspaceStore.Entry?>(null) }
    var deleteTarget by remember { mutableStateOf<WorkspaceStore.Entry?>(null) }
    var showClear by remember { mutableStateOf(false) }

    LaunchedEffect(reload) {
        entries = store.listFilesRecursive()
        totalBytes = store.totalBytes()
    }

    val visible = remember(entries, filter) {
        when (filter) {
            1 -> entries.filter { isArtifactPath(it.path) }
            2 -> entries.filterNot { isArtifactPath(it.path) }
            else -> entries
        }
    }

    val canBuild = !building && entries.any {
        it.path.endsWith(".html", ignoreCase = true) && !isArtifactPath(it.path)
    }

    fun runBuild() {
        scope.launch {
            building = true
            buildMessage = null
            val (entry, base) = pickEntry(entries, container.engine.conversation.value?.workDir.orEmpty())
            val report = ProjectBuilder.build(store, entry = entry, baseDir = base)
            buildOk = report.ok
            buildMessage = report.toToolText().lineSequence().filter { it.isNotBlank() }
                .take(7).joinToString("\n")
            building = false
            reload++
        }
    }

    M3eScreenScaffold(
        listState = listState,
        edgeButton = {
            when {
                canBuild -> M3eEdgeButton(
                    text = s.workspaceBuild,
                    icon = Icons.Filled.PlayArrow,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { runBuild() },
                )

                entries.isNotEmpty() -> M3eEdgeButton(
                    text = s.clear,
                    icon = Icons.Outlined.DeleteOutline,
                    danger = true,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { showClear = true },
                )

                else -> M3eEdgeButton(
                    text = s.refresh2,
                    icon = Icons.Filled.Refresh,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { reload++ },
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
                title = s.workspaceTitle,
                subtitle = "${visible.size} ${s.workspaceFiles} · ${totalBytes / 1024} KB",
            )

            item(key = "__actions__") {
                M3eIconActionGroup(
                    actions = listOf(
                        M3eIconAction(
                            icon = Icons.Filled.PlayArrow,
                            contentDescription = s.workspaceBuild,
                            primary = canBuild,
                            enabled = canBuild,
                            onClick = { runBuild() },
                        ),
                        M3eIconAction(
                            icon = Icons.Filled.Refresh,
                            contentDescription = s.refresh2,
                            onClick = { reload++ },
                        ),
                        M3eIconAction(
                            icon = Icons.Outlined.DeleteOutline,
                            contentDescription = s.clear,
                            danger = entries.isNotEmpty(),
                            enabled = entries.isNotEmpty(),
                            onClick = { showClear = true },
                        ),
                    ),
                )
            }

            item(key = "__filter__") {
                M3eSegmentedRow(
                    options = listOf(s.workspaceFilterAll, s.workspaceArtifacts, s.workspaceSource),
                    selectedIndex = filter,
                    onSelect = { filter = it },
                )
            }

            if (building) {
                item(key = "__building__") {
                    M3eCaption(text = s.loading)
                }
            }

            buildMessage?.let { msg ->
                nativeItem(key = "__build_msg__") { itemMod, transformation ->
                    Card(
                        onClick = { buildMessage = null },
                        modifier = itemMod.fillMaxWidth(),
                        transformation = transformation,
                        colors = if (buildOk) {
                            CardDefaults.cardColors()
                        } else {
                            CardDefaults.cardColors(
                                containerColor = W3.colorScheme.errorContainer,
                                contentColor = W3.colorScheme.onErrorContainer,
                            )
                        },
                    ) {
                        Text(
                            text = msg,
                            style = MonoSmall,
                            color = if (buildOk) W3.colorScheme.secondary else W3.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            if (visible.isEmpty()) {
                item(key = "__empty__") {
                    M3eEmptyState(
                        title = s.workspaceEmpty,
                        hint = s.workspaceHint + "\n\n" + store.rootPath(),
                        icon = Icons.Outlined.FolderOpen,
                    )
                }
                return@M3eList
            }

            nativeItems(count = visible.size, key = { visible[it].path }) { index, itemMod, transformation ->
                val entry = visible[index]
                val isArtifact = isArtifactPath(entry.path)
                Card(
                    onClick = { selectedEntry = entry },
                    modifier = itemMod.fillMaxWidth(),
                    transformation = transformation,
                    colors = if (isArtifact) {
                        CardDefaults.cardColors(
                            containerColor = W3.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            contentColor = W3.colorScheme.onSurface,
                        )
                    } else {
                        CardDefaults.cardColors()
                    },
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = entry.path,
                            style = MonoSmall.copy(fontFamily = FontFamily.Monospace),
                            color = W3.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = "${entry.size} B · ${Fmt.relative(entry.updatedAt)}",
                            style = W3.typography.labelSmall,
                            color = W3.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    selectedEntry?.let { entry ->
        M3eActionSheetDialog(
            title = entry.path.substringAfterLast('/'),
            subtitle = "${entry.path}\n${entry.size} B · ${Fmt.relative(entry.updatedAt)}",
            onDismiss = { selectedEntry = null },
            actions = listOf(
                M3eSheetAction(
                    title = if (canPreview(entry.path)) s.workspacePreview else "查看",
                    icon = Icons.Outlined.Visibility,
                    selected = true,
                    onClick = {
                        selectedEntry = null
                        nav.push(Screen.WorkspacePreview(entry.path))
                    },
                ),
                M3eSheetAction(
                    title = s.workspaceShare,
                    icon = Icons.Filled.Share,
                    onClick = {
                        selectedEntry = null
                        shareOrToast(context, store.resolveForUi(entry.path), s.shareFailed)
                    },
                ),
                M3eSheetAction(
                    title = s.delete,
                    icon = Icons.Outlined.DeleteOutline,
                    danger = true,
                    onClick = {
                        selectedEntry = null
                        deleteTarget = entry
                    },
                ),
            ),
        )
    }

    deleteTarget?.let { entry ->
        M3eConfirmDialog(
            title = s.delete,
            text = "${entry.path}\n${s.workspaceDeleteConfirm}",
            onConfirm = {
                scope.launch {
                    store.delete(entry.path)
                    reload++
                }
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        )
    }

    if (showClear) {
        M3eConfirmDialog(
            title = s.clear,
            text = s.workspaceDeleteConfirm,
            onConfirm = {
                showClear = false
                scope.launch {
                    store.list().forEach { store.delete(it.path) }
                    reload++
                }
            },
            onDismiss = { showClear = false },
        )
    }
}

private fun shareOrToast(context: Context, file: File?, failPrefix: String) {
    val result = shareFile(context, file)
    if (result is ShareResult.Fail) {
        Toast.makeText(context, "$failPrefix：${result.reason}", Toast.LENGTH_LONG).show()
    }
}

private fun isArtifactPath(path: String): Boolean =
    path.startsWith("dist/") || path.contains("/dist/")

private fun pickEntry(
    entries: List<WorkspaceStore.Entry>,
    sessionDir: String,
): Pair<String, String> {
    val base = sessionDir.trim().trim('/')
    if (base.isNotEmpty()) {
        val prefix = "$base/"
        val inSession = entries.filter { it.path.startsWith(prefix) }
            .filterNot { isArtifactPath(it.path.removePrefix(prefix)) }
        inSession.firstOrNull { it.path == prefix + "index.html" }
            ?.let { return "index.html" to base }
        inSession.firstOrNull { it.path.endsWith(".html", ignoreCase = true) }
            ?.let { return it.path.removePrefix(prefix) to base }
    }

    entries.firstOrNull { it.path == "index.html" }?.let { return "index.html" to "" }
    entries.firstOrNull { it.path.endsWith(".html", ignoreCase = true) && !isArtifactPath(it.path) }
        ?.let { return it.path to "" }
    return "index.html" to base
}
