package com.cinewall.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 影视墙落盘缓存。
 *
 * 「加载慢」在用户眼里不是瀑布流慢，而是**打开 App 后十几秒对着空屏**。
 * 真正能治这个观感的是：上次的墙先摆出来（0 延迟），后台再刷新替换。
 * 体积很小（几十 KB），存文件而不是 SharedPreferences（不必进内存快照）。
 */
object WallCache {

    private const val FILE = "wall-cache.json"

    private fun file(context: Context) = File(context.filesDir, FILE)

    fun save(context: Context, rows: List<WallRow>) {
        if (rows.isEmpty()) return
        runCatching {
            val arr = JSONArray()
            rows.forEach { row ->
                val site = JSONObject()
                    .put("key", row.site.key)
                    .put("name", row.site.name)
                    .put("api", row.site.api)
                    .put("type", row.site.type)
                    .put("spiderApi", row.site.spiderApi)
                    .put("ext", row.site.ext)
                    .put("jarUrl", row.site.jarUrl)
                    .put("jarMd5", row.site.jarMd5)
                val items = JSONArray()
                row.items.forEach { v ->
                    items.put(
                        JSONObject()
                            .put("id", v.id).put("name", v.name)
                            .put("pic", v.pic).put("backdrop", v.backdrop)
                            .put("remarks", v.remarks).put("year", v.year)
                            .put("area", v.area).put("actor", v.actor)
                            .put("director", v.director).put("content", v.content)
                            .put("playFrom", v.playFrom).put("playUrl", v.playUrl)
                            .put("typeName", v.typeName).put("score", v.score)
                            .put("sourceCount", v.sourceCount).put("sourceNames", v.sourceNames)
                            .put("sourceKeys", JSONArray(v.sourceKeys))
                    )
                }
                arr.put(
                    JSONObject()
                        .put("title", row.title)
                        .put("aggregate", row.aggregate)
                        // typeId 要一起落盘：冷启动后首页「加载更多」靠它继续翻页，
                        // 丢了就只能先等后台把首页重新抓一遍。
                        .put("typeId", row.typeId)
                        .put("site", site)
                        .put("items", items)
                )
            }
            file(context).writeText(arr.toString())
        }
    }

    fun load(context: Context): List<WallRow> {
        val f = file(context)
        if (!f.isFile || f.length() < 32) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val s = o.optJSONObject("site") ?: return@mapNotNull null
                val site = TvSite(
                    key = s.optString("key"),
                    name = s.optString("name"),
                    api = s.optString("api"),
                    type = s.optInt("type", 1),
                    spiderApi = s.optString("spiderApi"),
                    ext = s.optString("ext"),
                    jarUrl = s.optString("jarUrl"),
                    jarMd5 = s.optString("jarMd5")
                )
                val srcItems = o.optJSONArray("items") ?: JSONArray()
                val items = (0 until srcItems.length()).mapNotNull { j ->
                    val v = srcItems.optJSONObject(j) ?: return@mapNotNull null
                    Vod(
                        id = v.optString("id"),
                        name = v.optString("name"),
                        pic = v.optString("pic"),
                        backdrop = v.optString("backdrop"),
                        remarks = v.optString("remarks"),
                        year = v.optString("year"),
                        area = v.optString("area"),
                        actor = v.optString("actor"),
                        director = v.optString("director"),
                        content = v.optString("content"),
                        playFrom = v.optString("playFrom"),
                        playUrl = v.optString("playUrl"),
                        typeName = v.optString("typeName"),
                        score = v.optString("score"),
                        sourceCount = v.optInt("sourceCount", 0),
                        sourceNames = v.optString("sourceNames"),
                        sourceKeys = v.optJSONArray("sourceKeys")?.let { k ->
                            (0 until k.length()).map { k.optString(it) }.filter { it.isNotBlank() }
                        } ?: emptyList()
                    )
                }
                WallRow(
                    title = o.optString("title"),
                    site = site,
                    items = items,
                    aggregate = o.optBoolean("aggregate", false),
                    typeId = o.optString("typeId")
                )
            }.filter { it.items.isNotEmpty() }
        }.getOrDefault(emptyList())
    }

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
