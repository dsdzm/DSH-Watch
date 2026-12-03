package com.dshwatch.domain.plugin

import com.dshwatch.domain.model.AppSettings
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 自定义系统提示片段：只做「有就追加」，不内置任何文案。
 *
 * 要钉住的是边界：注册进插件表、默认关、关着的时候不读不发、
 * 没有文件时一个字都不加、超长截断。
 */
class InjectFilePluginTest {

    private fun settings(on: Boolean) = AppSettings(
        pluginsCustomized = true,
        enabledPlugins = if (on) setOf(InjectFilePlugin.id) else emptySet(),
    )

    @Test
    fun `registered as a builtin plugin, off by default`() {
        assertThat(PluginRegistry.ALL).contains(InjectFilePlugin)
        assertThat(PluginRegistry.ALL.last()).isEqualTo(InjectFilePlugin)
        assertThat(InjectFilePlugin.defaultEnabled).isFalse()
    }

    @Test
    fun `off means the file is not used`() {
        val s = settings(on = false)
        val registry = PluginRegistry.from(s)
        val text = registry.promptSuffix(
            PromptContext(settings = s, workDir = "", inject = "随便一段"),
        )
        assertThat(text).isEmpty()
    }

    @Test
    fun `on appends the file verbatim`() {
        val s = settings(on = true)
        val registry = PluginRegistry.from(s)
        val text = registry.promptSuffix(
            PromptContext(settings = s, workDir = "", inject = "  第一行\n第二行  "),
        )
        assertThat(text).isEqualTo("第一行\n第二行")
    }

    @Test
    fun `no file means nothing is added`() {
        val s = settings(on = true)
        val registry = PluginRegistry.from(s)
        assertThat(registry.promptSuffix(PromptContext(settings = s, workDir = "", inject = ""))).isEmpty()
    }

    /** 每轮都发，超长必须截断；保留开头 */
    @Test
    fun `oversized file is clipped`() {
        val huge = "x".repeat(InjectFilePlugin.MAX_INJECT + 500)
        val text = InjectFilePlugin.contribute(
            PromptContext(settings = settings(on = true), workDir = "", inject = huge),
        )
        assertThat(text.length).isEqualTo(InjectFilePlugin.MAX_INJECT)
    }

    @Test
    fun `does not rewrite identity`() {
        val s = settings(on = true)
        val registry = PluginRegistry.from(s)
        assertThat(registry.identityOverride(PromptContext(settings = s, workDir = ""))).isNull()
    }
}
