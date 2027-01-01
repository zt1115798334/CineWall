package com.cinewall.tv.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.zip.ZipInputStream

/** 导航页里试过的一个入口，用于在设置页如实列出每个地址的结局。 */
data class ConfigCandidate(
    val url: String,
    val sites: Int,
    val ok: Boolean,
    val note: String,
    /** 该入口识别出的 type 3 spider 站点数：它们不是 HTTP 站点，但同样可以跑。 */
    val spiders: Int = 0
)

data class SpiderSource(
    val key: String,
    val name: String,
    val className: String,
    val spiderUrl: String,
    val md5: String,
    val ext: String,
    val type: Int = 3,
    /** 站点级 `filters` 原始 JSON：spider 站的筛选条也要能显示。 */
    val filtersText: String = ""
)

/**
 * 解析结果。除了站点，还要带回「为什么是这样」：
 * 真实世界里同一句"加载失败"可能是网页、反爬图片、加固 jar、加密配置，用户必须看得见区别。
 */
data class LoadedConfig(
    val sites: List<TvSite> = emptyList(),
    val imgProxy: ImgProxy = ImgProxy(),
    val note: String = "",
    val candidates: List<ConfigCandidate> = emptyList(),
    val spiderSources: List<SpiderSource> = emptyList(),
    /** 配置里的 `parses`（JSON 解析接口）。播放前用它把「分享页」线路解成真流地址。 */
    val parses: List<ParseApi> = emptyList()
)

/**
 * 解析 TVBox 配置，支持四种入口形态：
 *  1. 单仓 `{"sites":[...]}`；
 *  2. 多仓 `{"urls":[...]}`（递归 depth ≤ 2 自动展开）；
 *  3. **导航页**（HTML，如 `http://www.饭太硬.cc/tv`）：抽 `data-clipboard-text` / `href` / 裸 URL，
 *     逐个试解析，能用的合并进墙、不能用的留档说明；
 *  4. 反爬占位图 / 加密配置 / 加固 jar：识别 magic 后给出准确结论，而不是笼统的一句失败。
 *
 * 只保留 type 0/1（HTTP CMS）；type 3 会统计数量并探测它的 spider 包是「明文 jar」还是「加固包」。
 */
class ConfigLoader(private val cms: CmsClient = CmsClient()) {

    /** 多仓并发展开时保护 out / proxies / spiderSources / parseSet 这几个共享表。 */
    private val mergeLock = Any()

    private data class Ingest(val sites: Int, val html: String?, val note: String, val spiders: Int = 0)

