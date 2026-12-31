package com.cinewall.tv.data

import com.google.gson.JsonParser
import org.json.JSONObject

/**
 * TVBox 分类筛选（`filters`）。
 *
 * 配置里每个站点可能带一段 `filters`：
 * ```
 * "filters": {"1": [
 *   {"key": "area", "name": "地区", "value": [{"n":"全部","v":""},{"n":"大陆","v":"大陆"}]},
 *   {"key": "year", "name": "年份", "value": [{"n":"全部","v":""},{"n":"2024","v":"2024"}]}
 * ]}
 * ```
 * 客户端把这一坨渲染成筛选条，选中结果拼成 `{"area":"大陆","year":"2024"}`：
 *  - HTTP CMS 站点发 `f=<json>`；
 *  - spider 站点打断 `categoryContent(tid, pg, filter, extend)` 的 `extend`。
 *
 * 影视仓分类页那排「地区/年份/类型」就是这套东西，不做就等于少一半可用性。
 */
data class FilterValue(val n: String, val v: String)

data class FilterGroup(val key: String, val name: String, val values: List<FilterValue>) {
    /** 第一项通常是「全部」，值为空串，用它判断当前是否已经选了具体值。 */
    val allValue: String get() = values.firstOrNull()?.v.orEmpty()
}

object Filters {

    fun parse(filtersText: String, typeId: String): List<FilterGroup> {
        if (filtersText.isBlank() || typeId.isBlank()) return emptyList()
        val root = runCatching { JsonParser.parseString(filtersText) }.getOrNull() ?: return emptyList()
        if (!root.isJsonObject) return emptyList()
        val node = root.asJsonObject.get(typeId) ?: return emptyList()
        if (!node.isJsonArray) return emptyList()
        return node.asJsonArray.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val o = element.asJsonObject
            val key = o.get("key")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (key.isEmpty()) return@mapNotNull null
            val name = o.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val values = o.get("value")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { v ->
                if (!v.isJsonObject) return@mapNotNull null
                val vo = v.asJsonObject
                val label = vo.get("n")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                val value = vo.get("v")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                FilterValue(label, value)
            }.orEmpty()
            if (values.isEmpty()) return@mapNotNull null
            FilterGroup(key, name.ifEmpty { key }, values)
        }
    }

    /** 选中项 → 请求用的 JSON（只保留有值的项，空值等于「全部」不发给源站）。 */
    fun toJson(selected: Map<String, String>): String {
        val obj = JSONObject()
        selected.forEach { (k, v) -> if (v.isNotBlank()) obj.put(k, v) }
        return if (obj.length() == 0) "" else obj.toString()
    }

    /** 给 UI 用的一句话摘要，例如「地区 大陆 · 年份 2024」。 */
    fun summary(selected: Map<String, String>): String =
        selected.entries.filter { it.value.isNotBlank() }.joinToString(" · ") { "${it.key} ${it.value}" }
}
