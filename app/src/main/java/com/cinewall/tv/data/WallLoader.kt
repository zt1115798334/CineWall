package com.cinewall.tv.data

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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
        private const val HTTP_TIMEOUT_MS = 15_000L

        /**
         * spider 单站超时。实测正常站 0.1–4s，烂站 55–80s。
         * 9s 砍掉：spider 内部是阻塞调用，超时只是不再等它，被砍的站在分类页/搜索里仍可用。
         */
        private const val SPIDER_TIMEOUT_MS = 9_000L

        /** 够 4 行后最多再等这么久就收尾，别让一两个烂站拖住整面墙。 */
        private const val GRACE_MS = 10_000L

        /** spider 的 ext 兜底（当 HTTP 站再取一次）给的时间，比主超时更短。 */
        private const val FALLBACK_TIMEOUT_MS = 8_000L

        /** 参与影视墙的 spider 站上限。饭太硬单仓实测 16 站，取 24 保证「所有源都上墙」。 */
        private const val SPIDER_LIMIT = 24

        /** 一批里同时跑几个 spider 站：平板 CPU 弱，6 个一批比 12 个全开更快出结果。 */
        private const val SPIDER_BATCH = 6

        /**
         * 走完整首页、负责提供分类 chip 的 spider 站数量。
         */
        private const val SPIDER_CLASS_CARRIER = 2

        private const val TAG = "WallLoader"
    }

    /**
     * @param onRow 每出来一行就回调一次，墙可以边加载边铺（首屏感知时间从「最慢那个站」
     *              降到「最快那个站」）。回调在调用者线程，UI 侧自行切主线程。
     */
    suspend fun build(
        sites: List<TvSite>,
        perRow: Int = 18,
        onRow: ((WallRow, Map<String, List<VodClass>>) -> Unit)? = null
    ): WallBuild = coroutineScope {
        val http = sites.filter { !it.isSpider }
        val spiders = sites.filter { it.isSpider }.take(SPIDER_LIMIT)

        // 谁先回来谁先上墙：所有站同时发车，结果统一塞进 channel，
        // 主循环收到一条就回调一条 —— 首屏感知时间等于「最快那个站」而不是「最慢那个站」。
        //
        // 关键：抓取协程**不能挂在这个 coroutineScope 上**。spider 是 JVM 阻塞调用
        // （反射进加固包、里面自己发 OkHttp），协程超时只是「不再等它」，线程照跑。
        // 主循环收尾后 channel 已 close，这些迟到的 send() 会抛 ClosedSendChannelException
        // 并顺着 coroutineScope 冒到调用方 —— 真机上表现为
        // 「影视墙生成失败：Channel was closed」，已经出片的行也被判成失败清空。
        // 所以：独立 SupervisorJob + 一律 trySend，晚到的结果安静丢弃。
        val out = Channel<Probe>(Channel.UNLIMITED)
        val workers = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun emit(probe: Probe) {
            out.trySend(probe)
        }

        http.forEach { site ->
            workers.launch {
                emit(runCatching { probe(site, perRow) }.getOrElse { Probe(site, null, emptyList()) })
            }
        }
        // spider 仍要分批：同时 init 12 个加固包会互相抢 CPU，分批反而更快出结果
        spiders.withIndex().chunked(SPIDER_BATCH).forEach { batch ->
            workers.launch {
                val batchProbes = batch
                    .map { (index, site) ->
                        async {
                            runCatching { probe(site, perRow, wantClasses = index < SPIDER_CLASS_CARRIER) }
                                .getOrElse { Probe(site, null, emptyList()) }
                        }
                    }
                    .awaitAll()
                batchProbes.forEach { emit(it) }
            }
        }

        val expected = http.size + spiders.size
        val results = ArrayList<Probe>(expected)
        // 主循环不等「全部站都回来」：spider 的 JVM 阻塞调用没法被协程真正取消，
        // 一两个卡死的源就能把整面墙拖到两分钟之后。够 4 行之后只再等 [GRACE_MS]，
        // 剩下的站随后再回来也不会补上墙（下轮刷新会带上），但首屏能立刻可用。
        var got = 0
        var rowsGot = 0
        while (got < expected) {
            // 已经出片的行越多，越没理由继续为烂站干等：4 行就只再给 GRACE_MS。
            val wait = when {
                rowsGot >= 4 -> GRACE_MS
                rowsGot >= 2 -> GRACE_MS * 2
                else -> SPIDER_TIMEOUT_MS * 3
            }
            val probe = withTimeoutOrNull(wait) { out.receive() } ?: break
            got++
            if (probe.row != null) rowsGot++
            results += probe
            probe.row?.let { row -> onRow?.invoke(row, mapOf(probe.site.key to probe.classes)) }
        }
        out.close()
        // 晚到的结果 trySend 到已关闭的 channel 只会被静默丢弃，这里顺手收掉还挂着的协程。
        workers.cancel()

        val classes = LinkedHashMap<String, List<VodClass>>()
        results.forEach { probe ->
            if (probe.classes.isNotEmpty()) classes[probe.site.key] = probe.classes
        }
        val rows = results.mapNotNull { it.row }
        WallBuild(rows, classes, noGood = maxOf(expected - rows.size, 0), probed = expected)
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
                    withTimeoutOrNull(FALLBACK_TIMEOUT_MS) { cms.home(viaExt) }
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