    suspend fun load(url: String): LoadedConfig {
        val out = LinkedHashMap<String, TvSite>()
        val proxies = mutableListOf<ImgProxy>()
        val candidates = mutableListOf<ConfigCandidate>()
        val spiderSources = LinkedHashMap<String, SpiderSource>()
        val parseSet = LinkedHashMap<String, ParseApi>()
        val trimmed = url.trim()

        // 内置源 / 直接粘 JSON：不联网、不走导航页，立刻出站点（type 1 直连，任何设备都能用）
        val inline = BuiltinSources.jsonOf(trimmed) ?: trimmed.takeIf { it.startsWith("{") }
        if (inline != null) {
            val obj = runCatching { JsonParser.parseString(inline) }.getOrNull()
                ?.takeIf { it.isJsonObject }?.asJsonObject
            if (obj != null) {
                // 内联 JSON 没有配置文件地址，base 用空串：相对地址补不出来就保留原样，
                // 比强行拼出一个错的绝对地址更安全。
                parseSites(obj, "").forEach { out[it.key] = it }
                parseSpiderSources(obj, "").forEach { spiderSources[it.key] = it }
                parseParses(obj, "").forEach { parseSet["${it.name}|${it.url}"] = it }
                return LoadedConfig(
                    sites = out.values.toList(),
                    imgProxy = ImgProxy(),
                    note = "内置/粘贴配置：${out.size} 个 HTTP 站点" +
                        if (spiderSources.isEmpty()) "" else " + ${spiderSources.size} 个 spider 源" +
                        if (parseSet.isEmpty()) "" else " + ${parseSet.size} 个解析接口",
                    spiderSources = spiderSources.values.toList(),
                    parses = parseSet.values.toList()
                )
            }
        }

        val first = ingest(trimmed, out, proxies, spiderSources, parseSet, 0)
        var note = first.note

        // 顶层是网页 → 当导航页处理：把它列出的接口逐个试一遍
        // 并发试：导航页常挂十几个入口，串行每个都要握手 + 探测 spider 包，
        // 一个来回 2–3s 就把首屏拖到半分钟，并发后总耗时≈最慢那一个。
        val page = first.html
        if (out.isEmpty() && !page.isNullOrBlank()) {
            val links = extractLinks(page, trimmed).take(MAX_LINKS)
            data class Hit(
                val index: Int,
                val link: String,
                val sites: Map<String, TvSite>,
                val imgProxies: List<ImgProxy>,
                val spiders: Map<String, SpiderSource>,
                val parses: Map<String, ParseApi>,
                val r: Ingest
            )
            val hits = coroutineScope {
                links.mapIndexed { index, link ->
                    async(Dispatchers.IO) {
                        val tmp = LinkedHashMap<String, TvSite>()
                        val tmpProxies = mutableListOf<ImgProxy>()
                        val tmpSpiders = LinkedHashMap<String, SpiderSource>()
                        val tmpParses = LinkedHashMap<String, ParseApi>()
                        val r = ingest(link, tmp, tmpProxies, tmpSpiders, tmpParses, 1)
                        Hit(index, link, tmp, tmpProxies, tmpSpiders, tmpParses, r)
                    }
                }.awaitAll()
            }.sortedBy { it.index }

            hits.forEach { hit ->
                out.putAll(hit.sites)
                proxies += hit.imgProxies
                spiderSources.putAll(hit.spiders)
                parseSet.putAll(hit.parses)
                candidates += ConfigCandidate(
                    url = hit.link,
                    sites = hit.r.sites,
                    ok = hit.r.sites > 0 || hit.r.spiders > 0,
                    note = hit.r.note,
                    spiders = hit.r.spiders
                )
            }
            note = if (out.isEmpty() && candidates.none { it.spiders > 0 }) {
                "这是导航页：列出 ${candidates.size} 个入口，逐个试过都不可用"
            } else {
                "从导航页接入：${candidates.count { it.ok }} 个入口可用，" +
                    "共 ${out.size} 个 HTTP 站点 + ${candidates.sumOf { it.spiders }} 个 spider 源" +
                    if (parseSet.isEmpty()) "" else " + ${parseSet.size} 个解析接口"
            }
        }

        return LoadedConfig(
            sites = out.values.toList(),
            imgProxy = proxies.firstOrNull { it.enabled } ?: ImgProxy(),
            note = note,
            candidates = candidates,
            spiderSources = spiderSources.values.toList(),
            parses = parseSet.values.toList()
        )
    }

