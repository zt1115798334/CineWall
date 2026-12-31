package com.cinewall.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 配置落盘缓存：上次解析出的站点表、解析接口、spider 清单、海报代理。
 *
 * 为什么需要它：`configUrl` 一般是外面那台中转/导航页，实测冷启动拉一次 1–3 秒（302 跳转 + HTML + 二次拉取），
 * 这段时间里分类页点不了、分享页线路也解不了。把上次的结果留在本地，启动时先装配，
 * 墙和站点立刻可用，HTTP 回来再覆盖——用户感知到的就是「一打开就有东西」。
 *
 * 只缓存**解析结果**，不缓存配置原文：原文是别人的、随时会变，缓存它反而会造成"改了地址还是老站"。
 */
object ConfigCache {

    private const val FILE = "config-cache.json"

    private fun file(context: Context) = File(context.filesDir, FILE)

    fun save(context: Context, loaded: LoadedConfig) {
        if (loaded.sites.isEmpty() && loaded.spiderSources.isEmpty()) return
        runCatching {
            val siteArr = JSONArray()
            loaded.sites.forEach { site ->
                val o = JSONObject()
                    .put("key", site.key).put("name", site.name).put("api", site.api)
                    .put("type", site.type).put("searchable", site.searchable)
                    .put("spiderApi", site.spiderApi).put("ext", site.ext)
                    .put("jarUrl", site.jarUrl).put("jarMd5", site.jarMd5)
                    .put("filtersText", site.filtersText)
                if (site.header.isNotEmpty()) {
                    val h = JSONObject()
                    site.header.forEach { (k, v) -> h.put(k, v) }
                    o.put("header", h)
                }
                siteArr.put(o)
            }
            val spiderArr = JSONArray()
            loaded.spiderSources.forEach { spider ->
                spiderArr.put(
                    JSONObject()
                        .put("key", spider.key).put("name", spider.name)
                        .put("className", spider.className).put("spiderUrl", spider.spiderUrl)
                        .put("md5", spider.md5).put("ext", spider.ext)
                        .put("filtersText", spider.filtersText)
                )
            }
            val parseArr = JSONArray()
            loaded.parses.forEach { parse ->
                parseArr.put(
                    JSONObject()
                        .put("name", parse.name).put("type", parse.type)
                        .put("url", parse.url).put("ext", parse.ext)
                )
            }
            val root = JSONObject()
                .put("sites", siteArr)
                .put("spiders", spiderArr)
                .put("parses", parseArr)
                .put("note", loaded.note)
                .put("imgTemplate", loaded.imgProxy.template)
                .put("imgWidth", loaded.imgProxy.width)
                .put("imgBackdrop", loaded.imgProxy.backdropWidth)
                .put("savedAt", System.currentTimeMillis())
            file(context).writeText(root.toString())
        }
    }

    fun load(context: Context): LoadedConfig? {
        val f = file(context)
        if (!f.isFile || f.length() < 16) return null
        return runCatching {
            val root = JSONObject(f.readText())
            val sites = mutableListOf<TvSite>()
            val siteArr = root.optJSONArray("sites") ?: JSONArray()
            for (i in 0 until siteArr.length()) {
                val o = siteArr.optJSONObject(i) ?: continue
                val api = o.optString("api")
                val key = o.optString("key")
                if (api.isBlank() && key.isBlank()) continue
                val header = mutableMapOf<String, String>()
                o.optJSONObject("header")?.let { h -> h.keys().forEach { k -> header[k] = h.optString(k) } }
                sites += TvSite(
                    key = key.ifBlank { api },
                    name = o.optString("name").ifBlank { key },
                    api = api,
                    type = o.optInt("type", 1),
                    searchable = o.optBoolean("searchable", true),
                    header = header,
                    spiderApi = o.optString("spiderApi"),
                    ext = o.optString("ext"),
                    jarUrl = o.optString("jarUrl"),
                    jarMd5 = o.optString("jarMd5"),
                    filtersText = o.optString("filtersText")
                )
            }
            val spiders = mutableListOf<SpiderSource>()
            val spiderArr = root.optJSONArray("spiders") ?: JSONArray()
            for (i in 0 until spiderArr.length()) {
                val o = spiderArr.optJSONObject(i) ?: continue
                val className = o.optString("className")
                if (className.isBlank()) continue
                spiders += SpiderSource(
                    key = o.optString("key").ifBlank { className },
                    name = o.optString("name").ifBlank { className },
                    className = className,
                    spiderUrl = o.optString("spiderUrl"),
                    md5 = o.optString("md5"),
                    ext = o.optString("ext"),
                    filtersText = o.optString("filtersText")
                )
            }
            val parses = mutableListOf<ParseApi>()
            val parseArr = root.optJSONArray("parses") ?: JSONArray()
            for (i in 0 until parseArr.length()) {
                val o = parseArr.optJSONObject(i) ?: continue
                val url = o.optString("url")
                if (url.isBlank()) continue
                parses += ParseApi(
                    name = o.optString("name").ifBlank { "解析" },
                    type = o.optInt("type", 0),
                    url = url,
                    ext = o.optString("ext")
                )
            }
            LoadedConfig(
                sites = sites,
                imgProxy = ImgProxy(
                    template = root.optString("imgTemplate"),
                    width = root.optInt("imgWidth", 480),
                    backdropWidth = root.optInt("imgBackdrop", 780)
                ),
                note = root.optString("note"),
                spiderSources = spiders,
                parses = parses
            )
        }.getOrNull()
    }
}
