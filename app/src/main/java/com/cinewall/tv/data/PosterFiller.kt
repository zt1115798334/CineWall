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

    private const val MAX_ITEMS = 300
    private const val CONCURRENCY = 10
    private const val PER_SEARCH_MS = 7_000L
    private const val SITES_PER_ITEM = 2

    /** 站内全都空手时的外部兜底：豆瓣的联想接口，TVBox 圈里最常用的免费图源。 */
    private const val DOUBAN_SUGGEST = "https://movie.douban.com/j/subject_suggest?q="
    private const val UA_CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Safari/537.36"

    private val doubanHttp by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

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
        // 采集站常把标签贴在片名上（`【国剧】明日乐园.更12`），拿整串去搜必然零结果。
        // 所以先搜「人话片名」，再不济才用原名再试一次。
        val queries = listOf(Aggregator.cleanName(name), name).distinct().filter { it.isNotBlank() }
        // 豆瓣先试：那批「全站都不带图」的新剧只有它有，而且比逐站搜索快得多
        for (q in queries) {
            val db = douban(q)
            if (db.isNotBlank()) {
                android.util.Log.d("CineWallPoster", "豆瓣命中 $q")
                return db
            }
        }
        for (q in queries) {
            for (site in sites.take(SITES_PER_ITEM)) {
                val page = withTimeoutOrNull(PER_SEARCH_MS) {
                    runCatching { cms.search(site, q, 1) }.getOrNull()
                } ?: continue
                val hit = page.list.firstOrNull {
                    it.pic.isNotBlank() && Aggregator.sameFilm(it.name, name)
                }
                if (hit != null) return hit.pic
            }
        }
        android.util.Log.d("CineWallPoster", "无图 $name（站内+豆瓣都没找到）")
        return ""
    }

    /**
     * 外部兜底：豆瓣联想接口。
     *
     * 只为了那批「全站都不带图、站内搜索也空手」的新剧（`云初令` `欢迎来龙餐馆` 这类），
     * 它们是墙上仅剩的黑格子。命中条件仍然是「片名确实一样」，宁可留黑格也不贴错片。
     * 接口不通就返回空，由调用方记 miss，绝不拖慢整轮补图。
     */
    private suspend fun douban(name: String): String = withTimeoutOrNull(PER_SEARCH_MS) {
        val q = java.net.URLEncoder.encode(name, "UTF-8")
        val req = okhttp3.Request.Builder()
            .url(DOUBAN_SUGGEST + q)
            .header("User-Agent", UA_CHROME)
            .header("Referer", PosterUrl.DEFAULT_REFERER)
            .build()
        val body = runCatching {
            doubanHttp.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull() ?: run {
            android.util.Log.w("CineWallPoster", "豆瓣请求失败 $name")
            return@withTimeoutOrNull ""
        }
        val arr = runCatching { org.json.JSONArray(body) }.getOrNull() ?: return@withTimeoutOrNull ""
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title")
            val pic = o.optString("img")
            if (pic.isBlank()) continue
            // doubanio 防盗链只认 movie.douban.com 这个 Referer，把要求写进地址后缀，
            // 交给 PosterUrl 拆成请求头（这也是 TVBox 图床的通用写法）
            if (Aggregator.sameFilm(title, name)) {
                return@withTimeoutOrNull "$pic@Referer=https://movie.douban.com/"
            }
        }
        ""
    }.let { it ?: "" }
}
