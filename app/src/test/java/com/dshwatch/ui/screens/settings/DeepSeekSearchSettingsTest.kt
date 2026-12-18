package com.dshwatch.ui.screens.settings

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

class DeepSeekSearchSettingsTest {
    private val screen = File(
        "src/main/java/com/dshwatch/ui/screens/settings/SettingsGroupScreen.kt",
    ).readText()

    @Test
    fun `AI 能力页共用搜索凭据且不绑定当前模型`() {
        val ability = screen.substringAfter("private fun AbilityGroup(").substringBefore("private fun DeepSeekSearchKeyRow(")
        assertThat(ability).contains("DeepSeekSearchKeyRow(container.keyStore, s)")
        val editor = screen.substringAfter("private fun DeepSeekSearchKeyRow(").substringBefore("private fun ChatGroup(")
        assertThat(editor).contains("WebSearchTool.SEARCH_KEY_ID")
        assertThat(editor).contains("store.putApiKey(id, value)")
        assertThat(editor).contains("draft.trim().ifBlank { null }")
        assertThat(editor).doesNotContain("activeProvider")
        assertThat(editor).contains("isSecret = true")
        assertThat(editor).doesNotContain("rememberSaveable")
    }
}
