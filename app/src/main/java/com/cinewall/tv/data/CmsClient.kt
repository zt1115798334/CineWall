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
     * 带缓存的 DNS。顺序：国内公共 DNS → 系统 DNS；DoH 只在公共 DNS 全空时才试。
     *
     * 两条弯路记在这里，免得再犯：
     * ① DoH 打头：DoH 端点在这类网络整批不可达，一次解析「N 端点 × 4s 连接 + 4s 读」再叠
     *    加 UDP 4 台 × 3s，轻松吃掉 15s；而 callTimeout(18s) 是含解析的总闸，于是每个
     *    HTTPS 站点都 `InterruptedIOException: timeout`。
     * ② 改成系统 DNS 优先后照样全超时：这台平板的系统解析是**被污染**而不是失败——
     *    `api.ukuapi.com` 被解到 `2a03:2880:f10d:83:face:b00c:0:25de`（Facebook 的 v6 段）
     *    和 `128.121.243.77`，TLS 连上去必然超时；同一时刻电脑上是 200。
     *    所以「系统答案能不能用」不能靠猜，只能让可信解析先给答案。
     *
     * 现在：公共 DNS（UDP，国内可达，单台 1.2s、总预算 2.5s）先答；它没答案才退回系统结果，
     * 且**有 IPv4 就只给 IPv4**：这台平板有全局 v6 地址但 v6 出口是死的，返回 v6 只会把
     * OkHttp 的连接卡在 connectTimeout 上。
     */
    private object CachedDns : Dns {

        private const val TTL_MS = 10 * 60 * 1000L

        /** 可信解析总预算；超时就用系统结果，绝不拖住整个 HTTP 请求。 */
        private const val ALT_BUDGET_MS = 2_500L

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

            val trusted = altLookup(hostname)
            val system = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrNull().orEmpty()

            // 两路答案合并成一串候选交给 OkHttp：它本来就是按顺序逐个试连，
            // 只要其中有一个真地址就能连上。以前「可信解析有答案就直接 return」，
            // 一旦可信解析本身也被投毒（国内递归对这批采集域名的答案常是 Dropbox/Facebook 段），
            // 就把摇号结果彻底锁死了。
            val merged = LinkedHashSet<InetAddress>()
            trusted.filterNot { poisoned(it) }.forEach { merged.add(it) }
            system.filterNot { poisoned(it) }.forEach { merged.add(it) }
            // 全被判成污染也别返回空：至少把原始候选交出去，让连接层自己去试。
            if (merged.isEmpty()) {
                trusted.forEach { merged.add(it) }
                system.forEach { merged.add(it) }
            }
            val result = preferV4(merged.toList())
            if (result.isNotEmpty()) cache[hostname] = result to now
            return result
        }

        /** 有 IPv4 就只返回 IPv4：v6 在这类网络上常常「有地址没出口」。 */
        private fun preferV4(list: List<InetAddress>): List<InetAddress> {
            val v4 = list.filter { it.address.size == 4 }
            return if (v4.isNotEmpty()) v4 else list
        }

        /**
         * 常见的「投毒答案」网段：Dropbox/Facebook/微软云等境外大厂的段，
         * 出现在这类采集域名下必然是劫持（实测 ukuapi→162.125.32.15、dytt→199.16.158.104）。
         * 这里只用来给候选排序：被判污染的排到最后，不是直接丢掉。
         */
        private fun poisoned(ip: InetAddress): Boolean {
            val b = ip.address
            if (b.size == 16) {
                // Facebook v6 段 2a03:2880::/32 是这类污染最爱的落脚点
                return (b[0].toInt() and 0xFF) == 0x2a && (b[1].toInt() and 0xFF) == 0x03
            }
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
                (a == 203 && c == 98 && d == 4) ||
                (a == 199 && c == 16) ||
                (a == 199 && c == 96) ||
                (a == 162 && c == 125) ||
                (a == 128 && c == 121) ||
                (a == 128 && c == 242) ||
                (a == 23 && c == 101)
        }

        private fun altLookup(hostname: String): List<InetAddress> {
            val task = pool.submit(
                java.util.concurrent.Callable {
                    val udp = runCatching { PubDns.lookup(hostname) }.getOrNull().orEmpty()
                    if (udp.isNotEmpty()) udp
                    else runCatching { DohDns.lookup(hostname) }.getOrNull().orEmpty()
                }
            )
            return runCatching {
                task.get(ALT_BUDGET_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            }.getOrElse {
                task.cancel(true)
                emptyList()
            }
        }
    }
}
