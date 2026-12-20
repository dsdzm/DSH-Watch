package com.dshwatch.ui.m3e

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class WatchActionLayoutTest {
    @Test fun watchChatHasDirectActions() {
        for (file in listOf("screens/chat/ChatScreen.kt", "m3e/screens/M3eChatScreen.kt")) {
            val src = File("src/main/java/com/dshwatch/ui/$file").readText()
            val bar = src.substringAfter("actions = {").substringBefore("bottomOverlay =")
            for (action in listOf("s.navSessions", "s.newChat", "showScenePicker = true", "s.ctxTitle", "s.navSettings")) {
                assertThat(bar).contains(action)
            }
            assertThat(bar).doesNotContain("Icons.Filled.MoreHoriz")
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
