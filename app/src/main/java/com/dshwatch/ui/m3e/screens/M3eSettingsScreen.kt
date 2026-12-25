package com.dshwatch.ui.m3e.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dshwatch.BuildConfig
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.bili.BiliMode
import com.dshwatch.domain.bili.BiliModes
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.PerfMode
import com.dshwatch.domain.model.ThemeMode
import com.dshwatch.domain.plugin.PluginRegistry
import com.dshwatch.ui.i18n.AppStrings
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eCaption
import com.dshwatch.ui.m3e.M3eCardRow
import com.dshwatch.ui.m3e.M3eIconAction
import com.dshwatch.ui.m3e.M3eIconActionGroup
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.screens.settings.SettingsGroups

/**
 * Wear OS Material 3 Expressive 设置一级页（同时作为顶层右屏与独立 `Screen.Settings`）。
 *
 * - 无固定顶栏，顶部采用原生滚动 `ListHeader` + 高频三键弹性 `ButtonGroup`（供应商 / 用量 / 帮助）；
 * - 列表分组使用官方 `ListSubHeader`，每张入口卡直接携带 `SurfaceTransformation` 随圆弧呼吸缩放。
 */
@Composable
fun M3eSettingsScreen(
    container: AppContainer,
    settings: AppSettings,
    nav: WatchNavigator,
) {
    val s = LocalStrings.current
    val listState = rememberM3eListState(key = "m3e:settings")
    val account by container.deepSeekAccount.state.collectAsStateWithLifecycle()

    M3eScreenScaffold(listState = listState) {
        M3eList(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            hasEdgeButton = false,
        ) {
            header(
                title = s.navSettings,
                subtitle = settings.activeProvider?.name ?: s.entryProviderUnset,
            )

            // 顶部高频快捷动作组（供应商 / 用量统计 / 帮助文档）
            item(key = "__quick_bar__") {
                M3eIconActionGroup(
                    actions = listOf(
                        M3eIconAction(
                            icon = Icons.Outlined.Cloud,
                            contentDescription = s.providersTitle,
                            primary = true,
                            onClick = { nav.push(Screen.Providers) },
                        ),
                        M3eIconAction(
                            icon = Icons.Outlined.BarChart,
                            contentDescription = s.usageTitle,
                            onClick = { nav.push(Screen.Usage) },
                        ),
                        M3eIconAction(
                            icon = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = s.helpTitle,
                            onClick = { nav.push(Screen.Help) },
                        ),
                    ),
                )
            }

            SettingsGroups.all.forEach { id ->
                SettingsGroups.heading(id, s)?.let { heading ->
                    subHeader(title = heading, key = "header_$id")
                }
                nativeItem(key = id) { mod, tf ->
                    M3eCardRow(
                        icon = m3eGroupIcon(id),
                        title = SettingsGroups.title(id, s),
                        subtitle = m3eSummaryOf(
                            id = id,
                            settings = settings,
                            s = s,
                            signedIn = account.signedIn,
                            accountName = account.profile?.name,
                        ),
                        modifier = mod,
                        transformation = tf,
                        onClick = {
                            nav.push(
                                if (id == SettingsGroups.ACCOUNT) Screen.DeepSeekAccount
                                else Screen.SettingsGroup(id),
                            )
                        },
                    )
                }
            }

            subHeader(title = if (s.isChinese) "支持" else "Support", key = "__hdr_support__")

            nativeItem(key = "__help__") { mod, tf ->
                M3eCardRow(
                    icon = Icons.AutoMirrored.Outlined.HelpOutline,
                    title = s.helpTitle,
                    subtitle = s.helpSubtitle,
                    modifier = mod,
                    transformation = tf,
                    onClick = { nav.push(Screen.Help) },
                )
            }

            item(key = "__version__") {
                M3eCaption("DSH Watch v${BuildConfig.VERSION_NAME} · M3E")
            }
        }
    }
}

