package com.dshwatch.ui.screens.settings

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.plugin.*
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.ui.components.*
import com.dshwatch.ui.i18n.AppStrings
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.screens.files.rememberFilePicking
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private fun AppSettings.togglePlugin(id: String, on: Boolean): AppSettings {
    val enabled = pluginsResolved(PluginRegistry.defaultEnabled())
    return copy(enabledPlugins = if (on) enabled + id else enabled - id, pluginsCustomized = true)
}

@Composable
internal fun PluginCenterScreen(settings: AppSettings, update: Update, container: AppContainer, nav: WatchNavigator, s: AppStrings) {
    val scope = rememberCoroutineScope()
    val enabled = settings.pluginsResolved(PluginRegistry.defaultEnabled())
    val all = PluginRegistry.allFor(settings)
    var notice by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberFilePicking()
    SettingCard {
        SettingRow("导入或更新插件", "本地文件、链接或剪贴板 · 新插件默认关闭", "＋", true) { importing = true }
        SettingRow(if (scanning) "正在扫描…" else "扫描工作空间", "读取 plugins/ 目录中的 JSON 清单", "↻") {
            if (!scanning) scope.launch {
                scanning = true
                notice = runCatching {
                    val scan = PluginLoader.scan(container.workspaceStore)
                    container.settingsRepo.updateChecked { it.copy(pluginManifests = scan.manifests) }
                    "已加载 ${scan.manifests.size} 份清单。" + scan.errors.firstOrNull().orEmpty()
                }.getOrElse { "扫描失败，原有清单已保留" }
                scanning = false
            }
        }
        if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall)
    }
    Section("已安装 ${all.size} · 已开启 ${all.count { it.id in enabled }}")
    SettingCard {
        all.sortedBy { it !is ManifestPlugin }.forEach { plugin ->
            val m = (plugin as? ManifestPlugin)?.manifest
            val title = plugin.displayName ?: s.pluginTitle(plugin.id)
            SwitchRow(title, plugin.displayDesc ?: s.pluginDesc(plugin.id), plugin.id in enabled) { on ->
                update { it.togglePlugin(plugin.id, on) }
            }
            SettingRow(if (m == null) "运行记录" else "配置与权限", m?.let { PluginDiagnostics.status(it, settings) }, "›", true) {
                nav.push(Screen.SettingsGroup(SettingsGroups.PLUGIN_DETAIL + plugin.id))
            }
        }
    }
    if (settings.importedPlugins.isNotEmpty() || settings.pluginsCustomized) {
        Spacer(Modifier.height(6.dp))
        SettingCard {
            if (settings.importedPlugins.isNotEmpty()) SettingRow("移除导入的插件", "同步移除配置和文档", "－") { removing = true }
            if (settings.pluginsCustomized) SettingRow("恢复默认开关", "保留已填写的配置", "↺") {
                update { it.copy(pluginsCustomized = false, enabledPlugins = emptySet()) }
            }
        }
    }
    if (importing) PluginImportDialog(
        workspace = container.workspaceStore, picked = picked, onPickedConsumed = { picked = null },
        onBrowse = {
            importing = false
            picker.pick(mime = "*/*", filter = { isPluginFile(it.name) }) { uri -> picked = uri; importing = true }
        },
        onDismiss = { importing = false },
        onImported = { m ->
            container.settingsRepo.updateChecked { current ->
                val remaining = current.importedPlugins.filterNot { it.id == m.id }
                require(remaining.size < PluginRegistry.MAX_MANIFESTS) { "插件已达上限，请先移除一个。" }
                current.copy(importedPlugins = remaining + m)
            }
            notice = "已安装 ${m.name}。" + when {
                m.presets.isNotEmpty() -> "启用插件后，可在对话预设中选择随包的 ${m.presets.size} 条预设。"
                m.isPromptOnly -> "请在配置与权限中填写提示词并启用。"
                else -> "资源校验完成。"
            }
        },
    )
    if (removing) PluginRemoveDialog(settings.importedPlugins, onDismiss = { removing = false }, onRemove = { m ->
        removing = false
        scope.launch {
            notice = runCatching {
                PluginResourceStore.uninstall(container.workspaceStore, m) {
                    container.settingsRepo.updateChecked { current ->
                        current.copy(importedPlugins = current.importedPlugins.filterNot { it.id == m.id },
                            pluginOptions = current.pluginOptions - m.id, enabledPlugins = current.enabledPlugins - m.id)
                    }
                }
                "已移除 ${m.name}"
            }.getOrElse { "移除失败，请检查存储并重试。" }
        }
    })
}

@Composable
private fun Section(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp))
}