    private suspend fun ingest(
        url: String,
        out: MutableMap<String, TvSite>,
        proxies: MutableList<ImgProxy>,
        spiderSources: MutableMap<String, SpiderSource>,
        parseSet: MutableMap<String, ParseApi>,
        depth: Int
    ): Ingest {
        if (depth > 2) return Ingest(0, null, "层级过深")

        // 顶层用浏览器 UA：饭太硬这类站点对 okhttp UA 直接回一张位图，
        // 换 UA 才拿得到真正的导航页 HTML。
        // 顶层用浏览器头：饭太硬这类站点对 okhttp UA 直接回一张位图，
        // 而且它们还会看 Accept / Accept-Language / Sec-Fetch-*，只换 UA 有时仍被挡。
        val bytes = runCatching { withTimeout(FETCH_TIMEOUT_MS) { fetch(url, depth == 0) } }
            .getOrElse { return Ingest(0, null, "请求失败：${describe(it)}") }
        if (bytes.isEmpty()) return Ingest(0, null, "响应为空")

        when (magicOf(bytes)) {
            MIME_IMAGE -> return Ingest(0, null, "返回的是一张图片（站点反爬占位），换浏览器头重试后仍是图片")
            MIME_ZIP -> return Ingest(0, null, "返回的是 jar/zip 包，不是配置")
        }

        val text = String(bytes, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n')
        if (text.startsWith("<")) return Ingest(0, text, "返回的是网页")

        val obj = runCatching { JsonParser.parseString(text) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return Ingest(0, null, "不是合法 JSON（可能是加密配置）")

        // 多仓是并发展开的，几个 Map 会被多线程一起写；这里统一上锁合并，
        // 免得两个子仓同时 insert 把 LinkedHashMap 写坏（表现为少站、甚至死循环）。
        val siteList = parseSites(obj, url)
        val spiderList = parseSpiderSources(obj, url)
        val parseList = parseParses(obj, url)
        val proxy = obj.str("imgProxy").takeIf { it.startsWith("http") }?.let {
            ImgProxy(
                template = it,
                width = obj.intOr("imgProxyWidth", 480),
                backdropWidth = obj.intOr("imgProxyBackdropWidth", 780)
            )
        }
        synchronized(mergeLock) {
            spiderList.forEach { spiderSources[it.key] = it }
            parseList.forEach { parseSet["${it.name}|${it.url}"] = it }
            siteList.forEach { out[it.key] = it }
            if (proxy != null) proxies.add(proxy)
        }
        var added = siteList.size

        val children = obj.arr("urls").mapNotNull { element ->
            val child = when {
                element.isJsonPrimitive -> element.asString
                element.isJsonObject -> element.asJsonObject.str("url")
                else -> ""
            }
            if (child.isBlank()) null else if (child.startsWith("http")) child else resolve(url, child)
        }.filter { it.isNotBlank() && it != url }.distinct()

        if (children.isNotEmpty()) {
            // 以前是串行递归：3 个多仓 × 每个 30 秒超时 × 2 次重试，真机上「拉取资源接口…」能卡三分多钟。
            // 现在并发（限 4 路）+ 单次 12 秒超时，最坏也就十几秒。
            val results = coroutineScope {
                val gate = Semaphore(4)
                children.map { child ->
                    async {
                        gate.withPermit {
                            runCatching {
                                ingest(child, out, proxies, spiderSources, parseSet, depth + 1)
                            }.getOrNull()
                        }
                    }
                }.awaitAll()
            }
            added += results.filterNotNull().sumOf { it.sites }
        }

        val sites = obj.arr("sites")
        val type3 = sites.count { it.isJsonObject && it.asJsonObject.intOr("type", 1) > 2 }
        val jarApi = absolute(obj.str("spider").substringBefore(';'), url)
        if (added == 0) {
            if (type3 > 0) {
                val verdict = if (jarApi.startsWith("http")) probeJar(jarApi) else "未提供 spider 包地址"
                return Ingest(0, null, "$type3 个 type 3（Spider）站点，交给 App 内运行桥；$verdict", spiders = type3)
            }
            return Ingest(0, null, if (sites.size() > 0) "${sites.size()} 个站点，但没有可用的 HTTP CMS（type 0/1）" else "配置里没有 sites")
        }
        val spiderNote = if (type3 > 0) "；另有 $type3 个 spider 站点在运行桥里" else ""
        return Ingest(added, null, "解析到 $added 个 HTTP 站点$spiderNote", spiders = type3)
    }

    /**
     * 抓一次配置。顶层先带完整浏览器头；万一还是回图片，换一套头（不同 UA + Referer）再试一次：
     * 反爬通常看 UA/Referer 组合，换一次大多数能过。
     */
    private suspend fun fetch(url: String, browser: Boolean): ByteArray {
        if (!browser) return cms.rawBytes(url)
        val first = cms.rawBytes(url, BROWSER_HEADERS)
        if (magicOf(first) != MIME_IMAGE) return first
        val retry = runCatching { cms.rawBytes(url, BROWSER_HEADERS_ALT) }.getOrNull()
        return if (retry != null && retry.isNotEmpty() && magicOf(retry) != MIME_IMAGE) retry else first
    }

    private fun describe(t: Throwable): String {
        var current: Throwable = t
        while (current.cause != null) current = current.cause!!
        val message = current.message?.take(120)
        return if (message.isNullOrBlank()) current.javaClass.simpleName
        else "${current.javaClass.simpleName}: $message"
    }

    /** 判断 type 3 的 spider 包能不能跑：加固包（.so/.guard）当前版本无解，明文 dex 可接。 */
    private suspend fun probeJar(url: String): String = runCatching {
        val bytes = cms.rawBytes(url)
        if (bytes.size > MAX_JAR_BYTES) return@runCatching "spider 包过大（${bytes.size / 1024 / 1024} MB）"
        val names = mutableListOf<String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null && names.size < 800) {
                names += entry.name
                entry = zip.nextEntry
            }
        }
        when {
            names.any { it.endsWith(".so") } || names.any { it.endsWith(".guard") } ->
                "包内有 .so/.guard：加固包自带 native 解密，运行桥可直接加载"
            names.any { it.endsWith(".dex") } || names.any { it.endsWith(".class") } ->
                "包内是明文代码，运行桥直接加载"
            else -> "spider 包结构未知"
        }
    }.getOrElse { "spider 探测失败：${it.message}" }

