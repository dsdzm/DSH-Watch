package com.dshwatch.ui.wear

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import java.io.File

/**
 * 验证跨页面滚动位置记忆的存储逻辑与全应用覆盖度。
 */
class ScrollMemoryPersistenceTest {

    @After
    fun tearDown() {
        ScrollMemory.clearAll()
    }

    @Test
    fun `ScrollMemory 区分未记录与记录为 0，并支持偏移、列表项与消息标记`() {
        ScrollMemory.clearAll()

        assertThat(ScrollMemory.hasOffset("settings_group:appearance")).isFalse()
        assertThat(ScrollMemory.offsetOf("settings_group:appearance")).isEqualTo(0)
        ScrollMemory.putOffset("settings_group:appearance", 420)
        assertThat(ScrollMemory.hasOffset("settings_group:appearance")).isTrue()
        assertThat(ScrollMemory.offsetOf("settings_group:appearance")).isEqualTo(420)

        assertThat(ScrollMemory.hasItem("m3e:settings")).isFalse()
        assertThat(ScrollMemory.savedItemOf("m3e:settings")).isNull()
        ScrollMemory.putItem("m3e:settings", 7, -36)
        assertThat(ScrollMemory.hasItem("m3e:settings")).isTrue()
        assertThat(ScrollMemory.savedItemOf("m3e:settings")).isEqualTo(7 to -36)
        assertThat(ScrollMemory.itemOf("m3e:settings")).isEqualTo(7 to -36)

        assertThat(ScrollMemory.markerOf("m3e:chat:c1")).isNull()
        ScrollMemory.putMarker("m3e:chat:c1", "msg-99")
        assertThat(ScrollMemory.markerOf("m3e:chat:c1")).isEqualTo("msg-99")

        ScrollMemory.clearAll()
        assertThat(ScrollMemory.hasOffset("settings_group:appearance")).isFalse()
        assertThat(ScrollMemory.hasItem("m3e:settings")).isFalse()
        assertThat(ScrollMemory.markerOf("m3e:chat:c1")).isNull()
    }

    @Test
    fun `所有 M3E 列表页都使用带记忆 key 的 rememberM3eListState`() {
        val m3eScreens = listOf(
            "ui/m3e/screens/M3eHubPage.kt",
            "ui/m3e/screens/M3eSettingsScreen.kt",
            "ui/m3e/screens/M3eSessionsScreen.kt",
            "ui/m3e/screens/M3eWorkspaceScreen.kt",
            "ui/m3e/screens/M3eUsageScreen.kt",
            "ui/m3e/screens/M3eSceneScreens.kt",
            "ui/m3e/screens/M3eChatScreen.kt",
            "ui/m3e/screens/M3eOnboardingScreen.kt",
            "ui/screens/fish/FishWatchScreen.kt",
        )
        for (path in m3eScreens) {
            val body = stripComments(read(path))
            assertThat(body).contains("rememberM3eListState(key =")
            assertThat(body).doesNotContain("rememberM3eListState()")
        }
    }

    @Test
    fun `所有二级滚动页与手机列表页都接入 ScrollMemory`() {
        val scrollableScreens = listOf(
            "ui/screens/settings/SettingsGroupScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/about/AboutScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/about/CommunityScreens.kt" to "rememberKeptScrollState(",
            "ui/screens/account/AccountScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/community/CommunityScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/community/CommunityCardScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/community/CommunityMineScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/tavern/TavernScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/writing/WritingScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/update/UpdateScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/usage/UsageScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/diagnostics/DiagnosticsScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/provider/ProviderEditScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/fish/FishSettingsScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/fish/FishSkinScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/fish/FishMomentsScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/chat/ChatScreen.kt" to "rememberKeptLazyState(",
            "ui/screens/chat/RoleplayChatScreen.kt" to "rememberKeptLazyState(",
            "ui/phone/PhoneSettingsScreen.kt" to "rememberKeptLazyState(",
            "ui/phone/PhoneSessionsScreen.kt" to "rememberKeptLazyState(",
            "ui/phone/PhoneProvidersScreen.kt" to "rememberKeptLazyState(",
            "ui/phone/PhoneScenes.kt" to "rememberKeptLazyState(",
            "ui/phone/PhoneChatScreen.kt" to "rememberKeptLazyState(",
            "ui/phone/PhoneRoleplayChat.kt" to "rememberKeptLazyState(",
            "ui/phone/PhoneAppearanceScreen.kt" to "rememberKeptScrollState(",
            "ui/screens/fish/FishPhoneScreen.kt" to "rememberKeptLazyState(",
        )
        for ((path, expected) in scrollableScreens) {
            val body = stripComments(read(path))
            assertThat(body).contains(expected)
        }
    }

    private fun read(rel: String): String {
        val f = File("src/main/java/com/dshwatch/$rel")
        assertThat(f.isFile).isTrue()
        return f.readText()
    }

    private fun stripComments(src: String): String = src
        .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
        .replace(Regex("//[^\\n]*"), "")
}
