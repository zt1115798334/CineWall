package com.cinewall.tv.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/**
 * TVBox `type 0/1` 采集客户端。
 *
 * 线上契约（按 TVBoxOSC 实测，不要按通用 CMS 文档假设）：
 *  - 首页      GET api            （无参数）
 *  - 分类页    GET api?ac=detail&t=<type_id>&pg=<n>
 *  - 搜索      GET api?wd=<kw>&ac=detail&pg=<n>
 *  - 详情      GET api?ac=detail&ids=<id>
 *
 * 站点 `api` 自身可能已带 `?ac=list` 之类的参数，所以必须增删 query 参数，
 * 不能把 `?ac=detail` 直接拼在字符串后面。
 */
class CmsClient {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        // callTimeout 是 OkHttp 层面唯一能硬掐死整次调用的闸：connect/read 只约束单步，
        // 一个慢慢回包的 spider 站照样能把协程挂在那里，withTimeout 也取消不掉阻塞 IO。
        // 跨站搜索 97 个站里只要有一个这样的站，界面就永远停在「正在并发查询各站点…」。
        .callTimeout(18, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        // 盒子的系统 DNS 常常被污染：实测平板把 `api.ukuapi.com` 解到 108.160.166.49、
        // `caiji.dyttzyapi.com` 解到 69.63.181.12，连上去必然 10s 超时（同地址在电脑上一切正常）。
        // 光"系统解析失败才退回公共 DNS"救不了这种情况——系统解析是"成功"的，只是给错了答案。
        // 所以这里反过来：公共 DNS 先答，系统结果跟在后面兜底（内网域名只有系统解得出）。
        .dns(CachedDns)
        .build()

    /** 拉取任意地址（用于配置/多仓），不带采集语义。 */
    suspend fun raw(url: String, header: Map<String, String> = emptyMap()): String =
        withContext(Dispatchers.IO) {
            val httpUrl = url.toHttpUrlOrNull() ?: throw IOException("地址无效：$url")
            val builder = Request.Builder().url(httpUrl)
            header.forEach { (k, v) -> builder.header(k, v) }
            http.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
        }

    /**
     * 拉字节。配置地址可能返回图片、jar、HTML，只有按 magic 判断才能给出准确诊断，
     * 所以不能一律 `body.string()`（那会把 JPEG 解成乱码字符串）。
     */
    suspend fun rawBytes(url: String, header: Map<String, String> = emptyMap()): ByteArray =
        withContext(Dispatchers.IO) {
            val httpUrl = url.toHttpUrlOrNull() ?: throw IOException("地址无效：$url")
            val builder = Request.Builder().url(httpUrl)
            header.forEach { (k, v) -> builder.header(k, v) }
            http.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                resp.body?.bytes() ?: ByteArray(0)
            }
        }

