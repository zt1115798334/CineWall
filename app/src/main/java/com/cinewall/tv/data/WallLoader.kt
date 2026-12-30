package com.cinewall.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * 影视墙数据装配：每个站点并发拉首页，首页为空则退一步拉它的第一个分类。
 * 并发是有意的——电视盒子串行拉 5 个源会卡到用户以为死机。
 */
class WallLoader(private val cms: CmsClient = CmsClient()) {

    suspend fun buildRows(sites: List<TvSite>, perRow: Int = 18): List<WallRow> = coroutineScope {
        sites
            .map { site -> async(Dispatchers.IO) { rowOf(site, perRow) } }
            .awaitAll()
            .filterNotNull()
    }

    private suspend fun rowOf(site: TvSite, perRow: Int): WallRow? {
        val home = runCatching { cms.home(site) }.getOrNull()
        if (home != null && home.list.isNotEmpty()) {
            return WallRow(site.name, site, home.list.take(perRow))
        }
        val firstClass = home?.classes?.firstOrNull() ?: return null
        val page = runCatching { cms.category(site, firstClass.typeId, 1) }.getOrNull() ?: return null
        if (page.list.isEmpty()) return null
        return WallRow("${site.name} · ${firstClass.typeName}", site, page.list.take(perRow))
    }
}
