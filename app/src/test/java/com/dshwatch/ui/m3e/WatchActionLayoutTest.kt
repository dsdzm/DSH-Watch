package com.dshwatch.ui.m3e

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * 校验经典与 M3E 两套手表主界面的核心操作可达性。
 *
 * - 经典模式保持原有顶栏直达按钮不回归；
 * - M3E 模式采用全新三屏横向工作区 + 贴底 `EdgeButton` + 全屏操作表，
 *   所有核心动作均分布在控制中枢与右屏设置，不再在对话页顶栏塞小图标。
 */
class WatchActionLayoutTest {
    @Test
    fun watchChatHasDirectActions() {
        val classic = File("src/main/java/com/dshwatch/ui/screens/chat/ChatScreen.kt").readText()
            .substringAfter("actions = {").substringBefore("bottomOverlay =")
        for (action in listOf("s.navSessions", "s.newChat", "showScenePicker = true", "s.ctxTitle", "s.navSettings")) {
            assertThat(classic).contains(action)
        }

        // M3E 控制中枢承载场景切换、上下文、工作区、新建会话与完整历史入口
        val hub = File("src/main/java/com/dshwatch/ui/m3e/screens/M3eHubPage.kt").readText()
        for (action in listOf("showSceneSheet = true", "showContext = true", "Screen.Workspace", "Screen.Sessions", "s.newChat")) {
            assertThat(hub).contains(action)
        }

        // M3E 顶层三屏工作区同时直达中枢、主屏与设置
        val root = File("src/main/java/com/dshwatch/ui/m3e/M3eAppRoot.kt").readText()
        assertThat(root).contains("M3eHubPage(")
        assertThat(root).contains("M3eSettingsScreen(")
    }

    @Test
    fun chatUsesEdgeButtonForInputAndStop() {
        val src = File("src/main/java/com/dshwatch/ui/m3e/screens/M3eChatScreen.kt").readText()
        val edge = src.substringAfter("edgeButton = {").substringBefore("if (provider == null)")
        assertThat(edge).contains("M3eEdgeButton(")
        assertThat(edge).contains("engine.stop()")
        assertThat(edge).contains("Screen.Input()")
        assertThat(edge).contains("Screen.Providers")
    }
}
