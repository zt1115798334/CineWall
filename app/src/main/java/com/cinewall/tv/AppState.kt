package com.cinewall.tv

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cinewall.tv.data.Aggregator
import com.cinewall.tv.data.Backup
import com.cinewall.tv.data.CmsClient
import com.cinewall.tv.data.ConfigCandidate
import com.cinewall.tv.data.ConfigCache
import com.cinewall.tv.data.ConfigProfile
import com.cinewall.tv.data.ConfigLoader
import com.cinewall.tv.data.DriveClient
import com.cinewall.tv.data.DriveEntry
import com.cinewall.tv.data.DriveList
import com.cinewall.tv.data.SpiderRuntime
import com.cinewall.tv.data.SpiderSource
import com.cinewall.tv.data.Episode
import com.cinewall.tv.data.FavoriteEntry
import com.cinewall.tv.data.FilterGroup
import com.cinewall.tv.data.Filters
import com.cinewall.tv.data.HistoryEntry
import com.cinewall.tv.data.ImgProxy
import com.cinewall.tv.data.Library
import com.cinewall.tv.data.LoadedConfig
import com.cinewall.tv.data.ParseApi
import com.cinewall.tv.data.PlayerSession
import com.cinewall.tv.data.PlayLine
import com.cinewall.tv.data.Resolver
import com.cinewall.tv.data.PlayParser
import com.cinewall.tv.data.PosterFiller
import com.cinewall.tv.data.PosterStore
import com.cinewall.tv.data.SessionSite
import com.cinewall.tv.data.SessionSource
import com.cinewall.tv.data.SearchLoader
import com.cinewall.tv.data.ServerWall
import com.cinewall.tv.data.SourcedVod
import com.cinewall.tv.data.Store
import com.cinewall.tv.data.StoredSite
import com.cinewall.tv.data.TvSite
import com.cinewall.tv.data.Vod
import com.cinewall.tv.data.VodClass
import com.cinewall.tv.data.WallCache
import com.cinewall.tv.data.WallLoader
import com.cinewall.tv.data.WallRow
import com.cinewall.tv.data.withProxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 影视墙里最多铺几个 spider 站点：一个接口常有 99 个站，全铺会拖死电视。 */
    /**
     * spider 站点候选池上限（不是最终上墙数：真正跑几个由 WallLoader 按站点健康度排序后取）。
     *
     * 之前这里写 24 就等于「先按配置文件顺序砍到 24 个，再从中挑」——
     * 停掉死站之后腾出的名额没法给没跑过的站，墙永远只有那批人。
     * 现在把全仓站点都放进候选池（99 个也只是包一层 TvSite），排序和限额交给 WallLoader。
     */
private const val SPIDER_WALL_MAX = 99

/**
 * 不出片、纯当壳子的 spider：配置中心（Wexconfig）和我的网盘（MyPan）首页没有影视数据。
 * 它们占着墙的名额却只能返回空列表，之前 12 个名额里有 4 个被这类站点吃掉，
 * 结果墙上的片全来自网盘站，用户点开永远是「要登夸克」。现在跳过，名额全给内容站。
 */
private val SPIDER_SKIP = setOf("Wexconfig", "MyPan")

/** 首页聚合行最多摆多少部片（跨源去重后的容量，远超单源一屏的量）。 */
private const val AGG_LIMIT = 600

/** 「补收」一轮最多补几个站（每个站 25s 上限，再多用户也等不来）。 */
private const val CATCH_UP_MAX = 12

/** 后台补图最多跑几轮：每轮 60 部，三轮足够把首屏到中段的黑格子填掉。 */
private const val POSTER_ROUNDS_MAX = 3

/** 聚合墙每一行摆几张卡：再多就只剩横向滑，看不出「一面墙」。 */
private const val WALL_ROW_SIZE = 12

sealed interface Screen {
    data object Wall : Screen
    data object Config : Screen
    data object Detail : Screen
    data object Category : Screen
    data object Search : Screen
    data object Library : Screen

    /**
     * 聚合来源页：影、视仓那条主线的第二级 ——「点影片 → 看这部片在各源 → 选一个源 → 详情」。
     * 影视墙/分类/搜索点进来的都是它；收藏与历史因为有确定线路，仍然直奔详情。
     */
    data object Sources : Screen

    /** 「网盘」页：挂 AList / WebDAV 浏览并播放（对齐影视仓那一页）。 */
    data object Drive : Screen

    /** 直播页：m3u / txt 频道列表。 */
    data object Live : Screen
}

/**
 * 从详情按返回时要还原的焦点位置。电视上没有鼠标，焦点丢了等于遥控器失灵，
 * 所以离开列表页时记住「哪一行的哪一张卡」，回来时把它还回去。
 */
data class FocusTarget(val tag: String, val rowKey: String = "", val itemKey: String = "")

/**
 * 来源页每行的「线路数 / 集数 / 画质」摘要。
 * 目的很直接：不点进去也知道哪个源有 4K、哪个源只有 1 条线路。
 */
data class SourceDigest(val lines: Int, val episodes: Int, val quality: String)

/** 焦点登记的屏幕标签（sealed 子对象没有 `name`，这里显式给一个稳定字符串）。 */
val Screen.tag: String
    get() = when (this) {
        Screen.Wall -> "Wall"
        Screen.Config -> "Config"
        Screen.Detail -> "Detail"
        Screen.Sources -> "Sources"
        Screen.Category -> "Category"
        Screen.Search -> "Search"
        Screen.Library -> "Library"
        Screen.Drive -> "Drive"
        Screen.Live -> "Live"
    }

/**
 * 全部界面状态收在这里，没有导航库：电视端页面少，用状态切换比 NavHost 更省心。
 */
class AppState(private val context: Context) {

    /** 给 UI 层用（Toast 之类的轻提示需要它）。 */
    val ctx: Context get() = context


    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cms = CmsClient()
    private val configLoader = ConfigLoader(cms)
    private val wallLoader = WallLoader(cms)
    private val searchLoader = SearchLoader(cms)
    private val serverWall = ServerWall(cms)
    /** 后台补图的单例任务：同一时刻只跑一轮，避免翻页时叠出好几轮搜索。 */
    private var posterJob: Job? = null
    /** 补收只跑一轮：墙已经有货，别让它变成后台常驻扫描。 */
    private var catchUpRunning = false
    private var posterRounds = 0

    init {
        // type 3 的 spider 运行时需要 Application 上下文（加固包就是靠它落盘并 load 自己的 .so）
        SpiderRuntime.attach(context)
        // 海报补全的账本要能同步读（渲染墙时就要查），放 init 里一次性挂上
        PosterStore.attach(context)
        // 智能去广：线路解析是纯函数，开关放在 PlayParser 上，启动时同步一次
        PlayParser.skipAds = Store.smartAdSkip(context)
        // 卡片发现没图会喊这里：单点补一张，补到就 bump 海报库版本，卡片自己换图
        PosterStore.request = { vod -> ensurePoster(vod) }
    }

    var screen by mutableStateOf<Screen>(Screen.Wall)
        private set

    var configUrl by mutableStateOf(Store.configUrl(context))
        private set

    var serverUrl by mutableStateOf(Store.serverUrl(context))
        private set

    /** 调试开关：强制紧凑布局（用于在电视上预演手机横屏那一档）。 */
    var forceCompact by mutableStateOf(Store.forceCompact(context))
        private set

    fun toggleForceCompact() {
        forceCompact = !forceCompact
        Store.saveForceCompact(context, forceCompact)
    }

    /**
     * 首页只摆影视（默认开）。
     * 饭太硬这类大合集接口里混着音乐/MV/有声书/盒子教程站，不拦一遍墙上就会冒出
     * 「程响无损」「电视安装权限」这种首字黑格子 —— 影视仓首页之所以干净，
     * 是因为它只吃影视源。关掉这一项就是原始的大合集。
     */
    var filmOnly by mutableStateOf(Store.filmOnly(context))
        private set

    fun toggleFilmOnly() {
        filmOnly = !filmOnly
        Store.saveFilmOnly(context, filmOnly)
        // 立刻按新口径重算一遍墙，不用等下一轮拉源
        if (wallSources.isNotEmpty()) {
            rows = publishWall(wallSources)
            status = "${rows.sumOf { it.items.size }} 部片 · ${wallSources.size} 源" +
                (if (filmOnly) " · 仅影视" else " · 含音乐/教程")
        }
    }

    /** 海报尺寸档：0 小 / 1 中 / 2 大（对齐 FongMi 设置页的「图片尺寸」）。 */
    var imageSize by mutableStateOf(Store.imageSize(context))
        private set

    fun applyImageSize(value: Int) {
        imageSize = value.coerceIn(0, 2)
        Store.saveImageSize(context, imageSize)
    }

    /** 由尺寸档换算成卡片缩放：小 0.85 / 中 1 / 大 1.2。 */
    fun imageScale(): Float = when (imageSize) {
        0 -> 0.85f
        2 -> 1.2f
        else -> 1f
    }

    /** 无痕模式：不写观看历史。 */
    var incognito by mutableStateOf(Store.incognito(context))
        private set

    fun toggleIncognito() {
        incognito = !incognito
        Store.saveIncognito(context, incognito)
    }

    /** 首页网格：true = 影视仓那种「全站混排一片连下去」，false = 按站点分行。 */
    var wallFlat by mutableStateOf(Store.wallFlat(context))
        private set

    fun toggleWallFlat() {
        wallFlat = !wallFlat
        Store.saveWallFlat(context, wallFlat)
    }

    var wallpaperUrl by mutableStateOf(Store.wallpaperUrl(context))
        private set

    fun saveWallpaper(url: String) {
        wallpaperUrl = url.trim()
        Store.saveWallpaperUrl(context, wallpaperUrl)
    }

    var playerEngine by mutableStateOf(Store.playerEngine(context))
        private set

    fun applyPlayerEngine(value: Int) {
        playerEngine = value.coerceIn(0, 1)
        Store.savePlayerEngine(context, playerEngine)
    }

    var playerUserAgent by mutableStateOf(Store.playerUserAgent(context))
        private set

    fun savePlayerUserAgent(ua: String) {
        playerUserAgent = ua.trim()
        Store.savePlayerUserAgent(context, playerUserAgent)
    }

    var backgroundPlay by mutableStateOf(Store.backgroundPlay(context))
        private set

    fun toggleBackgroundPlay() {
        backgroundPlay = !backgroundPlay
        Store.saveBackgroundPlay(context, backgroundPlay)
    }

    var bufferScale by mutableStateOf(Store.bufferScale(context))
        private set

    fun applyBufferScale(value: Int) {
        bufferScale = value.coerceIn(1, 3)
        Store.saveBufferScale(context, bufferScale)
    }

    var smartAdSkip by mutableStateOf(Store.smartAdSkip(context))
        private set

    fun toggleSmartAdSkip() {
        smartAdSkip = !smartAdSkip
        Store.saveSmartAdSkip(context, smartAdSkip)
        PlayParser.skipAds = smartAdSkip
    }

    /**
     * 内置兜底解析:配置里的 parses 全失败后,再用内置那批通用解析接口并发试一次。
     * 只在「配置解析全挂」之后才跑,不影响正常起播。
     */
    /** 解析自测的结论（设置页一行字）。空 = 没测过。 */
    var parseTestNote by mutableStateOf("")
        private set
    var parseTesting by mutableStateOf(false)
        private set

    /**
     * 单独试一条解析接口：拿真实的腾讯分享页跑一次，看它这一秒到底通不通。
     * 饭太硬那批公共解析时常整批失效，界面只给一句「播不了」没法定位，这条给用户一个可点的答案。
     */
    fun testParse(parse: ParseApi) {
        if (parseTesting) return
        scope.launch {
            parseTesting = true
            parseTestNote = "正在测「${parse.name}」…"
            val result = runCatching { Resolver.testParse(parse) }.getOrNull()
            // 自测结论直接写进健康记录：测挂了下次起播就跳过它，测通了立刻恢复使用。
            // 否则用户明明在这里看到「无结果」，起播还是要白等它 9 秒。
            runCatching {
                if (result?.ok == true) Store.markParseOk(context, parse.name)
                else Store.markParseBad(context, parse.name)
            }
            parseTestNote = when {
                result == null -> "「${parse.name}」测试异常"
                result.ok -> "「${parse.name}」通 · 拿到 ${result.url.take(28)}…（起播会优先用它）"
                else -> "「${parse.name}」无结果（这条解析站这会儿不可用，起播已跳过它）"
            }
            parseTesting = false
        }
    }

    /**
     * 手动加一条解析站。配置里那批公共解析常整批失效，而发版要等，
     * 所以设置页给个输入框：拿到能用的地址自己贴上就能救起播，不用换整个配置源。
     * 返回错误文案（null = 加成功）。
     */
    fun addParse(name: String, url: String, type: Int = 1): String? {
        val u = url.trim()
        val n = name.trim().ifBlank { "自建${parses.size + 1}" }
        if (u.isBlank()) return "先把解析地址粘上"
        if (!u.startsWith("http://") && !u.startsWith("https://")) return "地址要以 http:// 或 https:// 开头"
        if (parses.any { it.url.trim() == u }) return "这条地址已经在列表里了"
        val next = parses + ParseApi(name = n, type = type.coerceIn(0, 1), url = u)
        parses = next
        Store.saveParsesJson(context, encodeParses(next))
        // 新加的默认当「能用」：先别让它被健康记录提前跳过，等真起播失败再记挂。
        runCatching { Store.markParseOk(context, n) }
        toast("已加入解析站「$n」")
        return null
    }