    private fun magicOf(b: ByteArray): String = when {
        b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> MIME_IMAGE
        b.size >= 4 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> MIME_IMAGE
        b.size >= 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() -> MIME_ZIP
        b.size >= 1 && b[0] == '<'.code.toByte() -> "html"
        else -> "text"
    }

    private fun extractLinks(html: String, base: String): List<String> {
        val seen = LinkedHashMap<String, Boolean>()
        CLIPBOARD.findAll(html).forEach { seen[it.groupValues[1].trim()] = true }
        COPY_CALL.findAll(html).forEach { seen[it.groupValues[1].trim()] = true }
        HREF.findAll(html).forEach { seen[it.groupValues[1].trim()] = true }
        RAW_URL.findAll(html).forEach { seen[it.value.trim()] = true }
        return seen.keys
            .map(::decodeCandidate)
            .map { resolve(base, it) }
            .mapNotNull { it.toHttpUrlOrNull()?.toString() }
            .filter { it != base }
            .filterNot { ASSET.containsMatchIn(it) }
            .distinct()
    }

    private fun decodeCandidate(value: String): String {
        var result = value.trim()
            .replace("\\/", "/")
            .replace("\\u0026", "&", ignoreCase = true)
            .replace("\\x26", "&", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&#38;", "&")
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
        result = result.replace(Regex("""\\u([0-9a-fA-F]{4})""")) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        }
        return result.trim().trimEnd(';', ',', ')')
    }

