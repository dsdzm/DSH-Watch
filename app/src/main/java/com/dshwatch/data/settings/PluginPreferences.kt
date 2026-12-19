package com.dshwatch.data.settings

import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.plugin.PluginManifest
import com.dshwatch.domain.plugin.PluginOptions

/** 导入清单的优先级与 PluginRegistry 一致。 */
private fun AppSettings.manifestFor(id: String): PluginManifest? =
    importedPlugins.firstOrNull { it.id == id } ?: pluginManifests.firstOrNull { it.id == id }

private fun PluginOptions.forManifest(manifest: PluginManifest): PluginOptions {
    val fields = manifest.settingsSchema.associateBy { it.id }
    return copy(
        prompt = prompt.take(PluginOptions.MAX_PROMPT),
        values = values.filter { (id, value) -> fields[id]?.accepts(value) == true },
    )
}

/** 使用 DataStore 事务中的最新清单，避免卸载后旧表单再次写入。 */
internal fun AppSettings.withPluginOptions(id: String, options: PluginOptions): AppSettings {
    val manifest = manifestFor(id) ?: return this
    return copy(pluginOptions = pluginOptions + (id to options.forManifest(manifest)))
}

/** 插件变更与清理同一次落盘。更新保留有效选项，卸载清掉授权和配置。 */
internal fun AppSettings.reconcilePluginOptions(previous: AppSettings): AppSettings {
    if (importedPlugins == previous.importedPlugins && pluginManifests == previous.pluginManifests) return this
    val removed = (previous.importedPlugins + previous.pluginManifests).map { it.id }
        .filterTo(mutableSetOf()) { manifestFor(it) == null }
    val options = (pluginOptions - removed).mapValues { (id, value) ->
        manifestFor(id)?.let { value.forManifest(it) } ?: value
    }
    return copy(pluginOptions = options, enabledPlugins = enabledPlugins - removed)
}