private fun m3eSummaryOf(
    id: String,
    settings: AppSettings,
    s: AppStrings,
    signedIn: Boolean,
    accountName: String?,
): String = when (id) {
    SettingsGroups.ACCOUNT -> if (signedIn) (accountName?.ifBlank { "已登录" } ?: "已登录") else "未登录"

    SettingsGroups.MODEL -> settings.activeProvider?.name ?: s.entryProviderUnset

    SettingsGroups.ABILITY -> {
        val exec = when {
            settings.localExecEnabled && settings.cloudBuildEnabled -> "本地 + 云端"
            settings.localExecEnabled -> "本地执行"
            settings.cloudBuildEnabled -> "云端编译"
            else -> ""
        }
        listOf(settings.agentMode.label, exec).filter { it.isNotBlank() }.joinToString(" · ")
    }

    SettingsGroups.TASKS -> "进度、断点续作与执行预算"

    SettingsGroups.PLUGINS -> {
        val on = settings.pluginsResolved(PluginRegistry.defaultEnabled())
        val total = PluginRegistry.allFor(settings).size
        if (on.isEmpty()) "全部关闭" else "${on.size}/$total 已开启"
    }

    SettingsGroups.MCP -> {
        val servers = settings.mcpServers
        val on = servers.count { it.enabled && it.confirmed }
        if (servers.isEmpty()) s.mcpEmpty else "$on/${servers.size} 已启用"
    }

    SettingsGroups.BILI -> when {
        !settings.biliEnabled -> "已关闭"
        else -> buildString {
            append(
                when (BiliModes.of(settings)) {
                    BiliMode.SUMMARY -> "只总结"
                    BiliMode.COMMENT -> "发评论"
                    BiliMode.DM -> "发私信"
                },
            )
            append(" · ")
            append(if (settings.biliDailyQuota <= 0) "不限量" else "每天 ${settings.biliDailyQuota} 条")
        }
    }

    SettingsGroups.QQ -> when {
        !settings.qq.enabled -> "已关闭"
        else -> buildList {
            if (settings.qq.privateEnabled) add("私聊")
            if (settings.qq.groupEnabled) add("群")
        }.joinToString(" + ").ifBlank { "已开启" }
    }

    SettingsGroups.CHAT -> buildList {
        if (settings.showReasoning) add(s.showReasoning)
        if (settings.autoScroll) add(s.autoScroll)
        if (settings.showTokenBadge) add(s.showTokenBadge)
        if (settings.haptics) add(s.haptics)
    }.take(1).joinToString("").ifBlank { "全部关闭" }

    SettingsGroups.APPEARANCE -> when {
        settings.dynamicColor || settings.seedColor.isNotBlank() -> "动态取色"
        else -> when (settings.themeMode) {
            ThemeMode.SYSTEM -> s.themeSystem
            ThemeMode.DARK -> s.themeDark
            ThemeMode.LIGHT -> s.themeLight
        }
    }

    SettingsGroups.FILES -> settings.workspaceLocation.label

    SettingsGroups.DATA -> "导出、备份与清理"

    SettingsGroups.RUNTIME -> when (settings.perfMode) {
        PerfMode.AUTO -> s.perfAuto
        PerfMode.POWER_SAVE -> s.perfPowerSave
        PerfMode.BALANCED -> s.perfBalanced
        PerfMode.PERFORMANCE -> s.perfPerformance
    }

    else -> "连接与配对"
}

internal fun m3eGroupIcon(id: String): ImageVector = when (id) {
    SettingsGroups.ACCOUNT -> Icons.Outlined.AccountCircle
    SettingsGroups.MODEL -> Icons.Outlined.Cloud
    SettingsGroups.ABILITY -> Icons.Outlined.AutoAwesome
    SettingsGroups.PLUGINS -> Icons.Outlined.Extension
    SettingsGroups.TASKS -> Icons.Outlined.AutoAwesome
    SettingsGroups.MCP -> Icons.Outlined.Hub
    SettingsGroups.BILI -> Icons.Outlined.Videocam
    SettingsGroups.QQ -> Icons.Outlined.Forum
    SettingsGroups.CHAT -> Icons.Outlined.ChatBubbleOutline
    SettingsGroups.APPEARANCE -> Icons.Outlined.Palette
    SettingsGroups.FILES -> Icons.Outlined.FolderOpen
    SettingsGroups.DATA -> Icons.Outlined.Storage
    SettingsGroups.RUNTIME -> Icons.Outlined.Memory
    else -> Icons.Outlined.Wifi
}
