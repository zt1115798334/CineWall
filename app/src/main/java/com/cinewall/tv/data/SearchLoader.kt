package com.cinewall.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 跨站点搜索：并发请求所有 searchable 站点，再按标题归一化去重。
 * 同一部片在多个源出现时只保留一条，优先保留有海报的那条。
 */
class SearchLoader(private val cms: CmsClient = CmsClient()) {

    /**
     * @param timeoutMs 单站超时（毫秒），0 表示不限。聚合页要「先出结果、慢站后补」，
     *                  不能因为一个 60 秒的 spider 站把整页卡住。
     */
    suspend fun search(
        sites: List<TvSite>,
        keyword: String,
        limitPerSite: Int = 20,
        timeoutMs: Long = 0L
    ): List<SourcedVod> =
        coroutineScope {
            sites
                .filter { it.searchable }
                .map { site ->
                    async(Dispatchers.IO) {
                        val page = if (timeoutMs > 0L) {
                            withTimeoutOrNull(timeoutMs) {
                                runCatching { cms.search(site, keyword, 1) }.getOrNull()
                            }
                        } else {
                            runCatching { cms.search(site, keyword, 1) }.getOrNull()
                        }
                        page?.list
                            ?.take(limitPerSite)
                            ?.map { SourcedVod(it, site) }
                            .orEmpty()
                    }
                }
                .awaitAll()
                .flatten()
                .dedupe()
                .rank(keyword)
        }

    /**
     * 结果排序：能直接播 > 有海报 > 名字命中关键词 > 年份新。
     * 以前是「谁先回来谁在前」，慢站的结果永远压在最后，用户以为没搜到——
     * 而最上面那几部往往点进去是空壳。
     */
    /** 给「渐进式搜索」复用：一堆散着回来的结果也要按同一套规则去重、排序。 */
    fun arrange(list: List<SourcedVod>, keyword: String): List<SourcedVod> =
        list.dedupe().rank(keyword)

    private fun List<SourcedVod>.rank(keyword: String): List<SourcedVod> {
        val kw = keyword.trim().lowercase()
        return sortedWith(
            compareByDescending<SourcedVod> { it.vod.playUrl.isNotBlank() }
                .thenByDescending { it.vod.pic.isNotBlank() }
                .thenByDescending { if (kw.isEmpty()) 1 else if (it.vod.name.lowercase().contains(kw)) 1 else 0 }
                .thenByDescending { it.vod.year.orEmpty() }
        )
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