    private fun parseSpiderSources(obj: JsonObject, base: String): List<SpiderSource> {
        val rawSpider = obj.str("spider")
        val topJar = rawSpider.substringBefore(';')
        val spiderUrl = absolute(topJar, base)
        val md5 = Regex("""(?i);md5;([0-9a-f]{32})""")
            .find(rawSpider)?.groupValues?.getOrNull(1).orEmpty()
        return obj.arr("sites").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val site = element.asJsonObject
            if (site.intOr("type", 1) != 3) return@mapNotNull null
            val className = site.str("api").trim()
            if (className.isBlank()) return@mapNotNull null
            val key = site.str("key").ifBlank { className }
            val extElement = site.get("ext")
            val ext = when {
                extElement == null || extElement.isJsonNull -> ""
                extElement.isJsonPrimitive && extElement.asJsonPrimitive.isString -> extElement.asString
                else -> extElement.toString()
            }
            // 站点级 jar 覆盖：TVBox 允许每个 site 自己指定包（`"jar":"xx.jar;md5;..."`），
            // 饭太硬/top98 这类配置把 99 个源统一写在顶层 spider，但也有配置逐站点给。
            val siteJarRaw = site.str("jar")
            val siteJar = absolute(siteJarRaw.substringBefore(';'), base)
            val siteMd5 = Regex("""(?i);md5;([0-9a-f]{32})""")
                .find(siteJarRaw)?.groupValues?.getOrNull(1).orEmpty()
            SpiderSource(
                key = key,
                name = site.str("name").ifBlank { key },
                className = className,
                spiderUrl = siteJar.ifBlank { spiderUrl },
                md5 = siteMd5.ifBlank { md5 },
                ext = ext,
                filtersText = filtersText(site)
            )
        }
    }

    /**
     * 解析 `parses` 数组。TVBox 的解析接口有两种写法：
     * 老式单条 `"parses":["https://jx.xx/?url="]` 和新式数组对象 `[{name,type,url,ext}]`，
     * 两种都要认，否则接上饭太硬这类新格式配置就等于没接。
     */
    private fun parseParses(obj: JsonObject, base: String): List<ParseApi> =
        obj.arr("parses").mapNotNull { element ->
            when {
                element.isJsonPrimitive -> {
                    val url = element.asString.trim()
                    if (url.startsWith("http")) ParseApi(name = "解析", type = 0, url = url) else null
                }
                element.isJsonObject -> {
                    val o = element.asJsonObject
                    val url = o.str("url").trim()
                    if (!url.startsWith("http")) return@mapNotNull null
                    val extElement = o.get("ext")
                    val ext = when {
                        extElement == null || extElement.isJsonNull -> ""
                        extElement.isJsonPrimitive && extElement.asJsonPrimitive.isString -> extElement.asString
                        else -> extElement.toString()
                    }
                    ParseApi(
                        name = o.str("name").ifBlank { "解析" },
                        type = o.intOr("type", 0),
                        url = url,
                        ext = ext
                    )
                }
                else -> null
            }
        }

    /** TVBox 的 `filters` 是个对象（key=typeId），这里原样留下文本，分类页再按 typeId 拆。 */
    private fun filtersText(o: JsonObject): String {
        val node = o.get("filters") ?: return ""
        if (!node.isJsonObject) return ""
        return node.toString()
    }

    private fun parseSites(obj: JsonObject, base: String): List<TvSite> =
        obj.arr("sites").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val o = element.asJsonObject
            val rawApi = o.str("api")
            val type = o.intOr("type", 1)
            // 有的配置把站点接口写成相对路径（`"./api.php/provide/vod/"`），
            // 直接当绝对地址用就会变成「地址无效」，这里按配置文件地址补全。
            val api = absolute(rawApi, base)
            if (api.isEmpty() || type > 2) return@mapNotNull null
            val key = o.str("key").ifEmpty { api }
            val header = mutableMapOf<String, String>()
            val headerElement = o.get("header")
            if (headerElement != null && headerElement.isJsonObject) {
                headerElement.asJsonObject.entrySet().forEach { (k, v) ->
                    if (v.isJsonPrimitive) header[k] = v.asString
                }
            }
            TvSite(
                key = key,
                name = o.str("name").ifEmpty { key },
                api = api,
                type = type,
                searchable = o.intOr("searchable", 1) != 0,
                header = header,
                filtersText = filtersText(o)
            )
        }

    /**
     * 把配置里的相对地址补成绝对地址。
     * TVBox 的 `"./jar/xx.jar"` 是相对**配置文件所在目录**，不是相对站点根：
     * `http://home.jundie.top:81/top98.json` + `./jar/top98_1.jar`
     * → `http://home.jundie.top:81/jar/top98_1.jar`。
     * 不补的后果实测过：29 个站点全部报「地址无效：./jar/top98_1.jar」。
     */
    private fun absolute(raw: String, base: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        if (value.startsWith("http://", true) || value.startsWith("https://", true)) return value
        if (value.startsWith("//")) return "http:${value}"
        return resolve(base, value).ifBlank { value }
    }

    private fun resolve(base: String, relative: String): String {
        val httpUrl = base.toHttpUrlOrNull() ?: return ""
        val candidate = relative.trim()
        if (candidate.isEmpty() || candidate.startsWith("#") ||
            candidate.startsWith("javascript:", true) ||
            candidate.startsWith("data:", true) ||
            candidate.startsWith("mailto:", true)
        ) return ""
        return httpUrl.resolve(candidate)?.takeIf {
            it.scheme == "http" || it.scheme == "https"
        }?.toString().orEmpty()
    }

    private companion object {
        const val MIME_IMAGE = "image"
        const val MIME_ZIP = "zip"
        const val MAX_LINKS = 32
        const val MAX_JAR_BYTES = 16 * 1024 * 1024

        /** 单次配置抓取上限：慢站不该把整页拖成「卡死」。 */
        const val FETCH_TIMEOUT_MS = 12_000L
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        val BROWSER_HEADERS = mapOf(
            "User-Agent" to BROWSER_UA,
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
            "Cache-Control" to "no-cache",
            "Pragma" to "no-cache",
            "Upgrade-Insecure-Requests" to "1",
            "Sec-Fetch-Dest" to "document",
            "Sec-Fetch-Mode" to "navigate",
            "Sec-Fetch-Site" to "none",
            "Sec-Fetch-User" to "?1"
        )
        val BROWSER_HEADERS_ALT = mapOf(
            "User-Agent" to
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Safari/605.1.15",
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language" to "zh-CN,zh-Hans;q=0.9",
            "Referer" to "https://www.baidu.com/"
        )

        val CLIPBOARD = Regex("""(?i)data-clipboard-text\s*=\s*["']([^"']+)["']""")
        val COPY_CALL = Regex("""(?i)(?:copy|copyText|clipboard\.writeText)\s*\(\s*["']([^"']+)["']\s*\)""")
        val HREF = Regex("""(?i)href\s*=\s*["']([^"']+)["']""")
        val RAW_URL = Regex("""https?://[^\s"'<>)]{4,}""", RegexOption.IGNORE_CASE)
        val ASSET = Regex(
            """(?i)\.(css|js|png|jpg|jpeg|gif|svg|ico|woff2?|ttf)(\?|$)""" +
                """|baidu\.com|cloudflare|google|gstatic|zstatic|jquery|googleapis"""
        )
    }
}
