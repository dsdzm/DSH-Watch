package com.dshwatch.domain.plugin

import com.dshwatch.data.settings.reconcilePluginOptions
import com.dshwatch.data.settings.withPluginOptions
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.Provider
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.Test

class PluginOptionsTest {
    private val id = "dsh-plugin-sample"
    private val m = PluginManifest(id = id, name = "Example", prompt = PromptPart(append = "{{config.style}}回答"),
        tools = ToolsPart(hide = listOf("read_file")), settingsSchema = listOf(
            PluginSetting("style", "风格", "select", "简洁", listOf("简洁", "详细")),
        ))
    private val settings = AppSettings(importedPlugins = listOf(m), enabledPlugins = setOf(id), pluginsCustomized = true,
        providers = listOf(Provider("test", "Test")), activeProviderId = "test")

    @Test fun `preview matches rendered configuration and permissions are independent`() {
        val options = PluginOptions(values = mapOf("style" to "详细"), toolsEnabled = false)
        val s = settings.withPluginOptions(id, options)
        val registry = PluginRegistry.from(s)
        assertThat(PluginDiagnostics.preview(m, s, options)).isEqualTo("详细回答")
        assertThat(registry.promptSuffix(PromptContext(s, ""))).isEqualTo("详细回答")
        assertThat(registry.deniedTools(s)).isEmpty()
        val restricted = s.withPluginOptions(id, PluginOptions(promptEnabled = false))
        assertThat(registry.deniedTools(restricted)).contains("read_file")
        assertThat(registry.promptSuffix(PromptContext(restricted, ""))).isEmpty()
    }

    @Test fun `clearing custom prompt does not silently restore packaged text`() {
        val pkg = m.copy(promptOnly = true, prompt = PromptPart(append = "默认文本"))
        val s = settings.copy(importedPlugins = listOf(pkg))
        assertThat(PluginDiagnostics.preview(pkg, s, pkg.defaultOptions())).isEqualTo("默认文本")
        val cleared = s.withPluginOptions(id, PluginOptions())
        assertThat(PluginRegistry.from(cleared).promptSuffix(PromptContext(cleared, ""))).isEmpty()
        assertThat(PluginRegistry.from(cleared).deniedTools(cleared)).isEmpty()
    }

    @Test fun `native lifecycle callbacks isolate failures`() {
        val seen = mutableListOf<PluginStage>()
        fun sample(name: String) = object : Plugin {
            override val id = name
            override val defaultEnabled = true
            override fun onLifecycle(stage: PluginStage) {
                if (name == "bad") error("private-error")
                seen += stage
            }
        }
        PluginRegistry(setOf("bad", "good"), listOf(sample("bad"), sample("good"))).messageComplete()
        assertThat(seen).containsExactly(PluginStage.MESSAGE_COMPLETE)
        assertThat(PluginDiagnostics.events.value.toString()).doesNotContain("private-error")
    }

    @Test fun `old defaults and typed JSON survive persistence`() {
        val old = Json.decodeFromString(PluginManifest.serializer(), """{"id":"$id","name":"x","prompt":{"append":"hello"}}""")
        assertThat(old.manifestVersion).isEqualTo(1)
        assertThat(old.validate()).isNull()
        val fields = """[{"id":"n","title":"数量","type":"integer","default":3,"min":1,"max":4},{"id":"b","title":"开关","type":"boolean","default":true}]"""
        val manifest = Json.decodeFromString(PluginManifest.serializer(), """{"id":"$id","name":"x","manifestVersion":2,"settingsSchema":$fields,"prompt":{"append":"{{config.b}} {{config.n}}"}}""")
        assertThat(manifest.validate()).isNull()
        assertThat(PluginDiagnostics.preview(manifest, settings, PluginOptions())).isEqualTo("true 3")
        assertThat(manifest.settingsSchema.first().accepts("5")).isFalse()
        assertThat(manifest.copy(settingsSchema = manifest.settingsSchema + manifest.settingsSchema).validate()).isNotNull()
        val s = settings.withPluginOptions(id, PluginOptions(prompt = "说明"))
        assertThat(Json.decodeFromString(AppSettings.serializer(), Json.encodeToString(AppSettings.serializer(), s))).isEqualTo(s)
    }

    @Test fun `update keeps permissions and drops invalid fields then uninstall clears options`() {
        val s = settings.withPluginOptions(id, PluginOptions(promptEnabled = false, values = mapOf("style" to "详细")))
        val next = s.copy(importedPlugins = listOf(m.copy(settingsSchema = emptyList()))).reconcilePluginOptions(s)
        assertThat(next.pluginOptions[id]).isEqualTo(PluginOptions(promptEnabled = false))
        val removed = next.copy(importedPlugins = emptyList()).reconcilePluginOptions(next)
        assertThat(removed.pluginOptions).isEmpty()
        assertThat(removed.enabledPlugins).isEmpty()
        assertThat(removed.withPluginOptions(id, PluginOptions())).isEqualTo(removed)
    }

    @Test fun `lifecycle events are bounded and exclude prompt and session content`() {
        val lifecycle = PluginLifecycle()
        lifecycle.settingsChanged(settings.withPluginOptions(id, PluginOptions(prompt = "private-demo")))
        repeat(90) { lifecycle.sessionChanged("private-demo$it") }
        lifecycle.settingsChanged(AppSettings())
        val events = PluginDiagnostics.events.value
        assertThat(events.size).isAtMost(160)
        assertThat(events.any { it.pluginId == id && it.message == "已移除" }).isTrue()
        assertThat(events.toString()).doesNotContain("private-demo")
    }
}
