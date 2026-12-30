package com.cinewall.tv.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 解析 TVBox 配置。真实世界的饭太硬一类地址常见三种形态：
 *  1. 单仓：{"sites":[{...}]}
 *  2. 多仓：{"urls":[{"url":"https://.../xxx.json","name":"仓库名"}]}  → 需要二次拉取
 *  3. 两者混合：多仓里再套 sites
 * 只保留 type 0/1（HTTP CMS），type>=3 的 jar/JS 源本版本不支持，直接跳过。
 */
class ConfigLoader(private val cms: CmsClient = CmsClient()) {

    suspend fun load(url: String): List<TvSite> {
        val out = LinkedHashMap<String, TvSite>()
        collect(url, out, 0)
        return out.values.toList()
    }

    private suspend fun collect(url: String, out: MutableMap<String, TvSite>, depth: Int) {
        if (depth > 2) return
        val text = runCatching { cms.raw(url) }.getOrNull() ?: return
        val obj = runCatching { JsonParser.parseString(text) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return

        parseSites(obj).forEach { out[it.key] = it }

        obj.arr("urls").forEach { element ->
            val child = when {
                element.isJsonPrimitive -> element.asString
                element.isJsonObject -> element.asJsonObject.str("url")
                else -> ""
            }
            if (child.isNotEmpty()) {
                val absolute = if (child.startsWith("http")) child else resolve(url, child)
                if (absolute != url) collect(absolute, out, depth + 1)
            }
        }
    }

    private fun parseSites(obj: JsonObject): List<TvSite> =
        obj.arr("sites").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val o = element.asJsonObject
            val api = o.str("api")
            val type = o.intOr("type", 1)
            if (api.isEmpty() || type > 2) return@mapNotNull null
            val key = o.str("key").ifEmpty { api }
            val header = mutableMapOf<String, String>()
            val headerElement = o.get("header")
            if (headerElement != null && headerElement.isJsonObject) {
                headerElement.asJsonObject.entrySet().forEach { (k, v) ->
                    if (v.isJsonPrimitive) header[k] = v.asString
                }
            }
            TvSite(
                key = key,
                name = o.str("name").ifEmpty { key },
                api = api,
                type = type,
                searchable = o.intOr("searchable", 1) != 0,
                header = header
            )
        }

    private fun resolve(base: String, relative: String): String {
        val httpUrl = base.toHttpUrlOrNull() ?: return relative
        return httpUrl.resolve(relative)?.toString() ?: relative
    }
}
