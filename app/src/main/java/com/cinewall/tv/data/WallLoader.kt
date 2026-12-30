package com.cinewall.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * 影视墙数据装配：每个站点并发拉首页，首页为空则退一步拉它的第一个分类。
 * 并发是有意的——电视盒子串行拉 5 个源会卡到用户以为死机。
 * 同时把每个站点的分类表带回去，分类页直接复用，省一次请求。
 */
class WallLoader(private val cms: CmsClient = CmsClient()) {

    suspend fun build(sites: List<TvSite>, perRow: Int = 18): WallBuild = coroutineScope {
        val results = sites
            .map { site -> async(Dispatchers.IO) { site to probe(site, perRow) } }
            .awaitAll()

        val classes = LinkedHashMap<String, List<VodClass>>()
        results.forEach { (site, probe) ->
            if (probe.classes.isNotEmpty()) classes[site.key] = probe.classes
        }
        WallBuild(results.mapNotNull { it.second.row }, classes)
    }

    private suspend fun probe(site: TvSite, perRow: Int): Probe {
        val home = runCatching { cms.home(site) }.getOrNull()
            ?: return Probe(null, emptyList())
        if (home.list.isNotEmpty()) {
            return Probe(WallRow(site.name, site, home.list.take(perRow)), home.classes)
        }
        val firstClass = home.classes.firstOrNull() ?: return Probe(null, home.classes)
        val page = runCatching { cms.category(site, firstClass.typeId, 1) }.getOrNull()
            ?: return Probe(null, home.classes)
        if (page.list.isEmpty()) return Probe(null, home.classes)
        return Probe(
            WallRow("${site.name} · ${firstClass.typeName}", site, page.list.take(perRow)),
            home.classes
        )
    }

    private data class Probe(val row: WallRow?, val classes: List<VodClass>)
}
