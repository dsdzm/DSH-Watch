package com.dshwatch.ui.m3e

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class WatchActionLayoutTest {
    @Test fun watchChatHasDirectActions() {
        val classic = File("src/main/java/com/dshwatch/ui/screens/chat/ChatScreen.kt").readText()
            .substringAfter("actions = {").substringBefore("bottomOverlay =")
        for (action in listOf("s.navSessions", "s.newChat", "showScenePicker = true", "s.ctxTitle", "s.navSettings")) {
            assertThat(classic).contains(action)
        }

        val m3e = File("src/main/java/com/dshwatch/ui/m3e/screens/M3eChatScreen.kt").readText()
        val m3eBar = m3e.substringAfter("actions = {").substringBefore("bottomOverlay =")
        assertThat(m3eBar).contains("s.navSessions")
        assertThat(m3eBar).contains("s.newChat")
        assertThat(m3eBar).contains("Icons.Outlined.MoreVert")
        assertThat(m3eBar).doesNotContain("diameter = diameter")

        val overflow = m3e.substringAfter("if (showMoreActions)").substringBefore("if (showScenePicker)")
        for (action in listOf("showScenePicker = true", "s.ctxTitle", "s.navSettings")) {
            assertThat(overflow).contains(action)
        }
    }

    @Test fun chatUsesFloatingInputAndStop() {
        val src = File("src/main/java/com/dshwatch/ui/m3e/screens/M3eChatScreen.kt").readText()
        val bottom = src.substringAfter("bottom = {").substringBefore("if (provider == null)")
        assertThat(bottom).contains("M3eFab(")
        assertThat(bottom).contains("engine.stop()")
        assertThat(bottom).contains("Screen.Input()")
    }
}