    /** 按站点 header 与 base url 发采集请求。 */
    suspend fun request(site: TvSite, params: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            val parsed = site.api.toHttpUrlOrNull()
                ?: throw IOException("采集接口地址无效：${site.api}")
            val builder = parsed.newBuilder()
            params.forEach { (k, v) ->
                builder.removeAllQueryParameters(k)
                builder.addQueryParameter(k, v)
            }
            val requestBuilder = Request.Builder().url(builder.build())
            site.header.forEach { (k, v) -> requestBuilder.header(k, v) }
            // 站点失败原因必须能在 logcat 里看到：以前只在设置页显示「上次 0 部」，
            // 到底是 DNS 给错 IP、被源站 403、还是单纯超时，全靠猜。
            try {
                http.newCall(requestBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
            } catch (e: Exception) {
                android.util.Log.w(
                    "CineWallHttp",
                    "site=${site.key} url=${builder.build()} -> ${e.javaClass.simpleName}: ${e.message}"
                )
                throw e
            }
        }

    suspend fun page(site: TvSite, params: Map<String, String>): CmsPage {
        // type 3：不去拼 HTTP 查询串，直接把这一页交给在 App 内运行的 spider。
        // spider 返回的 JSON 与 type 1 完全同构（class/list/page/pagecount），因此复用同一套解析。
        if (site.isSpider) return parseJson(SpiderRuntime.page(site, params))
        val text = request(site, params)
        return if (site.type == 0) parseXml(text) else parseJson(text)
    }

    suspend fun home(site: TvSite): CmsPage =
        // HTTP CMS 走 `ac=detail`：不带这个参数时，苹果 CMS 只回列表字段，
        // vod_pic 全空 —— 影视墙会变成一排灰格子。detail 模式才带海报和线路。
        page(site, if (site.isSpider) emptyMap() else mapOf("ac" to "detail"))

    /**
     * 取站点的**完整分类表**。
     *
     * 苹果 CMS 只有在 `ac=list` 时才吐全部 `class`；`ac=detail` 只回 1 条占位分类
     * （实测非凡 31 类→1 条、无尽 63 类→1 条）。铺墙走 detail 是为了海报，
     * 但分类页必须另外按 list 取一次，否则「分类页点进去 0 部」。
     */
    suspend fun classes(site: TvSite): List<VodClass> {
        if (site.isSpider) return runCatching { home(site).classes }.getOrDefault(emptyList())
        val fromList = runCatching { page(site, mapOf("ac" to "list")).classes }.getOrDefault(emptyList())
        if (fromList.isNotEmpty()) return fromList
        // 少数站不认 ac=list：退回 detail（分类少但不至于空）
        return runCatching { home(site).classes }.getOrDefault(emptyList())
    }

    /**
     * 只取 spider 的首页推荐（`homeVideoContent`）。
     * 影视墙只需要一行海报，走这条路比 `homeContent` 少一大截数据量，也不会把 99 个站的分类表全拉一遍。
     */
    suspend fun homeVideo(site: TvSite): CmsPage =
        if (site.isSpider) parseJson(SpiderRuntime.homeVideo(site)) else CmsPage()

    /**
     * 分类页。`filter` 是筛选条选中项（`{"area":"大陆","year":"2024"}`）：
     * HTTP CMS 走 `f=<json>`，spider 站在 dispatch 里转成 `extend`。
     */
    suspend fun category(
        site: TvSite,
        typeId: String,
        page: Int,
        filter: Map<String, String> = emptyMap()
    ): CmsPage {
        val params = mutableMapOf("ac" to "detail", "t" to typeId, "pg" to page.toString())
        val f = Filters.toJson(filter)
        if (f.isNotEmpty()) params["f"] = f
        return page(site, params)
    }

    suspend fun search(site: TvSite, keyword: String, page: Int): CmsPage =
        page(site, mapOf("wd" to keyword, "ac" to "detail", "pg" to page.toString()))

    suspend fun detail(site: TvSite, id: String): Vod? =
        page(site, mapOf("ac" to "detail", "ids" to id)).list.firstOrNull()

    // ---------------------------------------------------------------- JSON

    private fun parseJson(text: String): CmsPage {
        val root = runCatching { JsonParser.parseString(text) }.getOrNull()
        if (root == null || !root.isJsonObject) return CmsPage()
        val obj = root.asJsonObject
        val classes = obj.arr("class").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val o = element.asJsonObject
            val id = o.str("type_id", "id")
            if (id.isEmpty()) return@mapNotNull null
            VodClass(id, o.str("type_name", "name").ifEmpty { id })
        }
        val list = obj.arr("list").mapNotNull { element ->
            if (element.isJsonObject) parseVod(element.asJsonObject) else null
        }
        val pg = obj.intOr("page", 1)
        val pageCount = obj.intOr("pagecount", obj.intOr("total", 1)).coerceAtLeast(1)
        // filters：spider/部分 CMS 的筛选条随首页一起下发，这里原样带走，分类页按 typeId 拆
        val filters = obj.get("filters")?.takeIf { it.isJsonObject }?.toString().orEmpty()
        return CmsPage(classes, list, pg, pageCount, filters)
    }

    fun parseVod(o: JsonObject): Vod? {
        val id = o.str("vod_id", "id")
        val name = o.str("vod_name", "name")
        if (id.isEmpty() && name.isEmpty()) return null
        return Vod(
            id = id.ifEmpty { name },
            name = name,
            pic = o.str("vod_pic", "pic"),
            backdrop = o.str("vod_backdrop", "backdrop"),
            remarks = o.str("vod_remarks", "note", "vod_note"),
            year = o.str("vod_year", "year"),
            area = o.str("vod_area", "area"),
            actor = o.str("vod_actor", "actor"),
            director = o.str("vod_director", "director"),
            content = stripHtml(o.str("vod_content", "des", "vod_blurb")),
            playFrom = o.str("vod_play_from"),
            playUrl = o.str("vod_play_url"),
            typeName = o.str("type_name", "vod_class"),
            score = o.str("vod_score", "score")
        )
    }

    // ----------------------------------------------------------------- XML