@Composable
internal fun PluginDetails(id: String, settings: AppSettings, container: AppContainer) {
    val plugin = PluginRegistry.allFor(settings).firstOrNull { it.id == id }
    if (plugin == null) { Text("插件已移除"); return }
    val m = (plugin as? ManifestPlugin)?.manifest
    val scope = rememberCoroutineScope()
    val conversation by container.engine.conversation.collectAsStateWithLifecycle()
    val events by PluginDiagnostics.events.collectAsStateWithLifecycle()
    val enabled = id in settings.pluginsResolved(PluginRegistry.defaultEnabled())
    SettingCard {
        SwitchRow(plugin.displayName ?: id, m?.version, enabled) { on ->
            scope.launch { container.settingsRepo.update { it.togglePlugin(id, on) } }
        }
        if (m != null) {
            val scene = conversation?.scene.orEmpty()
            SettingRow("当前状态", if (!Scenes.usesAgent(scene)) "当前场景跳过插件追加提示词" else PluginDiagnostics.status(m, settings))
        }
    }
    if (m != null) {
        PluginForm(m, settings, container)
        Section("兼容性报告")
        SettingCard {
            Text(PluginCompatibility.of(m).summary, style = MaterialTheme.typography.bodySmall)
            if (!m.isPromptOnly && m.skills.isNotEmpty()) {
                var count by remember(m) { mutableStateOf<Int?>(null) }
                LaunchedEffect(m) { count = PluginResourceStore.verify(container.workspaceStore, m) }
                SettingRow("文档校验", count?.let { "$it / ${m.skills.size} 份可读" + if (it < m.skills.size) "，请重新导入完整包" else "" } ?: "校验中…")
            }
        }
    }
    Section("最近运行记录 · 仅本次启动")
    val format = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
    SettingCard {
        val recent = events.filter { it.pluginId == id }.take(12)
        if (recent.isEmpty()) Text("暂无记录", style = MaterialTheme.typography.bodySmall)
        recent.forEach { Text("${format.format(Date(it.time))}  ${it.message}", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun PluginForm(m: PluginManifest, settings: AppSettings, container: AppContainer) {
    val scope = rememberCoroutineScope()
    val saved = settings.pluginOptions[m.id] ?: m.defaultOptions()
    var draft by remember(m, saved) { mutableStateOf(saved) }
    var feedback by remember(m) { mutableStateOf("") }
    var preview by remember(m) { mutableStateOf(false) }
    val fields = if (m.isPromptOnly) emptyList() else m.settingsSchema
    Section("权限和配置")
    SettingCard {
        SwitchRow("提示词", "普通对话每轮追加，配置会发送给当前模型，请勿填写密钥。", draft.promptEnabled) {
            draft = draft.copy(promptEnabled = it)
        }
        if (!m.isPromptOnly && m.skills.isNotEmpty()) SwitchRow("按需读取文档", checked = draft.skillsEnabled) {
            draft = draft.copy(skillsEnabled = it)
        }
        if (!m.isPromptOnly && m.tools != null) SwitchRow("应用工具限制", "只允许收紧工具范围或审批", draft.toolsEnabled) {
            draft = draft.copy(toolsEnabled = it)
        }
        TextRow("自定义提示词", draft.prompt, { value ->
            if (value.length <= PluginOptions.MAX_PROMPT) draft = draft.copy(prompt = value)
            else feedback = "提示词最多 ${PluginOptions.MAX_PROMPT} 字"
        }, placeholder = "例如：请先给出结论，再分步解释", singleLine = false, modifier = Modifier.heightIn(max = 180.dp))
        Text("${draft.prompt.length} / ${PluginOptions.MAX_PROMPT}", style = MaterialTheme.typography.labelSmall)
        fields.forEach { field ->
            val value = draft.values[field.id] ?: field.initialValue()
            fun change(next: String) { draft = draft.copy(values = draft.values + (field.id to next)) }
            when (field.type) {
                "boolean" -> SwitchRow(field.title, checked = value.toBoolean()) { change(it.toString()) }
                "select" -> SettingRow(field.title, value, "切换") {
                    change(field.options[(field.options.indexOf(value) + 1) % field.options.size])
                }
                else -> TextRow(field.title, value, { if (it.length <= 2000) change(it) },
                    keyboardType = if (field.type == "integer") KeyboardType.Number else KeyboardType.Text)
            }
        }
        val invalid = fields.firstOrNull { !it.accepts(draft.values[it.id] ?: it.initialValue()) }
        SettingRow("保存配置", invalid?.let { "请检查 ${it.title} 的取值" } ?: if (saved != draft) "尚未保存，保存后下一轮生效" else feedback, "✓") {
            if (invalid == null) scope.launch {
                feedback = runCatching { container.settingsRepo.setPluginOptions(m.id, draft); "已保存" }
                    .getOrElse { "保存失败，请检查配置或存储空间。" }
            }
        }
        if (feedback.isNotBlank() && saved != draft) Text(feedback, style = MaterialTheme.typography.bodySmall)
        SettingRow("预览提示词", "按当前草稿预览，不影响开关", if (preview) "收起" else "展开") { preview = !preview }
        if (preview) Text(PluginDiagnostics.preview(m, settings, draft).ifBlank { "当前无追加内容" }, style = MaterialTheme.typography.bodySmall)
        SettingRow("恢复默认配置", "保存后生效", "↺") { draft = m.defaultOptions(); feedback = "" }
    }
}
