package com.cinewall.tv.data

import com.google.gson.JsonParser

/** 增强影视墙的返回：行 + 该站点的分类表（分类页要用）。 */
data class ServerWallResult(
    val rows: List<WallRow>,
    val classes: List<VodClass>
)

/**
 * 增强服务（MediaFusion）的整墙接口：
 *
 *   GET <server>/api/v1/tvbox/wall?limit=18
 *   → {"code":1,"classes":[...],"rows":[{"key":"latest","title":"最新入库","items":[...]}]}
 *
 * 与普通 CMS 源的差别是每条自带 `vod_play_from/url` 与 `vod_backdrop`（横版剧照），
 * 所以点海报能直接进详情、详情背景能直接铺剧照，不用二次请求。
 */
class ServerWall(private val cms: CmsClient = CmsClient()) {

    suspend fun load(serverUrl: String, site: TvSite, limit: Int = 18): ServerWallResult? {
        val base = serverUrl.trimEnd('/')
        val text = runCatching { cms.raw("$base/api/v1/tvbox/wall?limit=$limit") }.getOrNull()
            ?: return null
        val root = runCatching { JsonParser.parseString(text) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return null

        val classes = root.arr("classes").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val o = element.asJsonObject
            val id = o.str("type_id", "id")
            if (id.isEmpty()) return@mapNotNull null
            VodClass(id, o.str("type_name", "name").ifEmpty { id })
        }
        val rows = root.arr("rows").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val shelf = element.asJsonObject
            val title = shelf.str("title").ifEmpty { "推荐" }
            val items = shelf.arr("items").mapNotNull { item ->
                if (item.isJsonObject) cms.parseVod(item.asJsonObject) else null
            }
            if (items.isEmpty()) null else WallRow(title, site, items)
        }
        if (rows.isEmpty()) return null
        return ServerWallResult(rows, classes)
    }
}