    private fun parseXml(text: String): CmsPage {
        val doc = runCatching {
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(text)))
        }.getOrNull() ?: return CmsPage()

        val classes = mutableListOf<VodClass>()
        val tys = doc.getElementsByTagName("ty")
        for (i in 0 until tys.length) {
            val element = tys.item(i) as? Element ?: continue
            val id = element.getAttribute("id").ifEmpty { element.textContent.trim() }
            val name = element.textContent.trim().ifEmpty { id }
            if (id.isNotEmpty()) classes.add(VodClass(id, name))
        }

        val list = mutableListOf<Vod>()
        val videos = doc.getElementsByTagName("video")
        for (i in 0 until videos.length) {
            val video = videos.item(i) as? Element ?: continue
            val id = childText(video, "id")
            val name = childText(video, "name")
            if (id.isEmpty() && name.isEmpty()) continue

            // <dd flag="线路">集名$url#...</dd>，按 flag 分组后再拼成 $$$ 结构
            val byFlag = LinkedHashMap<String, MutableList<String>>()
            val dds = video.getElementsByTagName("dd")
            for (j in 0 until dds.length) {
                val dd = dds.item(j) as? Element ?: continue
                val flag = dd.getAttribute("flag").ifEmpty { "线路1" }
                val body = dd.textContent.trim()
                if (body.isEmpty()) continue
                byFlag.getOrPut(flag) { mutableListOf() }.add(body)
            }
            list.add(
                Vod(
                    id = id.ifEmpty { name },
                    name = name,
                    pic = childText(video, "pic"),
                    remarks = childText(video, "note"),
                    year = childText(video, "year"),
                    area = childText(video, "area"),
                    actor = childText(video, "actor"),
                    director = childText(video, "director"),
                    content = stripHtml(childText(video, "des")),
                    typeName = childText(video, "type"),
                    playFrom = byFlag.keys.joinToString("$$$"),
                    playUrl = byFlag.values.joinToString("$$$") { it.joinToString("#") }
                )
            )
        }
        return CmsPage(classes, list)
    }

    private fun childText(parent: Element, tag: String): String {
        val nodes = parent.getElementsByTagName(tag)
        return if (nodes.length > 0) nodes.item(0).textContent.trim() else ""
    }

    private fun stripHtml(text: String): String = text
        .replace(Regex("<[^>]*>"), " ")
        .replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    /**
     * 带缓存的 DNS：**系统 DNS 优先**，公共 DNS 只在系统失败或答案明显被污染时兜底。
     *
     * 以前是反过来的（DoH → UDP 公共 DNS → 系统）。在真机上这是灾难：
     * DoH 端点整批不可达，一次解析要走「多个 DoH 端点 × 4s 连接 + 4s 读」再走
     * 「4 个 UDP 服务器 × 3s」，光解析就能吃掉 12~20s；而 OkHttp 的 callTimeout(18s)
     * 是含解析的总闸，结果**每个站点都是 InterruptedIOException: timeout**。
     * 同一台平板上系统 curl 却是 200 —— 差别只在解析。
     * 现在改成：系统解析 2ms 就答对就直接用，公共 DNS 只做兜底，且总预算 2s。
     */
    private object CachedDns : Dns {

        private const val TTL_MS = 10 * 60 * 1000L

        /** 兜底解析（DoH + UDP 公共 DNS）的总时间预算：超了就当没查到，用系统结果。 */
        private const val ALT_BUDGET_MS = 2_000L

        private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()

        private val pool: java.util.concurrent.ExecutorService =
            java.util.concurrent.Executors.newCachedThreadPool { r ->
                Thread(r, "cinewall-dns").also { it.isDaemon = true }
            }

        override fun lookup(hostname: String): List<InetAddress> {
            val now = System.currentTimeMillis()
            cache[hostname]?.let { (ips, at) ->
                if (now - at < TTL_MS && ips.isNotEmpty()) return ips
            }

            val system = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrNull().orEmpty()
            if (system.isNotEmpty() && system.none { poisoned(it) }) {
                cache[hostname] = system to now
                return system
            }

            // 系统没答案，或给的是"能连但连不通"的污染地址：限时问一次公共 DNS。
            val alt = altLookup(hostname)
            val merged = LinkedHashSet<InetAddress>()
            alt.forEach { merged.add(it) }
            system.forEach { merged.add(it) }
            val result = merged.toList()
            if (result.isNotEmpty()) cache[hostname] = result to now
            return result
        }

        private fun altLookup(hostname: String): List<InetAddress> {
            val task = pool.submit(
                java.util.concurrent.Callable {
                    val doh = runCatching { DohDns.lookup(hostname) }.getOrNull().orEmpty()
                    if (doh.isNotEmpty()) doh
                    else runCatching { PubDns.lookup(hostname) }.getOrNull().orEmpty()
                }
            )
            return runCatching {
                task.get(ALT_BUDGET_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            }.getOrElse {
                task.cancel(true)
                emptyList()
            }
        }

        /**
         * 已知的「污染答案」网段：这些 IP 属于 Google/Facebook 等境外大站，
         * 出现在采集站域名下必然是劫持。命中就不用系统结果，改问公共 DNS。
         */
        private fun poisoned(ip: InetAddress): Boolean {
            val b = ip.address
            if (b.size != 4) return false
            val a = b[0].toInt() and 0xFF
            val c = b[1].toInt() and 0xFF
            val d = b[2].toInt() and 0xFF
            return (a == 108 && c == 160) ||
                (a == 69 && c == 63) ||
                (a == 8 && c == 7 && d == 198) ||
                (a == 243 && c == 185 && d == 187) ||
                (a == 31 && c == 13 && d == 68) ||
                (a == 46 && c == 82 && d == 183) ||
                (a == 59 && c == 24 && d == 169) ||
                (a == 203 && c == 98 && d == 4)
        }
    }
}
