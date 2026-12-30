package com.cinewall.tv.data

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * 容错读取：真实的 CMS 源在同一字段上可能给字符串、数字甚至布尔，
 * 也常见 `vod_id` / `id`、`vod_pic` / `pic` 并存，统一在这里兜住。
 */
internal fun JsonObject.str(vararg keys: String): String {
    for (key in keys) {
        val element = get(key) ?: continue
        if (element.isJsonPrimitive) {
            val primitive = element.asJsonPrimitive
            return when {
                primitive.isString -> primitive.asString
                primitive.isNumber -> primitive.asString
                primitive.isBoolean -> primitive.asBoolean.toString()
                else -> ""
            }
        }
    }
    return ""
}

internal fun JsonObject.intOr(key: String, def: Int = 0): Int {
    val raw = str(key).trim()
    if (raw.isEmpty()) return def
    return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt() ?: def
}

internal fun JsonObject.arr(key: String): JsonArray = (get(key) as? JsonArray) ?: JsonArray()
