package com.cinewall.tv.data

import java.net.URLEncoder

/** 一个采集站点：type 0 = XML CMS，type 1 = JSON CMS。 */
data class TvSite(
    val key: String,
    val name: String,
    val api: String,
    val type: Int = 1,
    val searchable: Boolean = true,
    val header: Map<String, String> = emptyMap(),
    /** type 3 的 spider 类名（配置里 `api` 字段原值，例如 csp_NewDouBanGuard）。 */
    val spiderApi: String = "",
    /** 该站点的 ext（TVBox 里是字符串或对象，这里统一成 JSON 文本）。 */
    val ext: String = "",
    /** spider 包地址（去掉 `;md5;` 之后的部分）。 */
    val jarUrl: String = "",
    val jarMd5: String = "",
    /** 站点 `filters` 原始 JSON 文本：分类页的「地区/年份/类型」筛选条靠它。 */
    val filtersText: String = ""
) {
    val isSpider: Boolean get() = spiderApi.isNotBlank()
}

data class VodClass(val typeId: String, val typeName: String)

/**
 * TVBox 配置里的 `parses` —— JSON 解析接口。
 *
 * 这是影视仓能播「分享页」线路的真正原因：CMS/spider 返回的 `vod_play_url` 经常不是流地址，
 * 而是 `https://xx.com/share/abc123` 这种网页。TVBox 不会直接把网页丢给播放器，它按顺序去问
 * 配置里这一串解析接口（优酷/QQ/奇艺/芒果各类解析），谁先吐出 `m3u8/mp4` 就用谁。
 *
 * `type`: 0 = 直接把播放地址拼在接口 url 后面（`url + encode(播放地址)`）；
 *         1 = POST `url=encode(播放地址)`。`ext` 是 JSON 文本，里面可能带 `header`。
 */
data class ParseApi(
    val name: String,
    val type: Int = 0,
    val url: String = "",
    val ext: String = ""
)

data class Vod(
    val id: String,
    val name: String,
    val pic: String = "",
    /** 横版剧照：只有增强服务（TMDB）能给，普通 CMS 源为空。 */
    val backdrop: String = "",
    val remarks: String = "",
    val year: String = "",
    val area: String = "",
    val actor: String = "",
    val director: String = "",
    val content: String = "",
    val playFrom: String = "",
    val playUrl: String = "",
    val typeName: String = "",
    val score: String = "",
    /**
     * 聚合后的源数量（1 = 只有一个站有，0 = 未聚合）。
     * 置顶聚合行靠它在卡片角上标「3 源」，用户一眼知道这部片在几个站能看。
     */
    val sourceCount: Int = 0,
    /** 聚合里各源站点名，顿号连接（卡片展开/调试用，小于 2 个源时为空）。 */
    val sourceNames: String = "",
    /**
     * 聚合时记下「哪些站的货架上有这部片」。点进聚合卡时先用它把源列表摆满，
     * 不依赖各站的 search 接口（很多 spider 站 search 是空的），也不会先空一会儿再长出来。
     */
    val sourceKeys: List<String> = emptyList()
)

data class CmsPage(
    val classes: List<VodClass> = emptyList(),
    val list: List<Vod> = emptyList(),
    val page: Int = 1,
    val pageCount: Int = 1,
    /**
     * 站点自带的 `filters` 原始 JSON（对象，key=typeId）。
     * spider 站的筛选条不在配置里，而是由它自己的首页接口吐出来——
     * 影视仓分类页那排「地区/年份/类型」对这类站点照样有，靠的就是这里。
     */
    val filters: String = ""
)

/** 影视墙的一行：站点 + 该行的海报集合。 */
data class WallRow(
    val title: String,
    val site: TvSite,
    val items: List<Vod>,
    /** 置顶的「聚合」行：跨站同名合并过，卡片上的 sourceCount 才有意义。 */
    val aggregate: Boolean = false,
    /**
     * 行内唯一 id。聚合墙会按屏切成多段，每段的 site 与 title 都相同（续屏 title 还是空），
     * 拿它们拼 Lazy key 必然撞车 —— 真机上表现为
     * "Key \"sp_xxx|#0\" was already used" 直接崩。key 一律用这个。
     */
    val uid: String = "",
    /**
     * 这一行的片来自哪个分类（`typeId`），「首页加载更多」靠它继续翻页。
     * 首页推荐流常常只有十几条，翻页才是影视仓/FongMi 那种「一直往下滚一直有货」的来源。
     */
    val typeId: String = ""
)