    fun removeParse(parse: ParseApi) {
        val next = parses.filterNot { it.url.trim() == parse.url.trim() && it.name == parse.name }
        parses = next
        Store.saveParsesJson(context, encodeParses(next))
    }

    var builtinParse by mutableStateOf(Store.builtinParse(context))
        private set

    fun toggleBuiltinParse() {
        builtinParse = !builtinParse
        Store.saveBuiltinParse(context, builtinParse)
    }

    /** 停用的站点 key：不参与影视墙，也不参与搜索（想减负就关掉慢站）。 */
    var disabledSites by mutableStateOf(Store.disabledSites(context))
        private set

    fun toggleSiteDisabled(key: String) {
        val next = disabledSites.toMutableSet()
        if (!next.add(key)) next.remove(key)
        disabledSites = next
        Store.saveDisabledSites(context, next)
    }

    /**
     * 记一站这一轮的表现。下一轮铺墙按它排序（[Store.siteRank]），
     * 于是「能出片的站」越跑越靠前，死站自己沉到底 —— 99 个源只跑 24 个名额时不至于抽空签。
     */
    private fun recordSiteStat(key: String, count: Int, picRate: Int, ms: Long) {
        runCatching {
            Store.saveSiteScore(context, key, count)
            if (count > 0) {
                Store.saveSiteMs(context, key, ms)
                Store.saveSitePicRate(context, key, picRate)
            }
        }
    }

    /** 站点这一轮出过几部片：设置页据此标「上次 N 部」/「上次 0 部」，用户一眼知道该停谁。 */
    fun siteScoreOf(key: String): Int = Store.siteScore(context, key)

    /** 上一轮这站为什么没出片（"超时"/"HTTP 403"/"DNS 解析失败"…）。空串=上一轮出了片或没跑过。 */
    fun siteErrorOf(key: String): String = Store.siteError(context, key)

    /** 一键停用「上次一部片都没出」的站点。换接口之后第一轮还没数据，不会误伤。 */
    fun disableDeadSites() {
        val dead = sites.filter { it.key !in disabledSites && Store.siteScore(context, it.key) == 0 }
        if (dead.isEmpty()) {
            status = "没有可停用的死站（上次出过片的站不会被自动停）"
            return
        }
        val next = disabledSites + dead.map { it.key }
        disabledSites = next
        Store.saveDisabledSites(context, next)
        status = "已停用 ${dead.size} 个上次没出片的站"
    }

    var dohEnabled by mutableStateOf(Store.dohEnabled(context))
        private set

    fun toggleDoh() {
        dohEnabled = !dohEnabled
        Store.saveDohEnabled(context, dohEnabled)
    }

    /** 资源接口历史（FongMi 地址行的 🕘）。 */
    var configHistory by mutableStateOf(Store.configHistory(context))
        private set

    /** 把当前配置拼成一条深链：发到微信/记事本，在设备上点开即可导入（等同 FongMi 的「连接」）。 */
    fun shareLink(): String {
        val c = android.net.Uri.encode(configUrl)
        val s = android.net.Uri.encode(serverUrl)
        return "cinewall://config?config=$c&server=$s"
    }

    fun useConfigHistory(url: String) {
        saveConfig(url, serverUrl)
    }

    fun clearConfigHistory() {
        Store.clearConfigHistory(context)
        configHistory = emptyList()
    }

    var sites by mutableStateOf<List<TvSite>>(emptyList())
        private set

    /** 海报代理：来自增强服务的 config，空表示直连源站。 */
    var imgProxy by mutableStateOf(ImgProxy())
        private set

    var rows by mutableStateOf<List<WallRow>>(emptyList())
        private set

    // --------------------------------------------------------- 应用内更新

    var updateRelease by mutableStateOf<com.cinewall.tv.data.Updater.Release?>(null)
        private set

    var updateNote by mutableStateOf("")
        private set

    var updateChecking by mutableStateOf(false)
        private set

    /**
     * 查新版本。silent = 启动时后台查：查到才说话，查不到/网络挂了都不打扰。
     */
    fun checkUpdate(silent: Boolean = false) {
        if (updateChecking) return
        scope.launch {
            updateChecking = true
            if (!silent) updateNote = "正在检查…"
            val result = withContext(Dispatchers.IO) {
                runCatching { com.cinewall.tv.data.Updater.latest() }
            }
            updateChecking = false
            result.onSuccess { release ->
                updateRelease = release
                updateNote = when {
                    release != null -> "发现新版本 ${release.tag}（当前 ${com.cinewall.tv.data.Updater.currentName()}）"
                    silent -> ""
                    else -> "已是最新版本 ${com.cinewall.tv.data.Updater.currentName()}"
                }
            }.onFailure {
                if (!silent) updateNote = "检查失败：网络不可达或被 GitHub 限流，稍后再试"
            }
        }
    }

    /** 常用资源接口（饭太硬 / 自建 / 朋友分享的仓库），设置页一键切换。 */
    var profiles by mutableStateOf<List<ConfigProfile>>(emptyList())
        private set

    /**
     * 各源自己的货架，只留在内存里不直接上墙。
     *
     * 首页现在是「一部片一张卡」的聚合墙（跟影视仓一样）：同一部片在 6 个源里出现，
     * 就只该有一张卡。但按源分行这层数据不能丢 —— 没有它就做不了同名合并，
     * 也没法在某源刷新回来后只替换那一行。落盘存的也是它，聚合行在启动时重算。
     */
    private var wallSources: List<WallRow> = emptyList()

    /** 每个源已经翻到第几页（首页算 1）。「加载更多」从这里继续往下翻。 */
    private var wallPage by mutableStateOf(1)

    var wallLoadingMore by mutableStateOf(false)
        private set

    /** 还有源能翻出下一页吗：全都翻到底就收起「加载更多」。 */
    var wallCanMore by mutableStateOf(true)
        private set

    /**
     * 首页「加载更多」：让每个出片源顺着它自己的分类再翻一页。
     *
     * 这一条就是影视仓/FongMi 首页"片子很全"的真正机制 —— 它们的墙不是一次抓完的，
     * 而是一屏一屏往下续（翻页 2、3、4…），所以越滚越多。CineWall 之前只抓首页那一页，
     * 一个源十几部，四个源去重也就六十几部，看起来就很空。
     */
    fun loadMoreWall() {
        if (wallLoadingMore || !wallCanMore) return
        val base = wallSources.filter { !it.aggregate }
        if (base.isEmpty()) return
        wallLoadingMore = true
        val nextPage = wallPage + 1
        scope.launch {
            val updated = LinkedHashMap<String, WallRow>()
            var added = 0
            val next = base.map { row ->
                async(Dispatchers.IO) {
                    val typeId = row.typeId.ifBlank {
                        siteClasses[row.site.key]?.firstOrNull()?.typeId.orEmpty()
                    }
                    if (typeId.isBlank()) return@async row to emptyList<Vod>()
                    val page = runCatching {
                        withTimeoutOrNull(if (row.site.isSpider) 12_000L else 15_000L) {
                            cms.category(row.site, typeId, nextPage)
                        }
                    }.getOrNull()
                    row to page?.list.orEmpty()
                }
            }.awaitAll()
            next.forEach { (row, more) ->
                if (more.isEmpty()) return@forEach
                val known = row.items.map { it.id.ifBlank { it.name } }.toHashSet()
                val fresh = more.filter { known.add(it.id.ifBlank { it.name }) }
                if (fresh.isEmpty()) return@forEach
                added += fresh.size
                updated[row.site.key] = row.copy(items = row.items + fresh)
            }
            if (added == 0) {
                wallCanMore = false
                status = status.replace("，可继续加载更多", "") + "（已翻到底）"
            } else {
                wallSources = wallSources.map { updated[it.site.key] ?: it }
                wallPage = nextPage
                rows = publishWall(wallSources)
                status = "影视墙：${rows.sumOf { row -> row.items.size }} 部片" +
                    "（已翻到第 $wallPage 页，可继续加载更多）"
                withContext(Dispatchers.IO) { WallCache.save(context, wallSources) }
            }
            wallLoadingMore = false
        }
    }

    /** site.key -> 分类表，影视墙加载时顺带带回。 */
    var siteClasses by mutableStateOf<Map<String, List<VodClass>>>(emptyMap())

    /**
     * 站点随首页下发的 `filters`（key=站点 key）。配置里没写 filters 的 spider 站靠它出筛选条：
     * 影视仓对这类站照样有「地区/年份/类型」，不做就等于少一半可用性。
     */
    var siteFilters by mutableStateOf(Store.siteFilters(context))
        private set

    /**
     * 合并一批站点 filters 并落盘。冷启动直接读盘，所以哪怕墙还在刷新，
     * 分类页的「地区/年份」也是现成的——不用干等那 20 多秒。
     */
    private fun mergeSiteFilters(incoming: Map<String, String>) {
        if (incoming.isEmpty()) return
        val merged = siteFilters + incoming
        siteFilters = merged
        Store.saveSiteFilters(context, merged)
    }

    var loading by mutableStateOf(false)
        private set

    /** 影视墙是否来自增强服务（true = 有 backdrop/播放线路，一次请求拿整墙）。 */
    var wallEnhanced by mutableStateOf(false)
        private set

    var status by mutableStateOf("尚未加载资源接口")
        private set

    /** 配置加载的结论：说清是网页、反爬图、加固 jar 还是真的没源。 */
    var configNote by mutableStateOf("")
        private set

    /** 导航页模式下，逐个试过的入口及各自结局。 */
    var configCandidates by mutableStateOf<List<ConfigCandidate>>(emptyList())
        private set

    /** 配置中识别到的 type 3 Java Spider，保留原始 ext 与包信息供后续桥接。 */
    var spiderSources by mutableStateOf<List<SpiderSource>>(emptyList())
        private set

    /** site.key → spider 的运行结局（✓ 返回多少字节 / ✗ 卡在哪一步），设置页据此如实展示。 */
    var spiderStatus by mutableStateOf<Map<String, String>>(emptyMap())

    /**
     * 配置里的 `parses`（JSON 解析接口）。
     * 影视仓能播「分享页」线路靠的就是它：播放前按顺序问这些接口，谁先吐出流地址就用谁。
     * 冷启动从 Store 读回来，不然重启一次所有分享页线路就全废。
     */
    var parses by mutableStateOf<List<ParseApi>>(emptyList())
        private set

    /** 网盘凭证：夸克/百度取直链必需；AList 地址对齐影视仓「网盘」页那套挂载方式。 */
    var quarkCookie by mutableStateOf(Store.quarkCookie(context))
        private set
    var baiduBduss by mutableStateOf(Store.baiduBduss(context))
        private set
    var alistUrl by mutableStateOf(Store.alistUrl(context))
        private set

    fun saveNetdisk(quark: String, baidu: String, alist: String) {
        quarkCookie = quark.trim()
        baiduBduss = baidu.trim()
        alistUrl = alist.trim()
        Store.saveQuarkCookie(context, quarkCookie)
        Store.saveBaiduBduss(context, baiduBduss)
        Store.saveAlistUrl(context, alistUrl)
    }

    // ------------------------------------------------------------ 我的网盘（AList）

    /** 「我的网盘」搜到的文件：详情页直接挑一个播，不用等所有源都失败。 */
    var alistHits by mutableStateOf<List<DriveEntry>>(emptyList())
        private set
    var alistSearching by mutableStateOf(false)
        private set
    var alistNote by mutableStateOf("")
        private set
    /** 搜的是哪部片：换片时自动清空，免得上一部的结果挂在下一部详情页上。 */
    private var alistKeyword by mutableStateOf("")

    /** 只填地址也算可用：不少自建 AList / 公开站开了访客访问，token 可以留空。 */
    fun alistReady(): Boolean = Store.alistUrl(context).isNotBlank()

    /** 清掉上一次的搜索结果（进新片详情时调）。 */
    fun clearAlistHits(keyword: String) {
        if (keyword == alistKeyword) return
        alistKeyword = keyword
        alistHits = emptyList()
        alistNote = ""
    }


