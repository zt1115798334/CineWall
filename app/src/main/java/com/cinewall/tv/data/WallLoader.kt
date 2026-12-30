package com.cinewall.tv.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 影视墙数据装配：每个站点并发拉首页，首页为空则退一步拉它的第一个分类。
 * 并发是有意的——电视盒子串行拉 5 个源会卡到用户以为死机。
 * 同时把每个站点的分类表带回去，分类页直接复用，省一次请求。
 *
 * 每次请求都有超时上限：饭太硬那种 99 站接口里只要有一个站挂住不复，整面墙就永远转不动，
 * 用户看到的就是"一直加载"。超时后该站只是没有货架，不影响其它站。
 *
 * type 3（Java Spider）站点另有两道闸：
 *  - **限量**：99 个 spider 站全跑一遍不现实，加固包首帧解包 + 各站自带的网络请求，
 *    并发 99 个时实测单站要 30s 以上，墙直接 0 行。只取前 [SPIDER_LIMIT] 个出墙。
 *  - **分批**：spider 站在同一批里并发会互相抢 CPU/网络，按 [SPIDER_BATCH] 分组串行推进，
 *    单站耗时反而更短。
 */
class WallLoader(private val cms: CmsClient = CmsClient()) {

    companion object {
        /** HTTP CMS 单站超时。 */
        private const val HTTP_TIMEOUT_MS = 25_000L

        /** spider 单站超时：加固包首帧要解包并 load 一个 .so，比 HTTP 慢得多。 */
        private const val SPIDER_TIMEOUT_MS = 45_000L

        /** 参与影视墙的 spider 站上限（用户从饭太硬里挑的站通常在头几个）。 */
        private const val SPIDER_LIMIT = 8

        /** 一批里同时跑几个 spider 站。 */
        private const val SPIDER_BATCH = 4

        /**
         * 走完整首页、负责提供分类 chip 的 spider 站数量。
         */
        private const val SPIDER_CLASS_CARRIER = 2

        private const val TAG = "WallLoader"
    }

    suspend fun build(sites: List<TvSite>, perRow: Int = 18): WallBuild = coroutineScope {
        val http = sites.filter { !it.isSpider }
        val spiders = sites.filter { it.isSpider }.take(SPIDER_LIMIT)

        // HTTP 站点彼此独立、单次请求轻，直接全并发。
        val httpProbes = http.map { site -> async(Dispatchers.IO) { probe(site, perRow) } }.awaitAll()

        // spider 站点分批推进，批内并发。
        // 头 [SPIDER_CLASS_CARRIER] 个站点走完整首页：影视墙旁边那排分类 chip 需要它们的分类表，
        // 否则首页推荐这条轻路径只带 list，分类页会变空。
        val spiderProbes = spiders.withIndex().chunked(SPIDER_BATCH).flatMap { batch ->
            batch.map { (index, site) ->
                async(Dispatchers.IO) { probe(site, perRow, wantClasses = index < SPIDER_CLASS_CARRIER) }
            }.awaitAll()
        }

        val results = httpProbes + spiderProbes
        val classes = LinkedHashMap<String, List<VodClass>>()
        results.forEach { probe ->
            if (probe.classes.isNotEmpty()) classes[probe.site.key] = probe.classes
        }
        WallBuild(results.mapNotNull { it.row }, classes)
    }

    private suspend fun probe(site: TvSite, perRow: Int, wantClasses: Boolean = false): Probe {
        val timeout = timeoutFor(site)

        // spider 站先走「首页推荐」这一条轻路径，失败再退回完整首页。
        if (site.isSpider && !wantClasses) {
            val video = runCatching {
                withTimeoutOrNull(timeout) { cms.homeVideo(site) }
            }.getOrNull()
            if (video != null && video.list.isNotEmpty()) {
                return Probe(site, WallRow(site.name, site, video.list.take(perRow)), video.classes)
            }
        }

        val home = homeOf(site, timeout) ?: return Probe(site, null, emptyList())
        val resolved = home.second
        val page = home.first
        if (page.list.isNotEmpty()) {
            return Probe(resolved, WallRow(site.name, resolved, page.list.take(perRow)), page.classes)
        }
        val firstClass = page.classes.firstOrNull() ?: return Probe(resolved, null, page.classes)
        val sub = runCatching {
            withTimeoutOrNull(timeout) { cms.category(resolved, firstClass.typeId, 1) }
        }.getOrNull()
        if (sub == null || sub.list.isEmpty()) return Probe(resolved, null, page.classes)
        return Probe(
            resolved,
            WallRow("${site.name} · ${firstClass.typeName}", resolved, sub.list.take(perRow)),
            page.classes
        )
    }

    private fun timeoutFor(site: TvSite): Long =
        if (site.isSpider) SPIDER_TIMEOUT_MS else HTTP_TIMEOUT_MS

    /**
     * 取首页，返回「页面 + 实际用哪个站点」。
     * 两条路依次尝试：
     *  1. 正常路径（type 3 走 App 内 spider；type 0/1 走 HTTP）；
     *  2. **type 3 失败时的兜底**——spider 站的 `ext` 里常常直接写着真实采集地址，
     *     把它当 type 1 再取一次，成功就把该站**换成**这个 HTTP 站点（详情/分类/搜索都走它）。
     *     饭太硬那 99 个站里相当一部分是"套壳 CMS"，加固包跑不起来（.so 架构不对）时，
     *     这条兜底是唯一还能出片的路。
     */
    private suspend fun homeOf(site: TvSite, timeout: Long): Pair<CmsPage, TvSite>? {
        val attempt = runCatching { withTimeoutOrNull(timeout) { cms.home(site) } }
        val direct = attempt.getOrNull()
        if (direct != null && (direct.list.isNotEmpty() || direct.classes.isNotEmpty())) {
            return direct to site
        }
        // 取不到必须留证据：影视墙上少一行，用户只会以为 App 坏了，
        // 而真正原因（DNS/证书/HTTP 码/解析空）只有日志里有。
        Log.w(
            TAG,
            "${site.name} 首页未取到：${attempt.exceptionOrNull()?.message ?: "响应无 class/list"} · ${site.api}"
        )

        if (site.isSpider) {
            val api = SpiderRuntime.extApi(site.ext)
            if (api != null) {
                val viaExt = site.copy(api = api, spiderApi = "", type = 1)
                val fallback = runCatching {
                    withTimeoutOrNull(HTTP_TIMEOUT_MS) { cms.home(viaExt) }
                }.getOrNull()
                if (fallback != null && (fallback.list.isNotEmpty() || fallback.classes.isNotEmpty())) {
                    SpiderRuntime.markFallback(site.key, api, fallback.list.size)
                    Log.i(TAG, "${site.name} spider 不可用，ext 直连可用：$api（${fallback.list.size} 条）")
                    return fallback to viaExt
                }
            }
        }
        return direct?.let { it to site }
    }

    private data class Probe(
        val site: TvSite,
        val row: WallRow?,
        val classes: List<VodClass>
    )
}
