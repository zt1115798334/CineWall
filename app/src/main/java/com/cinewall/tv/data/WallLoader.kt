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
         * 12s：比原来的 9s 宽一点 —— 每个站现在要多翻 1–4 页（见 [MAX_EXTRA_PAGE]），
         * 卡在 9s 会把本来能出三四十部片的站砍成十几部。
         */
        private const val SPIDER_TIMEOUT_MS = 12_000L

        /** 够 4 行后最多再等这么久就收尾，别让一两个烂站拖住整面墙。 */
        private const val GRACE_MS = 10_000L

        /** 「补收」单站超时：这些站只是首帧慢，放宽到 25s 让它们有机会上墙。 */
        private const val RETRY_TIMEOUT_MS = 25_000L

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

        /**
         * 首页不够一屏时，顺着第一分类最多再翻几页。
         *
         * 影视仓/FongMi 首页之所以"片子很全"，不是因为它们的源比我们多，
         * 而是它们会顺着同一个分类一路往下翻（一次 20 条，滚到底再拉）。
         * 只取首页推荐流的话，一个站永远只有十几部，四个站去重后就是六十几部 ——
         * 用户看到的正是"墙很空"。这里每个站补到 [perRow] 条为止。
         */
        private const val MAX_EXTRA_PAGE = 4

        private const val TAG = "WallLoader"
    }

    /**
     * @param rank 站点优先级（越大越先跑）。饭太硬有 99 个 spider 而墙上只放得下
     *             [SPIDER_LIMIT] 个名额，按配置顺序取等于"抽奖"——上半截多是死站时，
     *             墙就很空。调用方接上 [Store.siteRank] 之后，出过片的站先上车。
     * @param onStat 每站回音的统计：(站点 key, 出片数, 耗时 ms)。用来喂 [Store.saveSiteScore]，
     *             让下一轮的 [rank] 有依据。
     * @param onRow 每出来一行就回调一次，墙可以边加载边铺（首屏感知时间从「最慢那个站」
     *              降到「最快那个站」）。回调在调用者线程，UI 侧自行切主线程。
     * @param filmOnly 只铺影视：站点名命中音乐/MV/有声书/教程/壁纸这类站点直接不参与铺墙
     *                 （见 [ContentFilter]）。关掉就是大合集接口的原始面貌。
     */
    suspend fun build(
        sites: List<TvSite>,
        perRow: Int = 30,
        rank: ((TvSite) -> Double)? = null,
        onStat: ((String, Int, Int, Long) -> Unit)? = null,
        /** 站点没出片时上报原因，供设置页显示。 */
        onFail: ((String, String) -> Unit)? = null,
        // filmOnly 必须排在 onRow 之前：Kotlin 的尾随 lambda 只能绑到最后一个参数，
        // 放到最后会让 `build(...) { row, classes -> }` 直接编译不过。
        filmOnly: Boolean = true,
        onRow: ((WallRow, Map<String, List<VodClass>>) -> Unit)? = null
    ): WallBuild = coroutineScope {
        val usable = if (filmOnly) sites.filterNot { ContentFilter.badSite(it.name) } else sites
        val http = usable.filter { !it.isSpider }
        // 名额有限，先紧着"上一轮真出过片"的站跑；从没跑过的排在中段，上次 0 部片的沉底。
        val spiders = usable.filter { it.isSpider }
            .sortedByDescending { site -> runCatching { rank?.invoke(site) ?: 0.0 }.getOrDefault(0.0) }
            .take(SPIDER_LIMIT)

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

        // 失败原因要**当场落盘**，不能等主循环：首屏够 4 行就收尾 break，
        // 之后的失败站（尤其是第 3、4 批 spider）根本走不到主循环，
        // 用户下次打开设置页看到的就是「上次 0 部」+ 一片空白原因。
        val failMap = java.util.concurrent.ConcurrentHashMap<String, String>()

        fun noteFail(probe: Probe) {
            if (probe.row != null) return
            val reason = probe.err.ifBlank { "无片" }
            failMap[probe.site.key] = reason
            onFail?.let { cb -> runCatching { cb(probe.site.key, reason) } }
        }

        fun emit(probe: Probe) {
            noteFail(probe)
            out.trySend(probe)
        }

        http.forEach { site ->
            workers.launch {
                val t0 = System.currentTimeMillis()
                emit(runCatching { probe(site, perRow) }.getOrElse {
                    android.util.Log.w("CineWallWall", "site=${site.key} probe 抛异常 -> ${it.javaClass.simpleName}: ${it.message}")
                    Probe(site, null, emptyList())
                }.let { p ->
                    if (p.row == null) {
                        android.util.Log.w(
                            "CineWallWall",
                            "site=${site.key} type=${site.type} api=${site.api} 无片（home/first class 全空或超时） elapsed=${System.currentTimeMillis() - t0}ms"
                        )
                    }
                    p.copy(elapsed = System.currentTimeMillis() - t0)
                })
            }
        }
        // spider 仍要分批：同时 init 12 个加固包会互相抢 CPU，分批反而更快出结果
        spiders.withIndex().chunked(SPIDER_BATCH).forEach { batch ->
            workers.launch {
                val batchProbes = batch
                    .map { (index, site) ->
                        async {
                            val t0 = System.currentTimeMillis()
                            runCatching { probe(site, perRow, wantClasses = index < SPIDER_CLASS_CARRIER) }
                                .getOrElse { Probe(site, null, emptyList()) }
                                .let { it.copy(elapsed = System.currentTimeMillis() - t0) }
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
            onStat?.let { stat ->
                runCatching { stat(probe.site.key, probe.row?.items?.size ?: 0, probe.picRate, probe.elapsed) }
            }
            noteFail(probe)
            probe.row?.let { row -> onRow?.invoke(row, mapOf(probe.site.key to probe.classes)) }
        }
        out.close()
        // 晚到的结果 trySend 到已关闭的 channel 只会被静默丢弃，这里顺手收掉还挂着的协程。
        workers.cancel()

        val classes = LinkedHashMap<String, List<VodClass>>()
        val filters = LinkedHashMap<String, String>()
        results.forEach { probe ->
            if (probe.classes.isNotEmpty()) classes[probe.site.key] = probe.classes
            if (probe.filters.isNotBlank()) filters[probe.site.key] = probe.filters
            noteFail(probe)
        }
        val errs = LinkedHashMap<String, String>(failMap)
        val rows = results.mapNotNull { it.row }
        // 没有回音（或被收尾取消）的站：它们的爬虫往往只是慢，不是坏了。
        // 把名单交出去，让调用方稍后在后台单独再跑一轮。
        val answered = results.map { it.site.key }.toSet()
        val failed = (http + spiders).filter { it.key !in answered }
        // 被首屏收尾甩下的站也要给个说法：它们不是「没片」，是「这一轮没等到」。
        // 后台补收（retry）会覆盖成真实原因（超时/HTTP 码/分类空）。
        failed.forEach { site ->
            onFail?.let { cb -> runCatching { cb(site.key, "没赶上这一轮·后台补收中") } }
        }
        WallBuild(
            rows,
            classes,
            noGood = maxOf(expected - rows.size, 0),
            probed = expected,
            failed = failed,
            filters = filters,
            errs = errs
        )
    }

    private suspend fun probe(
        site: TvSite,
        perRow: Int,
        wantClasses: Boolean = false,
        timeoutOverride: Long? = null
    ): Probe {
        val timeout = timeoutOverride ?: timeoutFor(site)
        var err = ""

        fun mark(reason: String, force: Boolean = false) {
            val r = reason.trim()
            if (r.isEmpty()) return
            // force：后面一步（完整首页）的原因比前面一步（推荐流）更接近真相，覆盖它
            if (force || err.isBlank()) err = r
        }

        // spider 站先走「首页推荐」这一条轻路径，失败再退回完整首页。
        if (site.isSpider && !wantClasses) {
            val attempt = runCatching {
                withTimeoutOrNull(timeout) { cms.homeVideo(site) }
            }
            val video = attempt.getOrNull()
            if (video == null || video.list.isEmpty()) {
                val detail = readableErr(attempt.exceptionOrNull()?.message, video == null)
                // "首页推荐为空" 这类自带上下文的原文别再加前缀，否则长成「首页推荐：首页推荐为空」
                mark(if (detail.startsWith("首页")) detail else "推荐流$detail")
            }
            if (video != null && video.list.isNotEmpty()) {
                val filled = fillMore(site, video.list, video.classes, perRow, timeout)
                return Probe(
                    site,
                    WallRow(site.name, site, filled.first.take(perRow), typeId = filled.second),
                    video.classes
                )
            }
        }

        val home = homeOf(site, timeout) { reason ->
            mark(if (reason.startsWith("首页")) reason else "首页$reason", force = true)
        }
            ?: return Probe(site, null, emptyList(), err = err.ifBlank { "首页无响应" })
        val resolved = home.second
        val page = home.first
        if (page.list.isNotEmpty()) {
            val filled = fillMore(resolved, page.list, page.classes, perRow, timeout)
            return Probe(
                resolved,
                WallRow(site.name, resolved, filled.first.take(perRow), typeId = filled.second),
                page.classes,
                filters = page.filters
            )
        }
        val firstClass = page.classes.firstOrNull()
            ?: return Probe(
                resolved, null, page.classes,
                filters = page.filters,
                err = err.ifBlank { "首页只有分类、没有影片" }
            )
        val sub = runCatching {
            withTimeoutOrNull(timeout) { cms.category(resolved, firstClass.typeId, 1) }
        }.getOrNull()
        if (sub == null || sub.list.isEmpty()) {
            return Probe(
                resolved, null, page.classes,
                filters = page.filters,
                err = err.ifBlank { "第一个分类（${firstClass.typeName}）取不到片" }
            )
        }
        val filled = fillMore(resolved, sub.list, page.classes, perRow, timeout)
        return Probe(
            resolved,
            WallRow(
                "${site.name} · ${firstClass.typeName}",
                resolved,
                filled.first.take(perRow),
                typeId = firstClass.typeId
            ),
            page.classes,
            filters = page.filters
        )
    }

    /**
     * 首页推荐不够一屏时，顺着第一分类继续翻页，直到凑够 [perRow] 或翻到 [MAX_EXTRA_PAGE]。
     *
     * 这一幕是「墙上的片比影视仓少」的根因：首页推荐流一个站只有十几条，
     * 不翻页的话四个出片站去重后就五六十部。翻页之后同样的源能到两三百部。
     * 返回「合并后的列表 + 这个分类的 typeId」，typeId 留给首页的「加载更多」继续翻。
     */
    private suspend fun fillMore(
        site: TvSite,
        base: List<Vod>,
        classes: List<VodClass>,
        perRow: Int,
        timeout: Long
    ): Pair<List<Vod>, String> {
        val out = LinkedHashMap<String, Vod>()
        base.forEach { out[aKey(it)] = it }
        val typeId = classes.firstOrNull()?.typeId.orEmpty()
        if (typeId.isBlank()) return out.values.toList() to ""
        if (out.size >= perRow) return out.values.toList() to typeId

        var page = 2
        while (out.size < perRow && page <= MAX_EXTRA_PAGE) {
            val more = runCatching {
                withTimeoutOrNull(timeout) { cms.category(site, typeId, page) }
            }.getOrNull()
            val list = more?.list.orEmpty()
            if (list.isEmpty()) break
            list.forEach { out.putIfAbsent(aKey(it), it) }
            page++
        }
        return out.values.toList() to typeId
    }

    /**
     * 「补收」：把首轮没回音的站再单独跑一遍。
     *
     * 首屏是要快的，所以够几行就收尾、把剩下的 worker 取消掉；
     * 但被取消的那批站里常有能出几十部片的 spider —— 它只是首帧解包要二三十秒。
     * 于是墙先出来，这批站随后慢慢补进来，片数继续往上长。
     *
     * 这批站给的时间比首轮宽（[RETRY_TIMEOUT_MS]），因为它们已经证明了自己只是慢。
     */
    suspend fun retry(
        sites: List<TvSite>,
        perRow: Int = 30,
        onStat: ((String, Int, Int, Long) -> Unit)? = null,
        /** 补收也失败时上报原因：不然设置页永远停在「没赶上这一轮」。 */
        onFail: ((String, String) -> Unit)? = null
    ): List<WallRow> = coroutineScope {
        sites.chunked(SPIDER_BATCH).flatMap { batch ->
            batch.map { site ->
                async {
                    val t0 = System.currentTimeMillis()
                    val probe = runCatching { probe(site, perRow, timeoutOverride = RETRY_TIMEOUT_MS) }
                        .getOrNull()
                    onStat?.let { stat ->
                        runCatching {
                            stat(
                                site.key,
                                probe?.row?.items?.size ?: 0,
                                probe?.picRate ?: 0,
                                System.currentTimeMillis() - t0
                            )
                        }
                    }
                    if (probe == null || probe.row == null) {
                        onFail?.let { cb ->
                            runCatching {
                                cb(site.key, probe?.err?.ifBlank { "补收仍无片" } ?: "补收超时")
                            }
                        }
                    }
                    probe?.row
                }
            }.awaitAll()
        }.filterNotNull()
    }

    /** 去重键：id 为空的老 CMS 用片名，否则同一部片会在翻页里重复出现。 */
    private fun aKey(vod: Vod): String = vod.id.ifBlank { vod.name.trim() }

    private fun timeoutFor(site: TvSite): Long =
        if (site.isSpider) SPIDER_TIMEOUT_MS else HTTP_TIMEOUT_MS

    /** 把异常原文压成一句人话：设置页一行字的空间，写不了堆栈。 */
    private fun readableErr(message: String?, emptyResponse: Boolean): String {
        val m = message.orEmpty().trim()
        return when {
            m.isEmpty() && emptyResponse -> "超时或空响应"
            m.isEmpty() -> "响应无数据"
            m.contains("timeout", true) || m.contains("timed out", true) -> "超时"
            m.startsWith("HTTP ") -> m.take(12)
            m.contains("Unable to resolve", true) || m.contains("No address", true) -> "DNS 解析失败"
            m.contains("Certificate", true) || m.contains("SSL", true) || m.contains("Trust", true) -> "证书/TLS 失败"
            m.contains("Canceled", true) -> "请求被中断"
            m.contains("Connect", true) || m.contains("connect", true) -> "连接失败"
            else -> m.take(40)
        }
    }

    /**
     * 取首页，返回「页面 + 实际用哪个站点」。
     * 两条路依次尝试：
     *  1. 正常路径（type 3 走 App 内 spider；type 0/1 走 HTTP）；
     *  2. **type 3 失败时的兜底**——spider 站的 `ext` 里常常直接写着真实采集地址，
     *     把它当 type 1 再取一次，成功就把该站**换成**这个 HTTP 站点（详情/分类/搜索都走它）。
     *     饭太硬那 99 个站里相当一部分是"套壳 CMS"，加固包跑不起来（.so 架构不对）时，
     *     这条兜底是唯一还能出片的路。
     */
    private suspend fun homeOf(
        site: TvSite,
        timeout: Long,
        onFail: ((String) -> Unit)? = null
    ): Pair<CmsPage, TvSite>? {
        val attempt = runCatching { withTimeoutOrNull(timeout) { cms.home(site) } }
        val direct = attempt.getOrNull()
        if (direct != null && (direct.list.isNotEmpty() || direct.classes.isNotEmpty())) {
            return direct to site
        }
        // 取不到必须留证据：影视墙上少一行，用户只会以为 App 坏了，
        // 而真正原因（DNS/证书/HTTP 码/解析空）只有日志里有。
        val reason = attempt.exceptionOrNull()?.message ?: "响应里没有 class/list"
        onFail?.invoke(readableErr(reason, attempt.exceptionOrNull() == null))
        Log.w(TAG, "${site.name} 首页未取到：$reason · ${site.api}")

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
        val classes: List<VodClass>,
        val elapsed: Long = 0L,
        /** 站点随首页下发的 filters 原文（对象，key=typeId），分类页的筛选条用它。 */
        val filters: String = "",
        /** 没出片时的原因（只对 row == null 有意义）。 */
        val err: String = ""
    ) {
        /** 这一站给出的条目里带海报的百分比：排序时用它压住"片多但整页没图"的站。 */
        val picRate: Int
            get() {
                val items = row?.items.orEmpty()
                if (items.isEmpty()) return 0
                return items.count { it.pic.isNotBlank() } * 100 / items.size
            }
    }
}
