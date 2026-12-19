package com.dshwatch.domain.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer

/** 空白的用户输入表示清空。只有未配置过的插件才取包内默认值。 */
fun PluginManifest.defaultOptions() = PluginOptions(
    prompt = if (promptOnly) prompt?.append.orEmpty() else "",
)

/** 用户配置独立于导入的清单保存，插件更新不能直接改动用户的授权。 */
@Serializable
data class PluginOptions(
    val prompt: String = "",
    val promptEnabled: Boolean = true,
    val skillsEnabled: Boolean = true,
    val toolsEnabled: Boolean = true,
    val values: Map<String, String> = emptyMap(),
) {
    companion object {
        const val MAX_PROMPT = 32_000
    }
}

/** 允许 JSON 的布尔值与整数作默认值。持久化时统一成字符串，与表单输入一致。 */
private object SettingDefault : JsonTransformingSerializer<String>(String.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        if (element !is JsonPrimitive || element is JsonNull) {
            throw SerializationException("default 须为文本、布尔值或整数")
        }
        return JsonPrimitive(element.content)
    }
}

@Serializable
data class PluginSetting(
    val id: String = "",
    val title: String = "",
    val type: String = "text",
    @Serializable(with = SettingDefault::class)
    val default: String = "",
    val options: List<String> = emptyList(),
    val min: Int? = null,
    val max: Int? = null,
) {
    fun initialValue(): String = default.ifEmpty {
        when (type) {
            "boolean" -> "false"
            "integer" -> 0.coerceIn(min, max).toString()
            "select" -> options.firstOrNull().orEmpty()
            else -> ""
        }
    }

    fun accepts(value: String): Boolean = when (type) {
        "boolean" -> value == "true" || value == "false"
        "integer" -> value.toIntOrNull()?.let { (min == null || it >= min) && (max == null || it <= max) } == true
        "select" -> value in options
        "text" -> value.length <= 2_000
        else -> false
    }

    internal fun validate(): String? {
        if (!ID.matches(id)) return "id 须为字母开头的 1–48 位字母、数字、下划线、点或短横线。"
        if (title.isBlank() || title.length > 60) return "title 不能为空且最多 60 字。"
        if (type !in TYPES) return "type 只支持 boolean、integer、text 和 select。"
        if (type != "integer" && (min != null || max != null)) return "min 和 max 只适用于整数。"
        if (min != null && max != null && min > max) return "min 不能大于 max。"
        if (type == "select") {
            if (options.size !in 1..32 || options.any { it.isBlank() || it.length > 100 } ||
                options.distinct().size != options.size
            ) return "options 须有 1–32 个不重复的选项，每项 1–100 字。"
        } else if (options.isNotEmpty()) return "options 只适用于 select。"
        if (!accepts(initialValue())) return "default 不符合配置类型或超出允许的范围。"
        return null
    }

    private companion object {
        val ID = Regex("[A-Za-z][A-Za-z0-9_.-]{0,47}")
        val TYPES = setOf("boolean", "integer", "text", "select")
    }
}
