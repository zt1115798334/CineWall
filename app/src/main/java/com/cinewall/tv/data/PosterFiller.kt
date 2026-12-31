package com.cinewall.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * 海报补全：让「有片没图」的卡也能有封面。
 *
 * 触发场景很具体：饭太硬里有一批站点（多是只抓某个老片站的分支）列表整页不带 pic，
 * 这类片并到墙上就是黑格子；FongMi 那种「片单」首页之所以张张有图，
 * 是因为它的数据源本身就带图，而我们是拿多源凑出来的。
 *
 * 做法：拿片名回各站搜一遍，取搜索结果里「名字确实是同一部片」的那条 pic。
 * 不猜、不模糊匹配 —— 搜 `虎胆龙威3` 拿回《虎胆龙威4》的封面，比没图更难解释。
 *
 * 成本控制：一次最多补 [MAX_ITEMS] 部、[CONCURRENCY] 路并发、单次搜索 [PER_SEARCH_MS] 超时，
 * 每站只试前 [SITES_PER_ITEM] 个站。搜不到的记进 [PosterStore] 的 miss 表，不再重复搜。
 */
object PosterFiller {

    private const val MAX_ITEMS = 60
    private const val CONCURRENCY = 6
    private const val PER_SEARCH_MS = 7_000L
    private const val SITES_PER_ITEM = 2

    /** "搜过没图"的记录多久之后允许再搜一次：太短会每轮回搜同一批空手片，太长等于永久拉黑。 */
    private const val MISS_RETRY_MS = 7L * 24 * 3600 * 1000

    /**
     * @return 本轮补到的张数；补到的地址已经写进 [PosterStore]，调用方重新发一次墙即可生效。
     */
    suspend fun fill(cms: CmsClient, missing: List<Pair<TvSite, Vod>>, sites: List<TvSite>): Int {
        val pool = sites.distinctBy { it.key }
        if (pool.isEmpty() || missing.isEmpty()) return 0

        val todo = missing
            .filter { it.second.pic.isBlank() && it.second.name.isNotBlank() }
            .distinctBy { Aggregator.nameKey(it.second.name) }
            .filter {
                val key = Aggregator.nameKey(it.second.name)
                PosterStore.get(key).isBlank() &&
                (!PosterStore.isMiss(key) || PosterStore.missAgeMs(key) > MISS_RETRY_MS)
            }
            .take(MAX_ITEMS)
        if (todo.isEmpty()) return 0

        val gate = Semaphore(CONCURRENCY)
        val added = AtomicInteger(0)

        coroutineScope {
            todo.map { (owner, vod) ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        val key = Aggregator.nameKey(vod.name)
                        val pic = lookup(cms, owner, vod, pool)
                        if (pic.isNotBlank()) {
                            PosterStore.put(key, pic)
                            added.incrementAndGet()
                        } else {
                            PosterStore.markMiss(key)
                        }
                    }
                }
            }.awaitAll()
        }
        return added.get()
    }

    /**
     * 先问「它自己那个站」的详情：列表页为了轻量经常不带图，详情页却基本都有。
     * 这一步命中率最高也最准（同一部片、同一个 id，不会认错）；
     * 详情也空手，才拿片名去别的站搜。
     */
    private suspend fun lookup(cms: CmsClient, owner: TvSite, vod: Vod, sites: List<TvSite>): String {
        if (vod.id.isNotBlank()) {
            val detail = withTimeoutOrNull(PER_SEARCH_MS) {
                runCatching { cms.detail(owner, vod.id) }.getOrNull()
            }
            if (detail != null && detail.pic.isNotBlank()) return detail.pic
        }
        val name = vod.name
        for (site in sites.take(SITES_PER_ITEM)) {
            val page = withTimeoutOrNull(PER_SEARCH_MS) {
                runCatching { cms.search(site, name, 1) }.getOrNull()
            } ?: continue
            val hit = page.list.firstOrNull {
                it.pic.isNotBlank() && Aggregator.sameFilm(it.name, name)
            }
            if (hit != null) return hit.pic
        }
        return ""
    }
}
