package com.cinewall.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * 跨站点搜索：并发请求所有 searchable 站点，再按标题归一化去重。
 * 同一部片在多个源出现时只保留一条，优先保留有海报的那条。
 */
class SearchLoader(private val cms: CmsClient = CmsClient()) {

    suspend fun search(sites: List<TvSite>, keyword: String, limitPerSite: Int = 20): List<SourcedVod> =
        coroutineScope {
            sites
                .filter { it.searchable }
                .map { site ->
                    async(Dispatchers.IO) {
                        runCatching { cms.search(site, keyword, 1) }.getOrNull()
                            ?.list
                            ?.take(limitPerSite)
                            ?.map { SourcedVod(it, site) }
                            .orEmpty()
                    }
                }
                .awaitAll()
                .flatten()
                .dedupe()
        }

    private fun List<SourcedVod>.dedupe(): List<SourcedVod> {
        val map = LinkedHashMap<String, SourcedVod>()
        for (item in this) {
            val key = normalize(item.vod)
            val existing = map[key]
            if (existing == null) {
                map[key] = item
            } else if (existing.vod.pic.isBlank() && item.vod.pic.isNotBlank()) {
                map[key] = item
            }
        }
        return map.values.toList()
    }

    private fun normalize(vod: Vod): String {
        val name = vod.name.lowercase()
            .replace(Regex("\\s+"), "")
            .replace(Regex("[·:：~!！?？,，.。'\"“”（）()《》<>\\[\\]【】\\-—]"), "")
        val year = vod.year.take(4)
        return "$name|$year"
    }
}