    /**
     * 片名拆词：一份片名里塞了中文名 + 英文名 + 年份/字幕组的，搜网盘时很难整串命中。
     * 这里给出「原名 → 去括号 → 最长中文段 → 中文前 4 字 → 最长英文段」几个候选，
     * 按命中概率从高到低排，`searchAlist` 逐个试。
     */
    private fun alistKeywords(name: String): List<String> {
        val raw = name.trim()
        if (raw.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        out += raw
        val cleaned = raw.replace(Regex("[（(【《].*?[）)】》]"), " ")
            .replace('　', ' ')
            .trim()
        val han = Regex("\\p{IsHan}{2,}").findAll(cleaned)
            .map { it.value }.maxByOrNull { it.length }
        // 「007系列电影合集」这种数字打头的片名，纯中英分段会切掉前面的 007，
        // 拿去文件名里匹配就偏了；数字+汉字连在一起的整段更像片库命名。
        val mixed = Regex("[0-9]+\\p{IsHan}[\\p{IsHan}0-9]*|\\p{IsHan}[\\p{IsHan}0-9]*[0-9]+")
            .findAll(cleaned).map { it.value }.maxByOrNull { it.length }
        val latin = Regex("[A-Za-z][A-Za-z0-9 '\u2019.\\-]{2,}").findAll(cleaned)
            .map { it.value.trim() }.maxByOrNull { it.length }
        mixed?.let { out += it }
        han?.let {
            out += it
            if (it.length > 4) out += it.substring(0, 4)
        }
        latin?.let { out += it }
        return out.toList()
    }

    fun searchAlist(keyword: String) {
        val base = Store.alistUrl(context).trim().trimEnd('/')
        val token = Store.alistToken(context).trim()
        if (base.isBlank()) {
            alistNote = "先在「设置 → 网盘」里填 AList 地址"
            return
        }
        val word = keyword.trim().ifBlank { return }
        alistKeyword = word
        alistSearching = true
        alistNote = "正在网盘里搜「$word」…"
        val words = alistKeywords(word)
        scope.launch {
            val client = DriveClient()
            // 站里的片名是「阿凡达水之道AvatarTheWayofWater」这种中英混排，片库文件名却是
            // 「阿凡达：水之道.Avatar.2022.mkv」——拿整串去搜永远 0 命中。所以把它拆成
            // 中文段 / 英文段 / 中文前 4 字，逐个试，谁先有视频就算谁。
            var list = DriveList(emptyList(), "")
            for (w in words) {
                val r = runCatching { client.alistSearch(base, token, w) }.getOrNull() ?: break
                if (r.entries.any { !it.dir && it.isVideo }) {
                    list = r
                    break
                }
                if (list.note.isBlank()) list = r
                // 老 AList 根本没 /api/fs/search：第一个词就报「搜索不可用」，
                // 再拿另外三个词各撞一次墙纯属白等，直接跳去翻目录。
                if (r.entries.isEmpty() && r.note.contains("不可用")) break
            }
            // 老版本 AList 没有 /api/fs/search（真机上直接回 search not available）：
            // 退化成逐层扫目录，慢一点，但用户点了入口就该有结果。
            if (list.entries.none { !it.dir && it.isVideo }) {
                val crawl = runCatching { client.alistCrawl(base, token, words) }.getOrNull()
                // 扫过就要说扫的结果：0 命中时把「search not available」这类接口错误话
                // 换成「翻了 N 个目录没找到」，用户才知道是片库真没有，不是 App 坏了。
                if (crawl != null) {
                    list = if (crawl.entries.isNotEmpty()) crawl
                    else DriveList(emptyList(), crawl.note.ifBlank { "网盘里没搜到「$word」" })
                }
            }
            alistHits = list.entries.filter { !it.dir && it.isVideo }
            alistNote = if (alistHits.isEmpty()) {
                list.note.ifBlank { "网盘里没搜到「$word」" }
            } else {
                "网盘里找到 ${alistHits.size} 个文件 · 点一个就播"
            }
            alistSearching = false
        }
    }

    fun playAlistFile(entry: DriveEntry) {
        val base = Store.alistUrl(context).trim().trimEnd('/')
        val token = Store.alistToken(context).trim()
        if (base.isBlank()) {
            alistNote = "先在「设置 → 网盘」里填 AList 地址"
            return
        }
        alistNote = "正在取「${entry.name}」的播放地址…"
        scope.launch {
            runCatching { DriveClient().alistLink(base, token, entry.path) }
                .onSuccess { link ->
                    if (!link.startsWith("http")) {
                        alistNote = "网盘没给出可用地址"
                        return@onSuccess
                    }
                    alistNote = ""
                    launchPlayer(
                        link,
                        entry.name.substringBeforeLast('.').ifBlank { entry.name },
                        HistoryEntry(
                            site = StoredSite(key = "alist", name = "我的网盘", api = "", type = 4),
                            vodId = entry.path,
                            name = entry.name,
                            episodeName = "",
                            episodeUrl = link,
                            updatedAt = System.currentTimeMillis()
                        ),
                        null
                    )
                }
                .onFailure { alistNote = "取播放地址失败：${it.message}" }
        }
    }

    /** 排障三行：设备 ABI、已落盘的包、诊断文件路径（每条都是用户能直接看/转发的硬信息）。 */
    var spiderAbi by mutableStateOf("")
    var spiderJarInfo by mutableStateOf("")
    var spiderDiagPath by mutableStateOf("")
        private set

    /** 列表页离场时登记的焦点位置，回来时由各自列表页消费。 */
    var pendingFocus by mutableStateOf<FocusTarget?>(null)
        private set

    fun rememberFocus(tag: String, rowKey: String, itemKey: String) {
        pendingFocus = FocusTarget(tag, rowKey, itemKey)
    }

    /** 只有目标页能取走它；取走即清空，避免下次误触发。 */
    fun takeFocus(tag: String): FocusTarget? {
        val target = pendingFocus ?: return null
        if (target.tag != tag) return null
        pendingFocus = null
        return target
    }

    // ---------------------------------------------------------------- 详情

    var current by mutableStateOf<Vod?>(null)
        private set

    var currentSite by mutableStateOf<TvSite?>(null)
        private set

    /** 详情是从哪个列表进来的：返回时回到那个列表，而不是一律回影视墙。 */
    var detailOrigin by mutableStateOf<Screen>(Screen.Wall)
        private set

    fun goBackFromDetail() {
        screen = detailOrigin
    }

    var detailLoading by mutableStateOf(false)
        private set

    /** 详情页兜底找到的「其它站点的可播源」：当前源解析不出线路时，就在详情页里直接换。 */
    var detailAlts by mutableStateOf<List<SourcedVod>>(emptyList())
        private set

    var detailAltLoading by mutableStateOf(false)
        private set

    var detailAltNote by mutableStateOf("")
        private set

    // ------------------------------------------------------ 聚合来源（影视仓流程）

    /** 当前正在「找源」的影片：海报、片名、简介都取自它。 */
    var aggVod by mutableStateOf<Vod?>(null)
        private set

    /** 这部片在各站点找到的源，第一条永远是用户点进来的那个站。 */
    var aggSources by mutableStateOf<List<SourcedVod>>(emptyList())
        private set

    var aggSearching by mutableStateOf(false)
        private set

    var aggNote by mutableStateOf("")
        private set

    /** 各源的线路摘要（key = 站点 key）：来源页每行长出来的第二行信息。 */
    var sourceDigests by mutableStateOf<Map<String, SourceDigest>>(emptyMap())
        private set

    /** 探测时顺手拿到的详情：选源直接复用，少一次请求。 */
    private val detailCache = mutableMapOf<String, Vod>()

    // --------------------------------------------------------- 详情页「相关推荐」

    var related by mutableStateOf<List<Vod>>(emptyList())
        private set

    var relatedNote by mutableStateOf("")
        private set

    private var aggOrigin: Screen = Screen.Wall

    /**
     * 点影片 → 聚合来源页。
     *
     * 先把「点进来的那个站」直接列上（0 延迟），再并发去所有站点搜同名影片补进来：
     * 这样用户不会盯着空列表等，而网络慢的源是「陆续长出来」的。
     */
    fun openSources(vod: Vod, site: TvSite, rowKey: String = "", origin: Screen = screen) {
        rememberFocus(origin.tag, rowKey, "${site.key}|${vod.id}")
        aggOrigin = origin
        aggVod = vod
        // 站点池要连「墙的源行」一起用：首页只显示聚合行，站点的 TvSite 存在 wallSources 里
        // （缓存行带着 jarUrl/md5/ext，够把 spider 站直接拉起来）；sites 在冷启动时还可能没解析完。
        val sitePool = (sites + wallSources.map { it.site } + rows.map { it.site })
            .distinctBy { it.key }
        val knownSites = if (vod.sourceKeys.size > 1) {
            val map = sitePool.associateBy { it.key }
            vod.sourceKeys.mapNotNull { map[it] }
        } else emptyList()
        aggSources = (listOf(SourcedVod(vod, site)) + knownSites.map { SourcedVod(vod, it) })
            .distinctBy { it.site.key }
        // 墙上现成的同名片优先于网络搜索：各源分行里只要出现过同名，就是一条真能点的源。
        val fromWall = rows.filter { !it.aggregate }.flatMap { row ->
            row.items.filter { Aggregator.sameFilm(vod, it) }
                .map { SourcedVod(it, row.site) }
        }
        if (fromWall.isNotEmpty()) {
            aggSources = (aggSources + fromWall).distinctBy { it.site.key }
        }
        aggSearching = true
        aggNote = if (aggSources.size > 1) {
            "这部片在 ${aggSources.size} 个源有货，正在补全其它站点…"
        } else {
            "正在全部站点里找这部片…"
        }
        screen = Screen.Sources
        sourceDigests = emptyMap()
        probeSources(aggSources, startDelay = 2_500L)

        // 详情区的简介/主演不在这里补：墙上那条的 id 是别的站的货架 id，
        // 拿它问各站 detail 只会回空壳。等下面搜索补源拿到各站**自己的 id** 之后再补。

        val targets = sitePool.filter { it.searchable && it.key != site.key }
        if (targets.isEmpty()) {
            aggSearching = false
            aggNote = "只有「${site.name}」这一个可用站点"
            return
        }
        scope.launch {
            // 单站 12s：饭太硬里 60 秒级的 spider 站不该把整页拖住，慢的源漏了也只是少一个候选
            val hits = runCatching {
                searchLoader.search(targets, vod.name, limitPerSite = 12, timeoutMs = 12_000)
            }.getOrDefault(emptyList())
            val same = hits.filter { Aggregator.sameFilm(vod, it.vod) }

            // 命中项带着**这个站自己的 id**，必须用它替换墙上那条「瘦条目」：
            // 墙上那条的 id 往往只是别的站（豆瓣那种）的货架 id，拿它去问 detail 只会回空壳，
            // 这也是之前点进详情一片空白、简介永远出不来的根因。
            val hitBySite = same.associateBy { it.site.key }
            val merged = aggSources.map { item ->
                hitBySite[item.site.key]?.let { hit -> hit.copy(site = item.site) } ?: item
            }
            val extra = same.filter { hit -> merged.none { it.site.key == hit.site.key } }
            aggSources = (merged + extra)
                .distinctBy { it.site.key }
                .map { item -> item.copy(vod = item.vod.withProxy(imgProxy)) }
            aggSearching = false
            aggNote = when (aggSources.size) {
                1 -> "只在「${site.name}」找到这部片"
                else -> "在 ${aggSources.size} 个站点找到这部片"
            }
            probeSources(aggSources)

            // 详情区补全：拿命中项（真实 id）并发问各站 detail，谁先带回简介/主演就用谁。
            // 页面已经开着，信息是「长出来」的，不会卡着不让看。
            val cands = same.take(4)
            if (cands.isEmpty()) return@launch
            val jobs = cands.map { item -> scope.async { runCatching { cms.detail(item.site, item.vod.id) }.getOrNull() } }
            for (i in jobs.indices) {
                val d = jobs[i].await()
                android.util.Log.i(
                    "CineWallAgg",
                    "agg detail ${cands[i].site.key}/${cands[i].vod.id} -> " +
                        (d?.let { "content=${it.content.length} actor=${it.actor.length} play=${it.playUrl.length}" } ?: "null")
                )
                if (d != null && (d.content.isNotBlank() || d.actor.isNotBlank())) {
                    if (screen == Screen.Sources) aggVod = richerVod(vod, d).withProxy(imgProxy)
                    break
                }
            }
        }
    }

    /**
     * 探测各源的线路情况：来源页一行一个源，用户在选之前就该知道
     * 「这个源 3 条线路 / 40 集 / 4K」还是「只有 1 条线路」。
     *
     * 并发 4 个、单站 9 秒超时、失败静默——探路永远是加分项，不能把来源页拖死。
     * 拿到的详情顺手进 [detailCache]，选源时就不用再请求一次。
     */
    private fun probeSources(list: List<SourcedVod>, startDelay: Long = 0L) {
        val targets = list.filter { "${it.site.key}|${it.vod.id}" !in sourceDigests }.take(8)
        if (targets.isEmpty()) return
        scope.launch {
            // 首批探测让开「全网搜同名」那波请求：探路只是加分项，不能跟主搜索抢连接
            if (startDelay > 0) kotlinx.coroutines.delay(startDelay)
            targets.chunked(4).forEach { batch ->
                val results = batch.map { item ->
                    async(Dispatchers.IO) {
                        val key = "${item.site.key}|${item.vod.id}"
                        val detail = withTimeoutOrNull(9_000L) {
                            runCatching { cms.detail(item.site, item.vod.id) }.getOrNull()
                        }
                        if (detail == null || detail.playUrl.isBlank()) return@async key to null
                        detailCache[key] = detail
                        val lines = PlayParser.lines(detail, item.site.api)
                        key to SourceDigest(
                            lines = lines.size,
                            episodes = lines.maxOfOrNull { it.episodes.size } ?: 0,
                            quality = qualityOf(lines.map { it.name })
                        )
                    }
                }.awaitAll()
                val fresh = results.filter { it.second != null }
                if (fresh.isNotEmpty()) {
                    sourceDigests = sourceDigests + fresh.associate { it.first to it.second!! }
                }
                // 顺手把探路拿到的详情喂给来源页的详情区：
                // 只有 1 个源时（没有"全网搜同名"那条链路）简介/主演一直是空的，页面左半边空一大块。
                if (screen == Screen.Sources) {
                    val cur = aggVod
                    if (cur != null && (cur.content.isBlank() || cur.actor.isBlank())) {
                        val hit = batch.firstNotNullOfOrNull { item ->
                            detailCache["${item.site.key}|${item.vod.id}"]
                                ?.takeIf { it.content.isNotBlank() || it.actor.isNotBlank() }
                        }
                        if (hit != null) aggVod = richerVod(cur, hit).withProxy(imgProxy)
                    }
                }
            }
        }
    }

    /** 从线路名里认画质：采集源几乎都把 4K/1080/蓝光 写在线路名上。 */
    private fun qualityOf(lineNames: List<String>): String {
        val text = lineNames.joinToString(" ").lowercase()
        return when {
            text.contains("4k") || text.contains("2160") -> "4K"
            text.contains("1080") || text.contains("蓝光") || text.contains("原画") || text.contains("高清") -> "1080P"
            text.contains("720") -> "720P"
            else -> ""
        }
    }

    /**
     * 把一条「非 http」的播放地址换成真能播的地址：先问 spider（花卷/多多这类站的
     * `vod_play_url` 是私有协议），再交给 [Resolver]（网盘指令 → 网盘 → 解析接口）。
     * 与 [PlayerActivity] 里起播前的处理保持同一顺序，免得两处行为不一致。
     */
    private suspend fun resolvePlayableUrl(site: TvSite, lineName: String, raw: String): String? {
        if (raw.startsWith("http")) return raw
        var target = raw
        val header = site.header
        if (site.spiderApi.isNotBlank()) {
            runCatching {
                SpiderRuntime.playerContent(site, lineName, raw)
            }.getOrNull()?.let { pc ->
                val obj = pc.trimStart().takeIf { it.startsWith("{") }
                    ?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                obj?.optString("url")?.takeIf { it.startsWith("http") }?.let { target = it }
            }
        }
        val r = runCatching {
            Resolver.resolve(
                target, header, parses, context,
                builtinFallback = Store.builtinParse(context)
            )
        }.getOrNull() ?: return null
        return r.url.takeIf { r.ok && it.startsWith("http") }
    }

    /**
     * 长按源行「试看 10 秒」：不写历史、不改断点，播完自动退回，方便一个源一个源地比画质。
     *
     * 影视仓里是长按菜单里的「试播」，手机上没有那么好的长按菜单，
     * 直接落成一条明确动作更省事。拿不到地址时不硬开播放器，就地点进详情继续解析。
     */
    fun previewSource(item: SourcedVod, seconds: Int = 10) {
        scope.launch {
            val key = "${item.site.key}|${item.vod.id}"
            val d = detailCache[key] ?: runCatching { cms.detail(item.site, item.vod.id) }.getOrNull()
            if (d != null) detailCache[key] = d
            val vod = (if (d != null) richerVod(item.vod, d) else item.vod).withProxy(imgProxy)
            // 试看要的是「能直接起播的地址」。两种来源：
            //  ① vod_play_url 本身就是 http 直链（普通 http 站）；
            //  ② 网盘指令 / spider 私有协议 —— 得走一遍 spider.playerContent + Resolver 才出地址。
            // 以前只认 ①，于是饭太硬里大量网盘/花卷源点「试看」只会退回详情，看着像没做。
            val all = PlayParser.lines(vod, item.site.api)
                .asSequence()
                .flatMap { l -> l.episodes.asSequence().map { l to it } }
                .toList()
            var pick = all.firstOrNull { (_, e) -> e.url.startsWith("http") }
            var note = ""
            if (pick == null) {
                pick = all.firstOrNull { (_, e) -> e.url.isNotBlank() }
                if (pick != null) {
                    status = "正在解析「${pick.first.name}」的播放地址，稍等…"
                    val real = resolvePlayableUrl(item.site, pick.first.name, pick.second.url)
                    if (real != null) {
                        pick = pick.first to pick.second.copy(url = real)
                        note = "（已解析）"
                    } else {
                        pick = null
                    }
                }
            }
            val line = pick?.first
            val ep = pick?.second
            if (line == null || ep == null || !ep.url.startsWith("http")) {
                status = "「${item.site.name}」这条源解析不出可直接播的地址，已为你打开详情"
                chooseSource(item)
                return@launch
            }
            rememberLine(line.name)
            // 空条目：PlayerActivity 只拿它当"没有断点"用，不会写历史
            val entry = HistoryEntry(
                site = StoredSite.of(item.site),
                vodId = vod.id,
                name = vod.name,
                pic = vod.pic,
                remarks = vod.remarks,
                year = vod.year,
                lineIndex = 0,
                lineName = line.name,
                episodeIndex = 0,
                episodeName = ep.name,
                episodeUrl = "",
                positionMs = 0L,
                durationMs = 0L,
                updatedAt = 0L
            )
            launchPlayer(
                ep.url,
                "${vod.name} ${ep.name}".trim(),
                entry,
                sessionFor(vod, item.site, 0, 0, 0L),
                previewSec = seconds
            )
        }
    }

    /**
     * 用详情接口的富字段补墙上那条「瘦条目」。
     * 采集源常把没有的字段填 `"0"`（评分 0、年份 0），这种占位值一律当空处理，
     * 否则详情区会出现「评分：0」这种一眼假的文案。
     */
    private fun richerVod(base: Vod, d: Vod?): Vod {
        if (d == null) return base
        fun blankScore(s: String) = s.trim().let { if (it == "0" || it == "0.0" || it == "0.00") "" else it }
        return base.copy(
            pic = base.pic.ifBlank { d.pic },
            backdrop = base.backdrop.ifBlank { d.backdrop },
            remarks = base.remarks.ifBlank { d.remarks },
            year = base.year.ifBlank { d.year }.let { if (it == "0") "" else it },
            area = base.area.ifBlank { d.area },
            typeName = base.typeName.ifBlank { d.typeName },
            actor = d.actor.ifBlank { base.actor },
            director = d.director.ifBlank { base.director },
            content = d.content.ifBlank { base.content },
            // 播放字段必须继承下来：详情页的线路/选集全部由 playFrom + playUrl 解析，
            // 少了这两个，明明拉到了有线路的详情，页面还是「该源没有可用播放线路」。
            playFrom = d.playFrom.ifBlank { base.playFrom },
            playUrl = d.playUrl.ifBlank { base.playUrl },
            score = blankScore(d.score).ifBlank { blankScore(base.score) }
        )
    }

    /** 从来源页选一个源 → 进详情。没线路的条目必须补一次 detail，否则详情页是空的。 */
    fun chooseSource(item: SourcedVod) {
        detailOrigin = Screen.Sources
        current = item.vod
        currentSite = item.site
        screen = Screen.Detail
        loadRelated(item.vod, item.site)
        if (item.vod.playUrl.isNotBlank()) {
            detailLoading = false
            return
        }
        scope.launch {
            detailLoading = true
            var detail = detailCache["${item.site.key}|${item.vod.id}"]
                ?: runCatching { cms.detail(item.site, item.vod.id) }.getOrNull()
            // 墙上那条 id 是「首页货架的 id」，个别站的详情接口不认它（返回空线路）。
            // 这时用片名在该站搜一次，拿它自己的 id 再取详情 —— 否则用户看到的就是
            // 「该条目没有可用播放线路」，明明这个源是有货的。
            if (detail == null || detail.playUrl.isBlank()) {
                val hit = runCatching {
                    searchLoader.search(listOf(item.site), item.vod.name, limitPerSite = 3, timeoutMs = 10_000)
                }.getOrDefault(emptyList())
                    .filter { Aggregator.sameFilm(item.vod, it.vod) }
                    .firstOrNull()
                if (hit != null && hit.vod.id.isNotBlank() && hit.vod.id != item.vod.id) {
                    detail = runCatching { cms.detail(item.site, hit.vod.id) }.getOrNull() ?: detail
                }
            }
            if (detail != null) current = richerVod(item.vod, detail).withProxy(imgProxy)
            detailLoading = false
            if (detail == null || detail.playUrl.isBlank()) findPlayableAlts(item.vod, item.site)
        }
    }

    /** 来源页返回：回到进来的列表（墙 / 分类 / 搜索）。 */
    fun goBackFromSources() {
        screen = aggOrigin
    }

    /** 详情页「换个源试试」：回来源页重挑，而不是一路退回影视墙。 */
    fun backToSources() {
        if (aggVod != null) screen = Screen.Sources else screen = aggOrigin
    }

    /** 详情页返回时若是从来源页进来的，把来源页还回去（列表仍在，不必重搜）。 */
    fun sourcesAvailable(): Boolean = aggVod != null

    /**
     * 「一键换源直接播」：详情页当前这条源没有线路时，用户点了「自动换源播放」。
     *
     * 走法：拿第一个已知可播的源（[findPlayableAlts] 已经把它 detail 缓存过了）切过去，
     * 直接起播第一条线路的第一集，不再让用户"再点一下播放"。
     */
    fun autoPlayAlt(item: SourcedVod? = detailAlts.firstOrNull()) {
        if (item == null) return
        val cached = detailCache["${item.site.key}|${item.vod.id}"]
        val vod = (if (cached != null) richerVod(item.vod, cached) else item.vod).withProxy(imgProxy)
        currentSite = item.site
        current = vod
        detailAlts = emptyList()
        detailAltNote = ""
        loadRelated(vod, item.site)
        val line = PlayParser.lines(vod, item.site.api).firstOrNull { it.episodes.isNotEmpty() }
            ?: run {
                detailAltNote = "这个源也没给出可播的线路"
                return
            }
        val episode = line.episodes.firstOrNull() ?: return
        play(vod, item.site, line, 0, episode, 0)
    }

    // ------------------------------------------------------------ 分类浏览

    var browseSite by mutableStateOf<TvSite?>(null)
        private set

    var browseClass by mutableStateOf<VodClass?>(null)
        private set

    var browseItems by mutableStateOf<List<Vod>>(emptyList())
        private set

    var browsePage by mutableStateOf(1)
        private set

    var browseHasMore by mutableStateOf(false)
        private set

    var browseLoading by mutableStateOf(false)
        private set

    /**
     * 分类页最近一次加载失败的原因。
     * 空列表有两种完全不同的情况：源这会儿连不上（该提示重试），
     * 这个分类确实没片（该提示「没有内容」）。以前一律说「没有内容」，
     * 用户看到的就是「站里明明有片，分类页却说没内容」。
     */
    var browseError by mutableStateOf<String?>(null)
        private set

    /** 分类筛选选中项（key=area，value=大陆）：HTTP CMS 发 `f=`，spider 传 extend。 */
    var browseFilter by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    /** 当前分类可用的筛选维度（来自站点 `filters` 里这一 typeId 的部分）。 */
    val browseFilterGroups: List<FilterGroup>
        get() {
            val site = browseSite ?: return emptyList()
            val typeId = browseClass?.typeId.orEmpty()
            if (typeId.isBlank()) return emptyList()
            // 配置里的 filters 优先（type 0/1 站基本都是它），没有再吃站点自己下发的那份
            val fromConfig = Filters.parse(site.filtersText, typeId)
            if (fromConfig.isNotEmpty()) return fromConfig
            return Filters.parse(siteFilters[site.key].orEmpty(), typeId)
        }

    // ---------------------------------------------------------------- 搜索

    var searchQuery by mutableStateOf("")
        private set

    var searchResults by mutableStateOf<List<SourcedVod>>(emptyList())
        private set

    var searchLoading by mutableStateOf(false)
        private set

    var searchInfo by mutableStateOf("输入关键词后按搜索，会并发查询全部站点并跨站去重")
        private set

    /** 搜索历史：点一下就能回搜，电视上不用再一个字一个字敲。 */
    var searchHistory by mutableStateOf(Store.searchHistory(context))
        private set

    fun clearSearchHistory() {
        Store.clearSearchHistory(context)
        searchHistory = emptyList()
    }

    fun rememberSearch(keyword: String) {
        searchHistory = Store.addSearchHistory(context, keyword)
    }

    // ------------------------------------------------------------ 收藏 / 历史

    var favorites by mutableStateOf(Library.favorites(context))
        private set

    var history by mutableStateOf(Library.history(context))
        private set

    fun navigate(target: Screen) {
        screen = target
    }

    fun boot() {
        // 每次启动都从第 1 页起：续页状态留在上一轮的内存里，跨启动复用会翻到空页。
        wallPage = 1
        wallCanMore = true
        wallLoadingMore = false
        posterRounds = 0
        parses = decodeParses(Store.parsesJson(context))
        profiles = Store.profiles(context)
        if (Store.autoUpdateCheck(context)) checkUpdate(silent = true)

        // ① 配置缓存：站点表 / 解析接口 / spider 清单先就绪。
        // 外面那个地址冷启动要 1–3 秒（302 + HTML + 可能二次拉取），这段时间分类点不了、
        // 分享页线路也解不了；先用上次的结果，HTTP 回来再覆盖。
        val cachedConfig = runCatching { ConfigCache.load(context) }.getOrNull()
        if (cachedConfig != null && configUrl.isNotBlank() &&
            sites.isEmpty() && cachedConfig.sites.isNotEmpty()
        ) {
            sites = cachedConfig.sites
            spiderSources = cachedConfig.spiderSources
            if (parses.isEmpty() && cachedConfig.parses.isNotEmpty()) parses = cachedConfig.parses
            if (imgProxy.template.isBlank()) imgProxy = cachedConfig.imgProxy
            configNote = "上次的站点已就绪，正在后台刷新配置…"
        }

        // ② 影视墙缓存：直接把上次的墙摆出来（读盘放 IO，别卡第一帧）
        scope.launch {
            val cachedRows = withContext(Dispatchers.IO) {
                runCatching { WallCache.load(context) }.getOrDefault(emptyList())
            }
            if (rows.isEmpty() && cachedRows.isNotEmpty()) {
                rows = publishWall(cachedRows.map { row -> row.copy(items = row.items.withProxy(imgProxy)) })
                // 别把 load() 刚写好的阶段文案（"拉取资源接口…"）顶掉：
                // 缓存墙是异步出的，晚一步就会盖住真正在跑的那一步，界面上看着像卡在"刷新中"。
                if (status.isBlank() || status == "尚未加载资源接口") {
                    status = "${rows.sumOf { it.items.size }} 部片 · 缓存已出 · 刷新中…"
                }
            }
        }

        if (configUrl.isNotBlank()) load()
    }

    /** 解析接口要落盘：分享页线路靠它，重启后必须还在。 */
    private fun encodeParses(list: List<ParseApi>): String {
        val arr = org.json.JSONArray()
        list.forEach {
            arr.put(
                org.json.JSONObject()
                    .put("name", it.name).put("type", it.type).put("url", it.url).put("ext", it.ext)
            )
        }
        return arr.toString()
    }

    private fun decodeParses(raw: String): List<ParseApi> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url")
                if (!url.startsWith("http")) null else ParseApi(
                    name = o.optString("name").ifBlank { "解析" },
                    type = o.optInt("type", 0),
                    url = url,
                    ext = o.optString("ext")
                )
            }
        }.getOrDefault(emptyList())
    }

    /** 从播放器返回后刷新历史（进度是在播放器里落库的）。 */
    fun reloadLibrary() {
        // 无痕模式：进播放器/回前台都不该把「看过什么」落盘
        if (incognito) {
            history = emptyList()
            return
        }
        favorites = Library.favorites(context)
        history = Library.history(context)
    }

    /**
     * 把当前地址存进「常用接口」。名字留空时用域名当标签（饭太硬 这种一眼能认）。
     * 同一地址只留一条，最多 12 套 —— 再多在遥控器上就翻不动了。
     */
    fun saveProfile(name: String = "") {
        val url = configUrl.trim()
        if (url.isBlank()) {
            status = "当前资源接口是空的，先填地址再存"
            return
        }
        val label = name.trim().ifBlank {
            runCatching { java.net.URI(url).host }.getOrNull()
                ?.removePrefix("www.")?.ifBlank { null } ?: url.take(24)
        }
        profiles = (profiles.filterNot { it.url == url } + ConfigProfile(label, url)).take(12)
        Store.saveProfiles(context, profiles)
        status = "已存为常用接口：$label"
    }

    fun removeProfile(url: String) {
        profiles = profiles.filterNot { it.url == url }
        Store.saveProfiles(context, profiles)
        status = "已从常用接口里移除"
    }

    /**
     * 一键切换资源接口。
     * 换源必须先把墙清空：不清的话新接口的片会叠在旧接口的墙上，用户根本分不清哪张卡是活的。
     */
    fun switchProfile(p: ConfigProfile) {
        if (p.url == configUrl) {
            status = "已经在用「${p.name}」"
            return
        }
        rows = emptyList()
        wallSources = emptyList()
        aggVod = null
        aggSources = emptyList()
        screen = Screen.Wall
        saveConfig(p.url, serverUrl)
    }

    /** 上一次用的线路名，详情页默认落在这一条上（跨片记忆）。 */
    fun lastLineName(): String = Store.lastLineName(context)

    fun rememberLine(name: String) {
        if (name.isNotBlank()) Store.saveLastLineName(context, name)
    }

    fun saveConfig(url: String, server: String) {
        val next = url.trim()
        val nextServer = server.trim()
        // 换了接口就必须把旧墙整面撤掉：不清的话旧源的片会一直挂在墙上，
        // 用户看到的是「我换了新源，界面一点没变」。
        val changed = next != configUrl || nextServer != serverUrl
        configUrl = next
        serverUrl = nextServer
        Store.saveConfigUrl(context, configUrl)
        Store.saveServerUrl(context, serverUrl)
        if (configUrl.isNotEmpty()) Store.pushConfigHistory(context, configUrl)
        configHistory = Store.configHistory(context)
        if (changed) dropWallForNewConfig()
        load()
    }

    /** 换源时清墙：行、货架、分类表、筛选表、落盘缓存全部作废（收藏/历史不动）。 */
    private fun dropWallForNewConfig() {
        rows = emptyList()
        wallSources = emptyList()
        siteClasses = emptyMap()
        siteFilters = emptyMap()
        browseItems = emptyList()
        browseClass = null
        browseError = null
        scope.launch(Dispatchers.IO) {
            runCatching { WallCache.clear(context) }
            runCatching { Store.saveWallConfig(context, configUrl) }
        }
    }

    fun load() {
        if (configUrl.isBlank() && serverUrl.isBlank()) {
            status = "请先填写资源接口地址（或只填增强服务地址）"
            return
        }
        scope.launch {
            loading = true
            wallEnhanced = false
            status = "拉取资源接口…（多仓并发展开，最多约 20 秒）"

            // 冷启动第一屏：先把上次的墙摆出来，再谈刷新。
            // 用户对「慢」的体感几乎全在「打开后十几秒空屏」，这一步能把空屏时间压到 0。
            // 但缓存只能属于「同一个接口」：接口换过还拿旧墙顶上，等于把旧源的片冒充新源。
            val cachedBelongs = withContext(Dispatchers.IO) {
                runCatching { Store.wallConfig(context) == configUrl }.getOrDefault(false)
            }
            if (rows.isEmpty() && cachedBelongs) {
                val cached = withContext(Dispatchers.IO) {
                    runCatching { WallCache.load(context) }.getOrDefault(emptyList())
                }.map { row -> row.copy(items = row.items.withProxy(imgProxy)) }
                if (cached.isNotEmpty()) {
                    rows = publishWall(cached)
                    status = "${rows.sumOf { it.items.size }} 部片 · 缓存已出 · 刷新中…"
                }
            }
            if (!cachedBelongs) withContext(Dispatchers.IO) { runCatching { WallCache.clear(context) } }
            withContext(Dispatchers.IO) { runCatching { Store.saveWallConfig(context, configUrl) } }

            val loaded = if (configUrl.isBlank()) {
                LoadedConfig()
            } else {
                runCatching { configLoader.load(configUrl) }
                    .onFailure { status = "接口加载失败：${it.message}" }
                    .getOrDefault(LoadedConfig())
            }
            val configured = loaded.sites
            configNote = loaded.note
            configCandidates = loaded.candidates
            spiderSources = loaded.spiderSources
            // 把这次解析结果留一份：下次冷启动直接装配（写盘放 IO）
            withContext(Dispatchers.IO) { runCatching { ConfigCache.save(context, loaded) } }
            if (loaded.parses.isNotEmpty()) {
                parses = loaded.parses
                Store.saveParsesJson(context, encodeParses(loaded.parses))
            }
            // 只填了增强服务地址时，代理地址也能从它推出来，不用用户手填
            imgProxy = loaded.imgProxy.takeIf { it.enabled } ?: proxyForServer()

            // type 3 也要参与影视墙：spider 站点没有 HTTP 地址，靠 SpiderRuntime 在 App 内跑起来。
            // 一个接口常常有 99 个 spider 站点，全铺进墙会把电视拖死（99×18 张海报），先取前若干个。
            val spiderSites = loaded.spiderSources
                .filter { it.spiderUrl.isNotBlank() && it.className.isNotBlank() }
                .filterNot { it.key in SPIDER_SKIP || it.name.contains("配置") || it.name.contains("网盘") }
                .take(SPIDER_WALL_MAX)
                .map { src ->
                    TvSite(
                        key = "sp_${src.key}",
                        name = src.name,
                        api = "",
                        type = 3,
                        spiderApi = src.className,
                        ext = src.ext,
                        jarUrl = src.spiderUrl,
                        jarMd5 = src.md5,
                        filtersText = src.filtersText
                    )
                }

            val merged = configured.toMutableList()
            merged.addAll(spiderSites)
            val server = resolveServerSite()
            if (server != null && merged.none { it.api.trimEnd('/') == server.api.trimEnd('/') }) {
                merged.add(server)
            }
            sites = merged
            if (merged.isEmpty()) {
                loading = false
                status = loaded.note.ifBlank { "没有任何可用站点（接口为空，或只含 type>=3 的 jar 源）" }
                return@launch
            }

            // 1) 优先用增强服务：一次请求拿整墙，且每条自带剧照与播放线路
            if (server != null) {
                status = "读增强影视墙…"
                val enhanced = runCatching { serverWall.load(serverUrl, server) }.getOrNull()
                if (enhanced != null) {
                    rows = publishWall(enhanced.rows.map { row -> row.copy(items = row.items.withProxy(imgProxy)) })
                    siteClasses = siteClasses + (server.key to enhanced.classes)
                    wallEnhanced = true
                    status = "${rows.sumOf { row -> row.items.size }} 部片 · 增强墙（TMDB 剧照）" +
                        proxyNote()
                }
            }

            // 2) 没有增强服务或它挂了，退回各源并发取首页
            // 停用的站点直接不参与这次铺墙（设置页里逐个开关）
            val wallTargets = (configured + spiderSites).filter { it.key !in disabledSites }
            if (wallSources.isEmpty()) {
                val targets = if (configured.isEmpty() && spiderSites.isEmpty()) merged else wallTargets
                status = "${targets.size} 个站点 · 铺墙中…"
                // 流式：每站回来一行就铺一行，首屏不必等最慢那个 spider 站
                val live = LinkedHashMap<String, WallRow>()
                runCatching {
                    wallLoader.build(
                        targets,
                        rank = { site -> Store.siteRank(context, site.key) },
                        onStat = { key, count, picRate, ms -> recordSiteStat(key, count, picRate, ms) },
                        onFail = { key, reason -> runCatching { Store.saveSiteError(context, key, reason) } },
                        filmOnly = filmOnly
                    ) { row, classes ->
                        live[row.site.key] = row.copy(items = row.items.withProxy(imgProxy))
                        siteClasses = siteClasses + classes
                        // 边出边重算聚合：首页那行「全部影片 · N 部」的片数随货源回来往上长，
                        // 而不是等最后一刻才一次性出现。
                        rows = publishWall(live.values.toList())
                        status = "${rows.sumOf { it.items.size }} 部片 · ${wallSources.size} 源 · 加载中"
                    }
                }
                    .onSuccess { built ->
                        val finalRows = built.rows.map { row -> row.copy(items = row.items.withProxy(imgProxy)) }
                        rows = publishWall(finalRows)
                        siteClasses = siteClasses + built.classes
                        mergeSiteFilters(built.filters)
                        withContext(Dispatchers.IO) { WallCache.save(context, wallSources) }
                        status = "${rows.sumOf { row -> row.items.size }} 部片 · ${wallSources.size} 源" +
                            (if (built.noGood > 0) " · ${built.noGood}/${built.probed} 无响应" else "") +
                            // 光说「无响应」等于让用户自己去猜：具体哪站、为什么，写进设置页的站点行
                            (if (built.errs.isNotEmpty()) " · ${built.errs.size} 站失败（原因见设置页）" else "") +
                            proxyNote()
                        catchUpWall(built.failed)
                    }
                    .onFailure { e ->
                        // 已经出片的源不许被整面判死：全量收尾阶段只要有一个迟到协程
                        // 抛出来（真机实测是 Channel was closed），旧逻辑会把 rows 停在空态、
                        // 状态改成「生成失败」，用户看到的就是一面空墙。
                        if (live.isNotEmpty()) {
                            rows = publishWall(live.values.toList())
                            status = "${rows.sumOf { row -> row.items.size }} 部片 · ${live.size} 源 · 其余未响应"
                            withContext(Dispatchers.IO) { WallCache.save(context, wallSources) }
                        } else {
                            status = "影视墙生成失败：${e.message}"
                        }
                    }
            } else if (wallTargets.isNotEmpty()) {
                // 已经有墙（缓存/增强墙）时也要刷新 spider 货架，但**必须照样流式**并回写进度：
                // 之前这里是一次性的 build()，界面上从头到尾只显示「正在后台刷新…」，
                // 用户看到的等于卡死。现在每回来一行就替换同 key 的货架、并把状态改成进度文案。
                // 这里以前只刷 spider 站：只要缓存墙里有 1 行，9 个直连站就永远不再重试，
                // 真机上表现为「墙长期只有一两行、其余源仿佛失效」。现在整批目标站一起刷，
                // 谁回来就替换自己那一行，没回来的保留缓存旧行（有货的旧行不许被清掉）。
                val live = LinkedHashMap<String, WallRow>()
                wallSources.forEach { row -> live[row.site.key] = row }
                var answered = 0
                val refreshed = runCatching {
                    wallLoader.build(
                        wallTargets,
                        rank = { site -> Store.siteRank(context, site.key) },
                        onStat = { key, count, picRate, ms -> recordSiteStat(key, count, picRate, ms) },
                        onFail = { key, reason -> runCatching { Store.saveSiteError(context, key, reason) } },
                        filmOnly = filmOnly
                    ) { row, classes ->
                        live[row.site.key] = row.copy(items = row.items.withProxy(imgProxy))
                        siteClasses = siteClasses + classes
                        answered++
                        rows = publishWall(live.values.toList())
                        status = "${rows.sumOf { it.items.size }} 部片 · ${live.size} 源 · 后台刷新中" +
                            "（${answered}/${wallTargets.size} 站已回）"
                    }
                }.getOrNull()
                if (refreshed != null) {
                    siteClasses = siteClasses + refreshed.classes
                    mergeSiteFilters(refreshed.filters)
                    if (refreshed.rows.isNotEmpty()) {
                        rows = publishWall(live.values.toList())
                        wallSources = rows
                        withContext(Dispatchers.IO) { WallCache.save(context, wallSources) }
                        status = "${rows.sumOf { row -> row.items.size }} 部片 · ${wallSources.size} 源 · 已刷新" +
                            (if (refreshed.errs.isNotEmpty()) " · ${refreshed.errs.size} 站失败（原因见设置页）" else "") +
                            proxyNote()
                        catchUpWall(refreshed.failed)
                    } else {
                        status = "${rows.sumOf { row -> row.items.size }} 部片 · ${wallSources.size} 源" +
                            " · 这次刷新 ${refreshed.noGood}/${refreshed.probed} 站无响应（多半是源站被墙或已关站）"
                    }
                }
            } else if (rows.isNotEmpty()) {
                // 增强墙已经在上面直接赋过值，这里只补缓存
                if (wallSources.isNotEmpty()) {
                    withContext(Dispatchers.IO) { WallCache.save(context, wallSources) }
                }
            }
            spiderStatus = SpiderRuntime.snapshot()
            // 排障材料一次备齐：用户只要把 spider-diag.txt 发出来，就能定位卡在下载/MD5/Init/调用哪一步，
            // 不用再靠"页面上一行字被裁掉"猜原因。
            if (spiderSources.isNotEmpty()) {
                spiderAbi = runCatching { SpiderRuntime.abiReport() }.getOrDefault("")
                spiderJarInfo = runCatching { SpiderRuntime.jarReport() }.getOrDefault("")
                spiderDiagPath = runCatching { SpiderRuntime.writeDiag(context) }.getOrDefault("")
            }
            loading = false
        }
    }

    /**
     * 首页只摆「聚合」这一行 —— 跟影视仓一样是「一部片一张卡」，
     * 点卡片再进来源页看这部片在几个源、挑一个源进详情。
     *
     * 按源分行不再铺在墙上：同一部片在 6 个源里出现 6 次，那不是墙，是噪音。
     * 只有一个源有货时无从合并，这时就照原样显示它的货架，至少不是空屏。
     */
    private fun publishWall(sources: List<WallRow>): List<WallRow> {
        // 先把"这次换掉的那批片"的封面记进海报库，再去算新墙。
        // 不这么做的话，同名片从"带图的站"换到"不带图的站"时封面就丢了，
        // 真机上表现为：刷新前张张有图，刷新后冒出一排「心」「明」「复」首字占位。
        keepPics(wallSources)
        val rowsOnly = sources.filter { !it.aggregate }
        wallSources = rowsOnly
        val agg = Aggregator.aggregateRow(rowsOnly, limit = AGG_LIMIT, filmOnly = filmOnly) ?: return rowsOnly
        // 一行里横着塞 200 张卡既滑不到头也看不出内容：按屏切成多行铺成网格，
        // 纵向滚动就是「整面影视墙」。
        // 续屏的 title 置空（标题只挂在第一屏），但每段必须带 uid：
        // 只靠 site.key/title 拼 Lazy key，多屏之间必然重复并抛
        // "Key ... was already used"（真机 68 部即触发崩溃）。
        val rows = agg.items.chunked(WALL_ROW_SIZE).mapIndexed { index, items ->
            agg.copy(
                title = if (index == 0) agg.title else "",
                uid = "${agg.site.key}#$index",
                items = items
            )
        }.withStoredPosters()
        schedulePosterFill()
        return rows
    }

    /**
     * 旧墙里"有图的那条"进海报库。海报库是按干净片名存的，所以记录能跨站、跨刷新复用；
     * 之后任何一站再给出同名无图条目，[withStoredPosters] 都会把这张图贴回去。
     */
    private fun keepPics(old: List<WallRow>) {
        if (old.isEmpty()) return
        old.forEach { row ->
            row.items.forEach { vod ->
                if (vod.pic.isBlank()) return@forEach
                val key = Aggregator.nameKey(vod.name)
                if (key.isNotBlank() && PosterStore.get(key).isBlank()) {
                    runCatching { PosterStore.put(key, vod.pic) }
                }
            }
        }
    }

    /** 把 [PosterStore] 里已经补到的封面贴回卡片：冷启动进墙就直接有图，不用再等一轮搜索。 */
    private fun List<WallRow>.withStoredPosters(): List<WallRow> = map { row ->
        row.copy(items = row.items.map { vod ->
            val key = Aggregator.nameKey(vod.name)
            // 已知打不开的图当成没有：留着它只会让这张卡永远是首字占位
            val cur = if (vod.pic.isNotBlank() && !PosterStore.isBad(key)) vod.pic else ""
            if (cur.isNotBlank()) vod
            else PosterStore.get(key).takeIf { it.isNotBlank() }
                ?.let { vod.copy(pic = it) } ?: vod.copy(pic = "")
        })
    }

    /**
     * 后台补收：首轮为了快，够几行就把剩下的站取消掉了；
     * 这批站（尤其是首帧解包要二三十秒的 spider）不该就此消失 —— 单独再跑一轮，
     * 拿到就并进墙里，片数和源数继续往上长。用户看到的是一面"还在长出片子"的墙。
     */
    private fun catchUpWall(failed: List<TvSite>) {
        if (failed.isEmpty() || catchUpRunning) return
        val targets = failed.take(CATCH_UP_MAX)
        catchUpRunning = true
        scope.launch {
            val got = runCatching {
                withContext(Dispatchers.IO) {
                    wallLoader.retry(
                        targets,
                        onStat = { key, count, picRate, ms -> recordSiteStat(key, count, picRate, ms) },
                        onFail = { key, reason -> runCatching { Store.saveSiteError(context, key, reason) } }
                    )
                }
            }.getOrDefault(emptyList())
            if (got.isNotEmpty()) {
                val live = wallSources.associateBy { it.site.key }.toMutableMap()
                got.forEach { row -> live[row.site.key] = row.copy(items = row.items.withProxy(imgProxy)) }
                rows = publishWall(live.values.toList())
                withContext(Dispatchers.IO) { runCatching { WallCache.save(context, wallSources) } }
                status = "${rows.sumOf { it.items.size }} 部片 · ${wallSources.size} 源 · 已补全" + proxyNote()
            }
            catchUpRunning = false
        }
    }

    /**
     * 后台补图：墙上还有没封面的卡，就拿片名回各站搜一遍（[PosterFiller]）。
     * 补到几张就重发一次墙，用户是看着图一张张"长出来"，而不是等一个转圈等到放弃。
     */
    private fun schedulePosterFill() {
        if (posterRounds >= POSTER_ROUNDS_MAX) return
        if (posterJob?.isActive == true) return
        // 带上「这张卡是从哪个站来的」：补图第一步就是回它自己站的详情页要 pic
        val missing = wallSources
            .flatMap { row -> row.items.map { vod -> row.site to vod } }
            .filter { it.second.pic.isBlank() }
        if (missing.isEmpty()) return
        // 搜索要挑「本来就带图」的站去搜：覆盖率低的站连自己列表都没图，拿它搜等于原地打转
        val pool = wallSources
            .map { row ->
                val total = row.items.size.coerceAtLeast(1)
                row.site to (row.items.count { it.pic.isNotBlank() }.toDouble() / total)
            }
            .sortedByDescending { it.second }
            .map { it.first }
        posterRounds++
        posterJob = scope.launch {
            val added = runCatching { withContext(Dispatchers.IO) { PosterFiller.fill(cms, missing, pool) } }
                .getOrDefault(0)
            if (added > 0 && wallSources.isNotEmpty()) {
                rows = publishWall(wallSources)
                withContext(Dispatchers.IO) { runCatching { WallCache.save(context, wallSources) } }
            }
            // 一轮补完还缺，就再来一轮（[POSTER_ROUNDS_MAX] 轮兜住：补图是锦上添花，不能变成后台常驻下载器）
            if (added > 0) schedulePosterFill()
        }
    }

    /** 状态栏的一句话提示：海报是走局域网缓存还是直连源站。 */
    private fun proxyNote(): String = if (imgProxy.enabled) " · 海报走缓存代理" else ""

    /**
     * 没拿到 `imgProxy` 字段（配置里没有这个键）时，退一步按增强服务地址推一个：
     * 同一个后端必然同时暴露 `/api/v1/img`。
     */
    private fun proxyForServer(): ImgProxy {
        val base = serverUrl.trim().trimEnd('/')
        if (base.isEmpty()) return ImgProxy()
        return ImgProxy(template = "$base/api/v1/img?u=")
    }

    /** 增强服务本身也是一个标准 type 1 CMS，所以拼一个伪站点给详情/分类/搜引用。 */
    private fun resolveServerSite(): TvSite? {
        val base = serverUrl.trim().trimEnd('/')
        if (base.isEmpty()) return null
        return TvSite(key = "mediafusion", name = "MediaFusion 增强", api = "$base/api/v1/tvbox/vod", type = 1)
    }

    /**
     * 详情页「相关推荐」。
     *
     * 先用影视墙上同类型的片顶上（0 请求、立刻有内容），再拿该站的分类页补一版更好的：
     * 分类表里有 typeName → typeId 的映射（`siteClasses`），所以能直接请求同类型第一页。
     * 拿不到就保持本地那版，绝不为了「推荐」把详情页卡住。
     */
    fun loadRelated(vod: Vod, site: TvSite) {
        related = emptyList()
        relatedNote = ""
        val typeName = vod.typeName.trim()
        val local = wallSources
            .flatMap { row -> row.items.map { it } }
            .filter { it.id != vod.id && typeName.isNotBlank() && it.typeName == typeName }
            .distinctBy { it.name }
            .take(18)
        related = local
        if (typeName.isBlank()) return
        val typeId = siteClasses[site.key].orEmpty()
            .firstOrNull { it.typeName == typeName }?.typeId
        if (typeId.isNullOrBlank()) return
        scope.launch {
            val page = withTimeoutOrNull(10_000L) {
                runCatching { cms.category(site, typeId, 1) }.getOrNull()
            }
            val list = page?.list.orEmpty()
                .filter { it.id != vod.id && !Aggregator.sameFilm(it.name, vod.name) }
                .take(18)
            if (list.isNotEmpty()) {
                related = list.withProxy(imgProxy)
                relatedNote = "「$typeName」同类 · 来自 ${site.name}"
            }
        }
    }

    fun openDetail(vod: Vod, site: TvSite, rowKey: String = "", origin: Screen = screen) {
        rememberFocus(origin.tag, rowKey, "${site.key}|${vod.id}")
        // 从详情页的「相关推荐」再进详情时不要覆盖回退目标：
        // 否则 detailOrigin 会变成 Detail 自己，按返回就在详情页里打转，永远回不到列表。
        detailOrigin = if (origin == Screen.Detail) detailOrigin else origin
        current = vod
        currentSite = site
        screen = Screen.Detail
        detailAlts = emptyList()
        detailAltNote = ""
        loadRelated(vod, site)
        if (vod.playUrl.isNotBlank()) return
        scope.launch {
            detailLoading = true
            val detail = detailCache["${site.key}|${vod.id}"]
                ?: runCatching { cms.detail(site, vod.id) }.getOrNull()
            if (detail != null) current = richerVod(current ?: vod, detail).withProxy(imgProxy)
            detailLoading = false
            if (detail == null || detail.playUrl.isBlank()) findPlayableAlts(vod, site)
        }
    }

    /**
     * 详情页兜底：当前源拿不到线路时，去其它站点找**能播**的同名片。
     *
     * 影视仓里点到一个解析不出来的源，用户就地在同一页换源；我们原来只有一个
     * 「换个源试试」按钮回来源页，而来源页常常只有 1 个源（饭太硬那种聚合行），
     * 点回去还是那一个 —— 等于死路。
     */
    private fun findPlayableAlts(vod: Vod, site: TvSite) {
        if (detailAltLoading) return
        val pool = (sites + wallSources.map { it.site } + rows.map { it.site })
            .distinctBy { it.key }
            .filter { it.searchable && it.key != site.key }
        if (pool.isEmpty()) {
            detailAltNote = "没有其它可用站点可以换源"
            return
        }
        scope.launch {
            detailAltLoading = true
            detailAltNote = "正在 ${pool.size} 个站点里找能播的源…"
            val hits = runCatching {
                searchLoader.search(pool, vod.name, limitPerSite = 6, timeoutMs = 12_000)
            }.getOrDefault(emptyList())
                .filter { Aggregator.sameFilm(vod, it.vod) }
                .distinctBy { it.site.key }
            val found = mutableListOf<SourcedVod>()
            var richer: Vod? = null
            hits.chunked(4).forEach { batch ->
                val jobs = batch.map { hit ->
                    async(Dispatchers.IO) {
                        val key = "${hit.site.key}|${hit.vod.id}"
                        val d = detailCache[key] ?: withTimeoutOrNull(10_000L) {
                            runCatching { cms.detail(hit.site, hit.vod.id) }.getOrNull()
                        }
                        if (d == null || d.playUrl.isBlank()) return@async null
                        detailCache[key] = d
                        SourcedVod(richerVod(hit.vod, d).withProxy(imgProxy), hit.site) to d
                    }
                }
                jobs.forEach { job ->
                    val pair = job.await() ?: return@forEach
                    found += pair.first
                    if (richer == null && pair.second.content.isNotBlank()) richer = pair.second
                }
            }
            detailAlts = found.distinctBy { it.site.key }
            detailAltLoading = false
            detailAltNote = if (detailAlts.isEmpty()) {
                "全部站点都没有这部片的可播线路"
            } else {
                "在 ${detailAlts.size} 个站点找到可播的源，点一下就播"
            }
            // spider 站给的详情常常只有片名、简介是空的；顺手用真拿到货的那个源补全
            val r = richer
            val cur = current
            if (r != null && cur != null && cur.content.isBlank()) {
                current = richerVod(cur, r).withProxy(imgProxy)
            }
        }
    }

    /** 详情页里直接换源：切到另一个站的同一条片，不用退回来源页重挑。 */
    fun switchDetailSite(item: SourcedVod) {
        currentSite = item.site
        current = item.vod
        detailAlts = emptyList()
        detailAltNote = ""
        loadRelated(item.vod, item.site)
        val cached = detailCache["${item.site.key}|${item.vod.id}"]
        if (cached != null && cached.playUrl.isNotBlank()) {
            current = richerVod(item.vod, cached).withProxy(imgProxy)
            detailLoading = false
            return
        }
        scope.launch {
            detailLoading = true
            val detail = runCatching { cms.detail(item.site, item.vod.id) }.getOrNull()
            if (detail != null) current = richerVod(item.vod, detail).withProxy(imgProxy)
            detailLoading = false
            if (detail == null || detail.playUrl.isBlank()) findPlayableAlts(item.vod, item.site)
        }
    }

    // ------------------------------------------------------------ 分类浏览

    fun openCategory(site: TvSite) {
        browseSite = site
        browseFilter = emptyMap()
        browseItems = emptyList()
        browsePage = 1
        browseHasMore = true
        browseLoading = false
        browseError = null
        val cached = siteClasses[site.key].orEmpty()
        val first = cached.firstOrNull()
        browseClass = first
        screen = Screen.Category
        // 苹果 CMS 铺墙时拿到的是「详情接口的 1 条占位分类」，这种不可信：
        // 站里明明有 30 多个分类，照着那 1 条去取片只会回 0 部。少于 2 条就当没有，重新按 ac=list 取。
        val usable = first != null && (site.isSpider || cached.size > 1)
        if (!usable) {
            // 墙还没铺到这个站（或者它刚才没回包）时，分类表是空的。
            // 以前这里直接退化成「该分类下没有内容」——用户看到的是「站里明明有片，分类页却是空的」。
            // 影视仓的做法是进分类页就先把这个站的分类拉一遍，这里照做。
            browseClass = null
            loadSiteClasses(site)
        } else {
            loadCategoryPage(reset = true, autoSkip = true)
        }
    }

    /** 分类页在拉站点分类表时的状态（跟分页加载分开，否则会互相锁死）。 */
    var browseClassesLoading by mutableStateOf(false)
        private set

    var browseClassesError by mutableStateOf<String?>(null)
        private set

    /** 用户点的这一格分类，站点自己就是空的（不是加载失败，也不代表 App 坏了）。 */
    var browseEmptyClass by mutableStateOf(false)
        private set

    private fun loadSiteClasses(site: TvSite) {
        if (browseClassesLoading) return
        browseClassesLoading = true
        browseClassesError = null
        scope.launch {
            // 苹果 CMS 的详情接口只回 1 条占位分类，完整分类表要走 ac=list（CmsClient.classes 已处理）
            val classes = runCatching { cms.classes(site) }.getOrDefault(emptyList())
            browseClassesLoading = false
            if (classes.isEmpty()) {
                browseClassesError = "这个源没返回分类（可能只支持搜索，或这会儿接口不通）"
                return@launch
            }
            siteClasses = siteClasses + (site.key to classes)
            // 有些站的第一个分类是空壳（实测非凡「电影片」t=1 回 0 条，动作片 t=6 才 4652 条）。
            // 进页就落在空分类上，用户看到的就是「站里有 10 万部片，分类页却说没有内容」。
            // 这里先并发试前几个分类，挑第一个真出片的当默认分类。
            val picked = pickFirstNonEmptyClass(site, classes)
            // 用户可能已经返回上一页了：只有还停在这个站才继续往下取片
            if (browseSite?.key != site.key) return@launch
            browseClass = picked
            loadCategoryPage(reset = true, autoSkip = true)
        }
    }

    /** 取前几个分类各试一页，挑第一个真出片的；都不出片就退回第一个分类（交给页面给准确提示）。 */
    private suspend fun pickFirstNonEmptyClass(site: TvSite, classes: List<VodClass>): VodClass = coroutineScope {
        val head = classes.take(6)
        if (head.isEmpty()) return@coroutineScope classes.first()
        val probes = head.map { cls ->
            async(Dispatchers.IO) {
                val page = runCatching { cms.category(site, cls.typeId, 1) }.getOrNull()
                cls to page?.list.orEmpty().size
            }
        }
        val hits = probes.awaitAll()
        hits.firstOrNull { it.second > 0 }?.first ?: classes.first()
    }

    /** 当前分类之后，往后找一个真出片的分类（用于自动跳过空壳分类）。 */
    private suspend fun nextNonEmptyClass(site: TvSite, current: VodClass): VodClass? = coroutineScope {
        val classes = siteClasses[site.key].orEmpty()
        val from = classes.indexOfFirst { it.typeId == current.typeId }.coerceAtLeast(0) + 1
        val tail = classes.drop(from).take(6)
        if (tail.isEmpty()) return@coroutineScope null
        val probes = tail.map { cls ->
            async(Dispatchers.IO) {
                val page = runCatching { cms.category(site, cls.typeId, 1) }.getOrNull()
                cls to page?.list.orEmpty().size
            }
        }
        probes.awaitAll().firstOrNull { it.second > 0 }?.first
    }

    /** 分类页「重试」：分类表都没拉到时先补分类，再拉分页。 */
    fun retryClasses() {
        val site = browseSite ?: return
        val cached = siteClasses[site.key].orEmpty()
        // 同上：1 条的「占位分类」不可信，重试也要按 ac=list 重新取
        if (cached.size <= 1 && !site.isSpider) loadSiteClasses(site) else loadCategoryPage(reset = true)
    }

    fun selectClass(cls: VodClass) {
        if (browseClass?.typeId == cls.typeId) return
        browseClass = cls
        // 换了分类，上一个分类的筛选维度不一定还成立，清掉重来（影视仓也是这么做的）
        browseFilter = emptyMap()
        browseItems = emptyList()
        browsePage = 1
        browseHasMore = true
        browseEmptyClass = false
        loadCategoryPage(reset = true)
    }

    /** 点筛选条：同一个 key 再点一次同值 = 取消（等价于「全部」）。 */
    fun selectFilter(key: String, value: String) {
        val next = browseFilter.toMutableMap()
        if (value.isBlank() || next[key] == value) next.remove(key) else next[key] = value
        browseFilter = next
        browseItems = emptyList()
        browsePage = 1
        browseHasMore = true
        browseEmptyClass = false
        loadCategoryPage(reset = true)
    }

    fun clearFilters() {
        if (browseFilter.isEmpty()) return
        browseFilter = emptyMap()
        browseItems = emptyList()
        browsePage = 1
        browseHasMore = true
        browseEmptyClass = false
        loadCategoryPage(reset = true)
    }

    fun loadMoreCategory() {
        if (browseLoading || !browseHasMore) return
        loadCategoryPage(reset = false)
    }

    private fun loadCategoryPage(reset: Boolean, autoSkip: Boolean = false) {
        val site = browseSite ?: return
        val cls = browseClass ?: return
        if (browseLoading) return
        // 同步置 loading：以前是在协程里置，中间那一帧「空 + 没在加载」会让页面闪一下
        // 「该分类下没有内容」，看起来像是这个分类真的没片。
        browseLoading = true
        if (reset) browseError = null
        scope.launch {
            val nextPage = if (reset) 1 else browsePage + 1
            val page = runCatching {
                cms.category(site, cls.typeId, nextPage, browseFilter)
            }.getOrNull()
            if (page == null) {
                browseHasMore = false
                browseLoading = false
                browseError = "这个源这会儿没返回内容，可能是网络或接口临时不通"
                return@launch
            }
            if (page.list.isEmpty()) {
                // 默认落在站点给的「空壳分类」上时自动往后找一个有片的分类。
                // 注意：这里必须在本协程里直接取，不能再递归调 loadCategoryPage——
                // 那样会被上面的 browseLoading 守卫挡回去，loading 一直不落，界面就卡在「正在加载」。
                if (reset && autoSkip) {
                    val next = runCatching { nextNonEmptyClass(site, cls) }.getOrNull()
                    if (next != null) {
                        val page2 = runCatching { cms.category(site, next.typeId, 1, browseFilter) }.getOrNull()
                        if (page2 != null && page2.list.isNotEmpty()) {
                            browseClass = next
                            browsePage = 1
                            browseHasMore = true
                            browseItems = page2.list.withProxy(imgProxy)
                            browseLoading = false
                            browseError = null
                            return@launch
                        }
                    }
                }
                browseHasMore = false
                browseLoading = false
                browseError = null
                browseEmptyClass = reset && browsePage == 1
                return@launch
            }
            browseEmptyClass = false
            val before = if (reset) emptyList() else browseItems
            val merged = (before + page.list).distinctBy { "${it.id}|${it.name}" }
            browseItems = merged.withProxy(imgProxy)
            // 有的源不认 page 参数，第 2 页把第 1 页原样返回；
            // 一条新片都没加进来就别再往上加页码，页头也不会莫名显示「第 2 页」。
            if (!reset && merged.size == before.size) {
                browseHasMore = false
                browseLoading = false
                return@launch
            }
            browsePage = nextPage
            // 没有 total 字段的源靠“本页是否带来新条目”判断是否到底
            browseHasMore = merged.size > before.size && nextPage < 60
            browseLoading = false
        }
    }

    /** 分类页空态上的「重试」：重跑当前分类第 1 页。 */
    fun retryCategory() {
        if (browseLoading) return
        browseItems = emptyList()
        browsePage = 1
        browseHasMore = true
        browseEmptyClass = false
        loadCategoryPage(reset = true)
    }

    // ---------------------------------------------------------------- 搜索

    fun updateSearchQuery(query: String) {
        searchQuery = query
    }

    fun runSearch() {
        val query = searchQuery.trim()
        if (query.isEmpty()) return
        val targets = sites.filter { it.searchable }
        if (targets.isEmpty()) {
            searchInfo = "没有可搜索的站点，先在资源设置里加载接口"
            return
        }
        rememberSearch(query)
        scope.launch {
            searchLoading = true
            searchInfo = "正在并发搜索 ${targets.size} 个站点…"
            // 结果「陆续长出来」，不再等全部站点：spider 站的查询是阻塞的 JS 调用，
            // 外层的 withTimeout 取消不掉它，以前 97 个站里只要有一个慢站，整页就永远
            // 停在「正在并发查询各站点…」。现在每站一回来就并进列表，15 秒到点先给结果。
            val acc = java.util.Collections.synchronizedList(mutableListOf<SourcedVod>())
            val total = targets.size
            val counter = java.util.concurrent.atomic.AtomicInteger(0)
            targets.forEach { target ->
                scope.launch(Dispatchers.IO) {
                    val page = runCatching { CmsClient().search(target, query, 1) }.getOrNull()
                    val list = page?.list?.take(20)?.map { SourcedVod(it, target) }.orEmpty()
                    if (list.isNotEmpty()) acc.addAll(list)
                    val done = counter.incrementAndGet()
                    withContext(Dispatchers.Main.immediate) {
                        val arranged = searchLoader.arrange(acc.toList(), query)
                        searchResults = arranged.map { it.copy(vod = it.vod.withProxy(imgProxy)) }
                        if (done >= total) {
                            searchInfo = if (arranged.isEmpty()) {
                                "没有找到「$query」"
                            } else {
                                "「$query」命中 ${arranged.size} 条（已跨站去重）"
                            }
                            searchLoading = false
                        } else {
                            searchInfo = "「$query」已有 ${arranged.size} 条，$done/$total 个站点已回…"
                        }
                    }
                }
            }
            // 到点强制收尾：慢站继续在后台跑，结果到了也不会再更新界面（用户已经做了别的操作）
            delay(15_000)
            if (searchLoading) {
                val arranged = searchLoader.arrange(acc.toList(), query)
                searchResults = arranged.map { it.copy(vod = it.vod.withProxy(imgProxy)) }
                searchInfo = if (arranged.isEmpty()) {
                    "「$query」暂时没有结果（${counter.get()}/$total 站点已回，慢站可能还在路上）"
                } else {
                    "「$query」命中 ${arranged.size} 条（${counter.get()}/$total 站点已回）"
                }
                searchLoading = false
            }
        }
    }

    // ------------------------------------------------------------ 播放

    fun play(vod: Vod, site: TvSite, line: PlayLine, lineIndex: Int, episode: Episode, episodeIndex: Int, startMs: Long = 0L) {
        if (episode.url.isBlank()) {
            // 以前这里直接 return：点「播放」什么都不发生，用户以为按钮坏了。
            // 这条线没有地址就顺着找同片里第一条真能播的线路，一步到位，并说明为什么换线。
            val alt = PlayParser.lines(vod, site.api)
                .asSequence()
                .flatMap { l -> l.episodes.asSequence().map { l to it } }
                .firstOrNull { (_, e) -> e.url.startsWith("http") }
            if (alt != null && alt.second.url != episode.url) {
                android.widget.Toast
                    .makeText(context, "「${line.name}」没有可播地址，已切到「${alt.first.name}」", android.widget.Toast.LENGTH_SHORT)
                    .show()
                play(vod, site, alt.first, 0, alt.second, 0, startMs)
            } else {
                android.widget.Toast
                    .makeText(context, "这个源没有可播地址，换个源试试", android.widget.Toast.LENGTH_SHORT)
                    .show()
            }
            return
        }
        rememberLine(line.name)
        val entry = HistoryEntry(
            site = StoredSite.of(site),
            vodId = vod.id,
            name = vod.name,
            pic = vod.pic,
            remarks = vod.remarks,
            year = vod.year,
            lineIndex = lineIndex,
            lineName = line.name,
            episodeIndex = episodeIndex,
            episodeName = episode.name,
            episodeUrl = episode.url,
            positionMs = startMs,
            durationMs = 0L,
            updatedAt = System.currentTimeMillis()
        )
        launchPlayer(episode.url, "${vod.name} ${episode.name}".trim(), entry, sessionFor(vod, site, lineIndex, episodeIndex, startMs))
    }

    /**
     * 打包一份播放会话：整部片的所有线路 + 其它源。
     * 播放页拿到它才能像影视仓那样选集、切线路、换源，而不是只播一条地址、出事只能退出去。
     */
    private fun sessionFor(
        vod: Vod,
        site: TvSite,
        lineIndex: Int,
        episodeIndex: Int,
        startMs: Long
    ): PlayerSession {
        val lines = runCatching { PlayParser.lines(vod, site.api) }.getOrDefault(emptyList())
        val sources = aggSources
            .filter { it.vod.id.isNotBlank() }
            .map { SessionSource(SessionSite.of(it.site), it.vod.id, it.site.name) }
        return PlayerSession(
            vodName = vod.name,
            vodId = vod.id,
            site = SessionSite.of(site),
            lines = lines,
            lineIndex = lineIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0)),
            episodeIndex = episodeIndex,
            startMs = startMs,
            sources = sources
        )
    }

    /**
     * 给「继续观看 / 历史」这类不在墙上的条目补海报。
     * 这些条目存的是当时那条记录的 pic，源不给图时就是空的，界面上会变成「士」「紫」这种首字占位；
     * 而海报库里同一部片很可能已经有图（墙上那张），按干净片名取回来贴上就行。
     */
    fun withPoster(vod: Vod): Vod {
        if (vod.pic.isNotBlank()) return vod
        val key = Aggregator.nameKey(vod.name)
        val hit = PosterStore.get(key)
        return if (hit.isNotBlank()) vod.copy(pic = hit) else vod
    }

    /** 正在单点补图的片名（归一后）：同一张卡反复重组时不要把它搜上好几遍。 */
    private val posterPending = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * 按需补一张封面（卡片那边喊过来的）。
     *
     * 墙上的缺图是整轮补的（[schedulePosterFill]），但「继续观看 / 收藏」里的片墙上不一定有，
     * 光等整轮补图就是永远的首字占位（真机上的「士」就是这么来的）。这里单补一张：
     * 先回它自己那个站问详情，再走豆瓣/站内搜；补到写进 [PosterStore] 并 bump 版本，卡片自己换图。
     */
    private fun ensurePoster(vod: Vod) {
        val name = vod.name
        if (name.isBlank() || vod.pic.isNotBlank()) return
        val key = Aggregator.nameKey(name)
        if (key.isBlank() || PosterStore.get(key).isNotBlank()) return
        if (!posterPending.add(key)) return
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    // 搜图要挑「本来就带图」的站：覆盖率低的站连自己列表都没图，拿它搜等于原地打转
                    val pool = wallSources
                        .map { row ->
                            val total = row.items.size.coerceAtLeast(1)
                            row.site to (row.items.count { it.pic.isNotBlank() }.toDouble() / total)
                        }
                        .sortedByDescending { it.second }
                        .map { it.first }
                        .ifEmpty { sites }
                    val owner = wallSources.firstOrNull { row ->
                        row.items.any { Aggregator.nameKey(it.name) == key }
                    }?.site ?: pool.firstOrNull() ?: return@withContext
                    PosterFiller.fill(cms, listOf(owner to vod), pool)
                }
            }
            posterPending.remove(key)
        }
    }

    /** 从历史里直接续播（URL 可能过期，过期就提示回详情重选线路）。 */
    fun resume(entry: HistoryEntry) {
        if (entry.episodeUrl.isBlank()) {
            status = "这条记录没有可用地址，请进详情重新选择线路"
            return
        }
        launchPlayer(
            entry.episodeUrl,
            "${entry.name} ${entry.episodeName}".trim(),
            entry.copy(updatedAt = System.currentTimeMillis()),
            null
        )
    }

    private fun launchPlayer(
        url: String,
        title: String,
        entry: HistoryEntry,
        session: PlayerSession?,
        previewSec: Int = 0
    ) {
        val intent = Intent(context, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_URL, url)
            .putExtra(PlayerActivity.EXTRA_TITLE, title)
            .putExtra(PlayerActivity.EXTRA_PROGRESS, Library.entryToJson(entry))
            .putExtra(PlayerActivity.EXTRA_SESSION, session?.toJson().orEmpty())
            .putExtra(PlayerActivity.EXTRA_PARSES, encodeParses(parses))
            .putExtra(PlayerActivity.EXTRA_PREVIEW, previewSec)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    // ------------------------------------------------------------ 收藏 / 历史

    fun isFavorite(vod: Vod?, site: TvSite?): Boolean {
        if (vod == null || site == null) return false
        return favorites.any { it.site.key == site.key && it.vodId == vod.id }
    }

    /** 一句轻提示（电视端/手机端都能用，不需要 Compose 的 Snackbar 宿主）。 */
    fun toast(msg: String) {
        runCatching {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 聚合卡没带 site（墙上/搜索的 Vod 可能只记了 sourceKeys），按 sourceKeys 找回一个真实站点；
     * 一个都找不回来（比如源站已被停用/配置换了）就返回 null，调用方就不收藏，免得存进一条点不开的记录。
     */
    private fun siteForVod(vod: Vod): TvSite? {
        vod.sourceKeys.forEach { key ->
            sites.firstOrNull { it.key == key }?.let { return it }
        }
        return sites.firstOrNull()
    }

    /**
     * 长按海报「直接收藏/取消收藏」：影视仓长按海报就是这个行为，
     * 省掉「点进详情→再点收藏」两步。不开账号也能用，数据只落在本机 SharedPreferences。
     */
    fun quickToggleFavorite(vod: Vod, site: TvSite? = null) {
        val target = site ?: siteForVod(vod) ?: run {
            toast("这部片暂时找不到可收藏的源")
            return
        }
        val wasFavorite = isFavorite(vod, target)
        toggleFavorite(vod, target)
        toast(if (wasFavorite) "已取消收藏「${vod.name}」" else "已收藏「${vod.name}」，在「收藏·历史」里")
    }

    fun toggleFavorite(vod: Vod, site: TvSite) {
        val existing = favorites.firstOrNull { it.site.key == site.key && it.vodId == vod.id }
        favorites = if (existing != null) {
            favorites - existing
        } else {
            listOf(
                FavoriteEntry(
                    site = StoredSite.of(site),
                    vodId = vod.id,
                    name = vod.name,
                    pic = vod.pic,
                    remarks = vod.remarks,
                    year = vod.year,
                    addedAt = System.currentTimeMillis()
                )
            ) + favorites
        }
        Library.saveFavorites(context, favorites)
    }

    fun historyFor(vod: Vod?, site: TvSite?): HistoryEntry? {
        if (vod == null || site == null) return null
        return history.firstOrNull { it.site.key == site.key && it.vodId == vod.id }
    }

    fun removeHistory(entry: HistoryEntry) {
        history = Library.removeHistory(context, entry.site.key, entry.vodId)
    }

    fun clearHistory() {
        history = Library.clearHistory(context)
    }

    fun removeFavorite(entry: FavoriteEntry) {
        favorites = favorites - entry
        Library.saveFavorites(context, favorites)
    }

    /** 清空收藏（收藏页「清空收藏」按钮）：只动收藏，观看记录不受影响。 */
    fun clearFavorites() {
        favorites = emptyList()
        Library.saveFavorites(context, favorites)
    }

    // ------------------------------------------------------------------ 备份 / 恢复 / 数据维护

    /** 设置页「备份与恢复」那一行显示的结论（成功路径、文件位置、条数）。 */
    var dataNote by mutableStateOf("")

    fun exportBackup() {
        runCatching { Backup.export(context, BuildConfig.VERSION_NAME) }
            .onSuccess { (json, file) ->
                dataNote = buildString {
                    append("已导出 ${json.length} 字节，JSON 已复制到剪贴板")
                    if (file != null) append("；文件：${file.absolutePath}")
                }
            }
            .onFailure { dataNote = "导出失败：${it.message}" }
    }

    /** 从剪贴板恢复：电视上没法选文件，剪贴板是最省事的通道（手机传过来即可）。 */
    fun importBackupFromClipboard() {
        val text = Backup.clipboardText(context)
        val result = runCatching { Backup.import(context, text) }.getOrElse { "恢复失败：${it.message}" }
        dataNote = result
        // 恢复完立刻把内存态对齐，否则界面还是旧配置
        configUrl = Store.configUrl(context)
        serverUrl = Store.serverUrl(context)
        forceCompact = Store.forceCompact(context)
        parses = decodeParses(Store.parsesJson(context))
        quarkCookie = Store.quarkCookie(context)
        baiduBduss = Store.baiduBduss(context)
        alistUrl = Store.alistUrl(context)
        favorites = Library.favorites(context)
        history = Library.history(context)
    }

    fun applyHistoryLimit(limit: Int) {
        Store.saveHistoryLimit(context, limit)
        val trimmed = Library.history(context).take(limit)
        Library.saveHistory(context, trimmed)
        history = trimmed
        dataNote = "观看历史最多保留 $limit 条（已按新上限裁剪）"
    }

    fun clearViewingHistory() {
        history = Library.clearHistory(context)
        dataNote = "观看历史已清空"
    }

    fun clearCrashLog() {
        CrashGuard.clear(context)
        dataNote = "崩溃日志已清除"
    }

    fun hasCrashLog(): Boolean = CrashGuard.read(context).isNotBlank()
}