/** 跨站搜索/聚合后的条目：必须记住它来自哪个站点，详情与播放都要用。 */
data class SourcedVod(val vod: Vod, val site: TvSite)

/** 一次影视墙装配的产物：行 + 各站点的分类，分类页要用。 */
data class WallBuild(
    val rows: List<WallRow>,
    val classes: Map<String, List<VodClass>>,
    /** 参与探测但没出片的站点数：直接写进状态栏，别让用户对着空行猜原因。 */
    val noGood: Int = 0,
    /** 参与探测的站点总数。 */
    val probed: Int = 0,
    /**
     * 这一轮没赶上（或不响应）的站点。
     * 首屏为了不干等，够 4 行就收尾并取消剩下的 worker，慢站点全在这份名单里；
     * 调用方拿它去做「后台补收」，墙才会越滚越全，而不是被一次收尾定死。
     */
    val failed: List<TvSite> = emptyList(),
    /**
     * 各站点自带的 `filters` 原始 JSON（key=站点 key）。
     * 配置里没写 filters 的 spider 站，筛选条就靠它——影视仓对这类站点照样有「地区/年份」。
     */
    val filters: Map<String, String> = emptyMap(),
    /**
     * 这一轮没出片的站点 → 失败原因（"超时" / "HTTP 403" / "DNS 解析失败" …）。
     * 设置页直接显示它：墙上少一行时，用户能自己判断是源站挂了、还是自家网络不通，
     * 而不是只会说"又没有资源"。
     */
    val errs: Map<String, String> = emptyMap()
)

data class Episode(val name: String, val url: String)

data class PlayLine(val name: String, val episodes: List<Episode>)

/**
 * 海报代理模板：增强服务（MediaFusion）的 `GET /api/v1/img?u=`。
 *
 * 为什么要它：CMS 源站的海报普遍是 1–2 MB 原图、加载慢，还带防盗链（无 Referer 直接 403）。
 * 电视盒子既没有余量拉这么大图，也没有浏览器那套 Referer。服务端抓一次、压成 480px
 * 存盘，之后每台设备都从局域网拿几十 KB，这才是墙能“一屏秒出”的前提。
 *
 * 模板来自 `GET /api/v1/tvbox/config` 的 `imgProxy` 字段，例如
 * `http://192.168.1.11:18091/api/v1/img?w=480&u=`。为空表示没配增强服务，走直连。
 */
data class ImgProxy(val template: String = "", val width: Int = 480,
                    val backdropWidth: Int = 780) {

    val enabled: Boolean get() = template.startsWith("http", ignoreCase = true)

    private val endpoint: String
        get() = template.substringBefore('?')

    private val endpointHost: String
        get() = endpoint.substringAfter("://", "").substringBefore('/')

    /**
     * 把远程海报换成代理地址。三种情况保持原样：没配代理、非 http 地址、
     * 以及本来就指向本服务（`/artwork/…` 已经本地化，再套一层纯属白跑一趟）。
     */
    fun of(url: String, targetWidth: Int = width): String {
        if (!enabled || url.isBlank()) return url
        if (!url.startsWith("http", ignoreCase = true)) return url
        val urlHost = url.substringAfter("://", "").substringBefore('/')
        if (urlHost == endpointHost && endpointHost.isNotEmpty()) return url
        if (url.contains("/artwork/")) return url
        return "$endpoint?w=$targetWidth&u=${URLEncoder.encode(url, "UTF-8")}"
    }
}

fun Vod.withProxy(proxy: ImgProxy): Vod =
    if (!proxy.enabled) this
    else copy(pic = proxy.of(pic), backdrop = proxy.of(backdrop, proxy.backdropWidth))

fun List<Vod>.withProxy(proxy: ImgProxy): List<Vod> =
    if (!proxy.enabled) this else map { it.withProxy(proxy) }
