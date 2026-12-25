package com.dshwatch.ui.screens.about

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.VolunteerActivism
import com.dshwatch.ui.nav.Screen
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dshwatch.BuildConfig
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.AppChangelog
import com.dshwatch.domain.DeviceTier
import com.dshwatch.domain.update.UpdateState
import com.dshwatch.ui.components.Chip
import com.dshwatch.ui.components.KeyValueRow
import com.dshwatch.ui.components.SectionHeader
import com.dshwatch.ui.components.SettingCard
import com.dshwatch.ui.components.SettingRow
import com.dshwatch.ui.components.WatchScaffold
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.wear.wearVerticalScroll

/** 作者信息是专有名词，不参与多语言切换 */
private const val AUTHOR_NAME = "东山の字幕"
private const val AUTHOR_EMAIL = "2332184782@qq.com"

/** 更新日志默认展示的版本数，其余折叠 */
private const val LOG_PREVIEW = 6

/**
 * 关于页。
 *
 * 卡片顺序：作者 → 社区与支持（群聊 / 捐赠 / 致谢，各自独立成页）→
 * 应用介绍（技术栈 / 借鉴项目 / 功能）→ 更新日志 → 设备信息。
 *
 * 社区入口只是三个跳转行，二维码不再内嵌在这里 —— 手表一屏放不下
 * 「二维码 + 群号 + 更新日志」，而且想捐赠的人得先翻过整段更新日志才能找到码。
 *
 * 更新日志来自 [AppChangelog]，**发版时只需往那个列表最前面加一条** ——
 * 这里会自动渲染出来，不用维护两份文档。
 */
@Composable
fun AboutScreen(
    container: AppContainer,
    nav: WatchNavigator,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    // 自动检查可能在任何时候把状态改成 Available，关于页这行要跟着变
    val updateState by container.updateCenter.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    // 更新日志默认只展开最近几版：手表上滚二十多张卡片是纯粹的负担
    var showAllLog by remember { mutableStateOf(false) }

    val info = remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        listOf(
            "型号" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "屏幕" to run {
                val dm = context.resources.displayMetrics
                "${dm.widthPixels}×${dm.heightPixels} @ ${dm.densityDpi}dpi"
            },
            "内存档" to "${am?.memoryClass ?: 0} MB ${if (am?.isLowRamDevice == true) "(低内存设备)" else ""}",
            "设备分级" to when (container.deviceTier) {
                DeviceTier.LOW -> s.tierLow
                DeviceTier.MID -> s.tierMid
                DeviceTier.HIGH -> s.tierHigh
            },
            "CPU 核心" to Runtime.getRuntime().availableProcessors().toString(),
        )
    }

    WatchScaffold(title = s.aboutTitle, onBack = { nav.pop() }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .wearVerticalScroll(com.dshwatch.ui.wear.rememberKeptScrollState("about"))
                .padding(bottom = 8.dp),
        ) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = s.appName,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = s.aboutDesc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SettingCard {
                KeyValueRow(s.version, "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                SettingRow(
                    title = s.groupConnection,
                    subtitle = if (s.isChinese) "检查更新与切换更新通道" else "Check for updates and select a channel",
                    trailing = "›",
                    onClick = { nav.push(Screen.SettingsGroup(com.dshwatch.ui.screens.settings.SettingsGroups.CONNECTION)) },
                )
            }
            SectionHeader(s.aboutIntro)
            SettingCard {
                InfoBlock(title = s.appFeatures, body = s.appFeaturesText)
                InfoBlock(title = s.techStack, body = s.techStackText)
                InfoBlock(title = s.inspiredBy, body = s.inspiredByText)
            }

            // ---------------- 关于作者 ----------------
            SectionHeader(s.aboutAuthor)
            SettingCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AUTHOR_NAME,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = AUTHOR_EMAIL,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    // 手表上没法方便地长按选中文字，所以给一个一键复制
                    Chip(
                        text = if (copied) s.copied else s.copy,
                        onClick = {
                            clipboard.setText(AnnotatedString(AUTHOR_EMAIL))
                            copied = true
                        },
                    )
                }
                Spacer(Modifier.height(2.dp))
            }

            // ---------------- DeepSeek ----------------
            /*
             * 账号与开放平台的快捷入口。
             *
             * 放在「作者」之后、「社区」之前：这一屏最常被找的两件事就是
             * 「我登录了吗 / 还剩多少钱」和「API Key 去哪建」。
             * 两个都跳出去（一个是账号页，一个是浏览器），不在这里重复实现。
             */
            SectionHeader("DeepSeek")
            SettingCard {
                SettingRow(
                    title = if (s.isChinese) "账号与余额" else "Account & balance",
                    subtitle = if (s.isChinese) "登录后用账号余额对话" else "Sign in to chat on your balance",
                    trailing = "›",
                    showDivider = true,
                    onClick = { nav.push(Screen.DeepSeekAccount) },
                )
                SettingRow(
                    title = if (s.isChinese) "开放平台 · API Keys" else "Platform · API keys",
                    subtitle = "platform.deepseek.com",
                    trailing = "↗",
                    showDivider = false,
                    onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://platform.deepseek.com/api_keys"),
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                )
            }

            // ---------------- 社区与支持 ----------------
            // 三个入口各自独立成页：反馈群是出问题才点，捐赠是想谢一下才点，
            // 致谢是想看看这是谁做的 —— 三种场景，挤在这里只会被更新日志淹掉
            SectionHeader(s.communitySection)
            SettingCard {
                CommunityEntryRow(
                    icon = Icons.Filled.Group,
                    title = s.navGroupChat,
                    subtitle = s.navGroupChatHint,
                    onClick = { nav.push(Screen.GroupChat) },
                )
                CommunityEntryRow(
                    icon = Icons.Filled.VolunteerActivism,
                    title = s.navDonate,
                    subtitle = s.navDonateHint,
                    onClick = { nav.push(Screen.Donate) },
                )
                CommunityEntryRow(
                    icon = Icons.Filled.Favorite,
                    title = s.navThanks,
                    subtitle = s.navThanksHint,
                    onClick = { nav.push(Screen.Thanks) },
                    showDivider = false,
                )
            }

            // ---------------- 更新日志 ----------------
            SectionHeader(s.aboutChangelog)
            /*
             * beta 客户端显示「测试版条目 + 正式版历史」；正式版客户端只显示
             * 正式版，测试通道的构建号不会漏到发布版里。见 AppChangelog.visibleFor。
             */
            val log = AppChangelog.visibleFor(BuildConfig.VERSION_NAME)
            val shownLog = if (showAllLog) {
                log
            } else {
                log.take(LOG_PREVIEW)
            }
            shownLog.forEach { entry ->
                SettingCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "v${entry.version}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = entry.date,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    entry.highlights.forEach { line ->
                        Text(
                            text = "· $line",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 1.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                }
                Spacer(Modifier.height(4.dp))
            }
            if (log.size > LOG_PREVIEW) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Chip(
                        text = if (showAllLog) {
                            "收起"
                        } else {
                            "查看全部 ${log.size} 个版本"
                        },
                        onClick = { showAllLog = !showAllLog },
                    )
                }
                Spacer(Modifier.height(4.dp))
            }

            // ---------------- 设备信息 ----------------
            SectionHeader(s.deviceInfo)
            SettingCard {
                info.forEach { (k, v) -> KeyValueRow(k, v) }
                Spacer(Modifier.height(2.dp))
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = s.sourceHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun InfoBlock(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
