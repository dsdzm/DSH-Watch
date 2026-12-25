package com.dshwatch.ui.m3e

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.ui.m3e.screens.M3eChatScreen
import com.dshwatch.ui.m3e.screens.M3eInputScreen
import com.dshwatch.ui.m3e.screens.M3eRoleplayChatScreen
import com.dshwatch.ui.m3e.screens.M3eSessionsScreen
import com.dshwatch.ui.m3e.screens.M3eSettingsScreen
import com.dshwatch.ui.m3e.screens.M3eTavernScreen
import com.dshwatch.ui.m3e.screens.M3eUsageScreen
import com.dshwatch.ui.m3e.screens.M3eWorkspaceScreen
import com.dshwatch.ui.m3e.screens.M3eWritingScreen
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator

/**
 * M3E 界面的页面分派层。
 *
 * 命中的页面全部采用全新 Wear OS Material 3 Expressive 独立实现（零旧布局残留）；
 * 其余低频深页（如配对、供应商编辑、关于、诊断等）回落到 `ScreenHost`，
 * 其内部 `WatchScaffold` 亦已全面切换为无固定顶栏的 M3E `ScreenScaffold`，
 * 并由外层 [M3eAppRoot] 统一接管 `AppScaffold` 弧顶时间与 `SwipeToDismissBox` 右滑返回。
 */
@Composable
fun M3ePage(
    page: Screen,
    container: AppContainer,
    settings: AppSettings,
    nav: WatchNavigator,
): Boolean {
    when (page) {
        Screen.Chat -> {
            when (Scenes.of(settings.useScene)) {
                Scenes.CODING -> CompositionLocalProvider(LocalCompactChatControls provides true) {
                    M3eChatScreen(container = container, settings = settings, nav = nav)
                }

                Scenes.TAVERN -> M3eTavernScreen(container = container, settings = settings, nav = nav)

                Scenes.WRITING -> M3eWritingScreen(container = container, settings = settings, nav = nav)

                else -> return false
            }
            return true
        }

        is Screen.Input -> {
            M3eInputScreen(container = container, nav = nav, initial = page.initial)
            return true
        }

        Screen.Sessions -> {
            M3eSessionsScreen(container = container, nav = nav)
            return true
        }

        is Screen.SceneSessions -> {
            M3eSessionsScreen(
                container = container,
                nav = nav,
                filterScene = page.scene,
                filterCardId = page.cardId,
            )
            return true
        }

        Screen.Settings -> {
            M3eSettingsScreen(container = container, settings = settings, nav = nav)
            return true
        }

        Screen.Usage -> {
            M3eUsageScreen(container = container, nav = nav)
            return true
        }

        Screen.TavernHome -> {
            M3eTavernScreen(container = container, settings = settings, nav = nav)
            return true
        }

        Screen.WritingHome -> {
            M3eWritingScreen(container = container, settings = settings, nav = nav)
            return true
        }

        Screen.RoleplayChat -> {
            M3eRoleplayChatScreen(container = container, settings = settings, nav = nav)
            return true
        }

        Screen.Workspace -> {
            M3eWorkspaceScreen(container = container, nav = nav)
            return true
        }

        else -> return false
    }
}
