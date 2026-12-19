package com.dshwatch.domain.plugin

import com.dshwatch.domain.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PluginEvent(val pluginId: String, val message: String, val time: Long = System.currentTimeMillis())

/** 只记状态和长度，不记会话正文、工具参数、配置值及异常原文。 */
object PluginDiagnostics {
    private val history = MutableStateFlow<List<PluginEvent>>(emptyList())
    val events = history.asStateFlow()

    internal fun record(id: String, message: String) {
        history.update { listOf(PluginEvent(id, message)) + it.take(159) }
    }

    fun preview(m: PluginManifest, settings: AppSettings, options: PluginOptions): String {
        val plugin = ManifestPlugin(m)
        val ctx = PromptContext(settings.copy(pluginOptions = settings.pluginOptions + (m.id to options)), "")
        return listOfNotNull(plugin.identity(ctx), plugin.contribute(ctx)).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    fun status(m: PluginManifest, settings: AppSettings): String {
        if (m.id !in settings.pluginsResolved(PluginRegistry.defaultEnabled())) return "未启用"
        val provider = settings.activeProvider ?: return "已开启，尚未选择模型渠道"
        if (provider.isDshServer) return "远程会话由服务器管理提示词"
        if (!ManifestPlugin(m).applies(settings)) return "当前模型不符合插件条件"
        val opt = settings.pluginOptions[m.id] ?: m.defaultOptions()
        val parts = mutableListOf<String>()
        if (!opt.promptEnabled) parts += "提示词权限已关"
        else {
            val text = preview(m, settings, opt.copy(skillsEnabled = false))
            if (text.isNotEmpty()) parts += "提示词 ${text.length} 字"
            else if (m.isPromptOnly && m.presets.isEmpty()) parts += "待填写自定义提示词"
            if (m.presets.isNotEmpty()) {
                val id = provider.presetId.ifBlank { settings.activePresetId }
                val selected = m.presets.find { PluginPresets.idOf(m.id, it.id) == id }
                parts += when {
                    selected == null -> "未选用随包预设"
                    provider.systemPrompt.isNotBlank() -> "供应商系统提示已覆盖预设"
                    else -> "当前预设 · ${selected.name}"
                }
            }
        }
        if (!m.isPromptOnly && m.skills.isNotEmpty()) parts += if (opt.skillsEnabled) "文档按需读取" else "文档已关"
        if (!m.isPromptOnly && m.tools != null) parts += if (opt.toolsEnabled) "工具限制已开" else "工具限制已关"
        return parts.joinToString(" · ").ifBlank { "已开启，当前无有效内容" }
    }
}

/** 观察本地宿主的状态变更，不运行第三方脚本。 */
class PluginLifecycle {
    private var installed = emptyMap<String, Plugin>()
    private var enabled = emptySet<String>()
    private var options = emptyMap<String, PluginOptions>()
    private var session: String? = null

    @Synchronized fun settingsChanged(s: AppSettings) {
        val all = PluginRegistry.allFor(s)
        val now = all.associateBy { it.id }
        val active = all.map { it.id }.intersect(s.pluginsResolved(PluginRegistry.defaultEnabled()))
        for (id in enabled - active) {
            if (session != null) installed[id]?.dispatch(PluginStage.SESSION_END)
            installed[id]?.dispatch(PluginStage.DISABLE)
        }
        for (id in installed.keys - now.keys) installed[id]?.dispatch(PluginStage.UNINSTALL)
        for ((id, m) in now) {
            if (id !in installed) m.dispatch(PluginStage.INSTALL)
            else if (m is ManifestPlugin && m.manifest != (installed[id] as? ManifestPlugin)?.manifest) m.dispatch(PluginStage.UPDATE)
            if (options[id] != s.pluginOptions[id]) m.dispatch(PluginStage.CONFIG)
        }
        for (id in active - enabled) {
            now[id]?.dispatch(PluginStage.ENABLE)
            if (session != null) now[id]?.dispatch(PluginStage.SESSION_START)
        }
        installed = now
        enabled = active
        options = s.pluginOptions
    }

    @Synchronized fun sessionChanged(id: String?) {
        if (session == id) return
        if (session != null) enabled.forEach { installed[it]?.dispatch(PluginStage.SESSION_END) }
        session = id
        if (id != null) enabled.forEach { installed[it]?.dispatch(PluginStage.SESSION_START) }
    }
}
