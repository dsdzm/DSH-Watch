package com.dshwatch.ui.m3e

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.wear.compose.foundation.SwipeToDismissBoxState
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.HorizontalPageIndicator
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.SwipeToDismissBox
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.DeviceProfile
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.ui.ScreenHost
import com.dshwatch.ui.components.GlassBackdropHost
import com.dshwatch.ui.m3e.screens.M3eHubPage
import com.dshwatch.ui.m3e.screens.M3eSettingsScreen
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import kotlinx.coroutines.launch

/**
 * Wear OS Material 3 Expressive 模式全局根宿主（彻底取代经典单层顶栏导航布局）。
 *
 * ## 信息架构与交互范式
 * 1. **全局唯一 `AppScaffold` ([M3eAppFrame])**：弧顶 `TimeText` 统一由最外层绘制，
 *    自动感知当前屏滚动并淡出，流式生成时在弧顶叠加实时速率；
 * 2. **顶层三屏横向工作区 (`HorizontalPagerScaffold` + `HorizontalPageIndicator`)**：
 *    - 左屏 (`0`)：[M3eHubPage] 快捷中枢（场景切换、模型/Agent、上下文进度、工作区、最近对话）；
 *    - 中屏 (`1`，默认页)：当前场景主屏（编程对话 / 酒馆 / 写作 / 养鱼）；
 *    - 右屏 (`2`)：[M3eSettingsScreen] 系统设置与高频快捷组；
 *    底部弧形页码指示器清晰标示当前所在页，在左/右屏按返回键平滑归位到中屏；
 * 3. **次级页面原生右滑返回 (`SwipeToDismissBox`)**：
 *    push 任意子页面后不再显示手机式左上角返回箭头，支持 Wear OS 原生右滑拖拽缩放返回，
 *    同时实时露出底层上一页。
 */
@Composable
internal fun M3eAppRoot(
    container: AppContainer,
    settings: AppSettings,
    profile: DeviceProfile,
    nav: WatchNavigator,
) {
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { 3 })

    // 在顶层左屏/右屏按物理返回键时，先平滑回到中屏（主对话页）
    BackHandler(enabled = !nav.canGoBack && pagerState.currentPage != 1) {
        scope.launch { pagerState.animateScrollToPage(1) }
    }

    val jumpToMain: () -> Unit = {
        scope.launch { pagerState.animateScrollToPage(1) }
    }

    CompositionLocalProvider(LocalM3eJumpToMain provides jumpToMain) {
        M3eAppFrame {
            GlassBackdropHost(resetKey = nav.current) {
            if (!nav.canGoBack) {
                M3eRootPager(
                    pagerState = pagerState,
                    container = container,
                    settings = settings,
                    profile = profile,
                    nav = nav,
                    onJumpToMain = jumpToMain,
                )
            } else {
                val currentScreen = nav.current
                val previousScreen = nav.previous ?: Screen.Chat
                // 每次栈深度或栈顶切换重建状态，防止上次 Dismissed 残留导致后续子页不可见
                val dismissState = remember(nav.depth, currentScreen) { SwipeToDismissBoxState() }
                SwipeToDismissBox(
                    onDismissed = { nav.pop() },
                    state = dismissState,
                    backgroundKey = previousScreen,
                    contentKey = currentScreen,
                    userSwipeEnabled = true,
                    modifier = Modifier.fillMaxSize(),
                ) { isBackground ->
                    if (isBackground) {
                        if (previousScreen == Screen.Chat) {
                            M3ePagerPageContent(
                                page = pagerState.currentPage,
                                container = container,
                                settings = settings,
                                profile = profile,
                                nav = nav,
                                onJumpToMain = jumpToMain,
                            )
                        } else {
                            M3eSubScreenContent(
                                screen = previousScreen,
                                container = container,
                                settings = settings,
                                profile = profile,
                                nav = nav,
                            )
                        }
                    } else {
                        M3eSubScreenContent(
                            screen = currentScreen,
                            container = container,
                            settings = settings,
                            profile = profile,
                            nav = nav,
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun M3eRootPager(
    pagerState: androidx.wear.compose.foundation.pager.PagerState,
    container: AppContainer,
    settings: AppSettings,
    profile: DeviceProfile,
    nav: WatchNavigator,
    onJumpToMain: () -> Unit,
) {
    HorizontalPagerScaffold(
        pagerState = pagerState,
        modifier = Modifier.fillMaxSize(),
        pageIndicator = { HorizontalPageIndicator(pagerState = pagerState) },
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            AnimatedPage(pageIndex = page, pagerState = pagerState) {
                M3ePagerPageContent(
                    page = page,
                    container = container,
                    settings = settings,
                    profile = profile,
                    nav = nav,
                    onJumpToMain = onJumpToMain,
                )
            }
        }
    }
}

@Composable
private fun M3ePagerPageContent(
    page: Int,
    container: AppContainer,
    settings: AppSettings,
    profile: DeviceProfile,
    nav: WatchNavigator,
    onJumpToMain: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        when (page) {
            0 -> M3eHubPage(
                container = container,
                settings = settings,
                nav = nav,
                onJumpToMain = onJumpToMain,
            )

            1 -> M3eSubScreenContent(
                screen = Screen.Chat,
                container = container,
                settings = settings,
                profile = profile,
                nav = nav,
            )

            else -> M3eSettingsScreen(
                container = container,
                settings = settings,
                nav = nav,
            )
        }
    }
}

@Composable
private fun M3eSubScreenContent(
    screen: Screen,
    container: AppContainer,
    settings: AppSettings,
    profile: DeviceProfile,
    nav: WatchNavigator,
) {
    if (M3ePage(page = screen, container = container, settings = settings, nav = nav)) {
        return
    }
    ScreenHost(
        page = screen,
        container = container,
        settings = settings,
        profile = profile,
        nav = nav,
    )
}
