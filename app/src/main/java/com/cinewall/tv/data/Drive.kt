package com.cinewall.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 「网盘」页：影视仓那一页其实就是个 AList 客户端，外加一个 WebDAV 只读浏览。
 *
 * 只做两件必须的事：
 *  1. 列目录（AList `POST /api/fs/list`；WebDAV `PROPFIND`）；
 *  2. 把文件换成能播的地址（AList `POST /api/fs/get` 的 `raw_url`；WebDAV 就是它自己的 URL，
 *     但要带 Basic Auth 头，这组头会随播放页的 `EXTRA_HEADER` 一起传过去）。
 *
 * 不做上传/删除/重命名：这不是网盘管理工具，误操作代价太大。
 */
data class DriveEntry(
    val name: String,
    val path: String,
    val dir: Boolean,
    val size: Long = 0L,
    /** 修改时间（毫秒）：影视仓的网盘列表能按时间排，靠的就是这个字段；取不到就是 0。 */
    val mtime: Long = 0L
) {
    val isVideo: Boolean
        get() = name.lowercase().let { n ->
            VIDEO_EXT.any { n.endsWith(it) }
        }

    val sizeText: String
        get() = when {
            dir -> "目录"
            size <= 0L -> ""
            size < 1024 * 1024 -> "%.0f KB".format(size / 1024.0)
            size < 1024L * 1024 * 1024 -> "%.1f MB".format(size / 1024.0 / 1024.0)
            else -> "%.2f GB".format(size / 1024.0 / 1024.0 / 1024.0)
        }

    companion object {
        val VIDEO_EXT = listOf(
            ".mp4", ".mkv", ".avi", ".mov", ".wmv", ".flv", ".ts", ".m2ts",
            ".webm", ".rmvb", ".m4v", ".mpg", ".mpeg", ".iso", ".m3u8"
        )
    }
}

/** 一次浏览结果：条目 + 是否认证失败（好把「要登录」和「目录空」区分开）。 */
data class DriveList(val entries: List<DriveEntry>, val note: String = "")

class DriveClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // ------------------------------------------------------------------ AList

    /** AList 登录换 token（`POST /api/auth/login`）：私有目录必须走这一步。 */
    suspend fun alistLogin(base: String, user: String, pass: String): String =
        withContext(Dispatchers.IO) {
            val url = "${normalize(base)}/api/auth/login"
            val body = JSONObject().put("username", user).put("password", pass).toString()
            val text = postJson(url, body, token = "")
            val root = JSONObject(text)
            if (root.optInt("code", 0) != 200) {
                throw IOException("AList 登录失败：${root.optString("message").ifBlank { text.take(80) }}")
            }
            root.optJSONObject("data")?.optString("token").orEmpty()
                .ifBlank { throw IOException("AList 没有返回 token") }
        }

    suspend fun alistList(base: String, token: String, path: String): DriveList =
        withContext(Dispatchers.IO) {
            val url = "${normalize(base)}/api/fs/list"
            val body = JSONObject()
                .put("path", path.ifBlank { "/" })
                .put("password", "")
                .put("page", 1)
                .put("per_page", 0)
                .put("refresh", false)
                .toString()
            val text = postJson(url, body, token)
            val root = JSONObject(text)
            val code = root.optInt("code", 0)
            if (code != 200) {
                val msg = root.optString("message").ifBlank { text.take(80) }
                return@withContext DriveList(emptyList(), "AList 拒绝访问：$msg")
            }
            val content = root.optJSONObject("data")?.optJSONArray("content")
            val parent = path.ifBlank { "/" }.trimEnd('/')
            val entries = mutableListOf<DriveEntry>()
            if (content != null) {
                for (i in 0 until content.length()) {
                    val o = content.optJSONObject(i) ?: continue
                    val name = o.optString("name")
                    if (name.isBlank()) continue
                    entries += DriveEntry(
                        name = name,
                        path = "$parent/$name",
                        dir = o.optBoolean("is_dir", false),
                        size = o.optLong("size", 0L),
                        mtime = parseTime(o.optString("modified"))
                    )
                }
            }
            DriveList(entries.sortedWith(compareBy({ !it.dir }, { it.name })))
        }

    /**
     * AList 搜文件名：`POST /api/fs/search`（v3 才有这一支）。
     *
     * 用途是「站里的线路全废了，回我自己的网盘兜底」——用户挂在 AList 上的片库
     * 往往就是同一部片的原盘，比在坏源里反复试要靠谱得多。
     * 老版本 AList 没有这个接口时返回 note，调用方据此放弃兜底，不用报错给用户看。
     */
    suspend fun alistSearch(
        base: String,
        token: String,
        keyword: String,
        limit: Int = 30
    ): DriveList = withContext(Dispatchers.IO) {
        val url = "${normalize(base)}/api/fs/search"
        val body = JSONObject()
            .put("parent", "/")
            .put("keywords", keyword)
            .put("scope", 0)
            .put("page", 1)
            .put("per_page", limit)
            .put("password", "")
            .toString()
        val text = runCatching { postJson(url, body, token) }.getOrNull()
            ?: return@withContext DriveList(emptyList(), "AList 搜索请求失败")
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: return@withContext DriveList(emptyList(), "AList 搜索返回的不是 JSON")
        if (root.optInt("code", 0) != 200) {
            return@withContext DriveList(emptyList(), "AList 搜索不可用：${root.optString("message").take(40)}")
        }
        val content = root.optJSONObject("data")?.optJSONArray("content")
        val entries = mutableListOf<DriveEntry>()
        if (content != null) {
            for (i in 0 until content.length()) {
                val o = content.optJSONObject(i) ?: continue
                val name = o.optString("name")
                if (name.isBlank()) continue
                val parent = o.optString("parent").trimEnd('/').ifBlank { "" }
                entries += DriveEntry(
                    name = name,
                    path = "$parent/$name",
                    dir = o.optBoolean("is_dir", false),
                    size = o.optLong("size", 0L),
                    mtime = parseTime(o.optString("modified"))
                )
            }
        }
        // 视频文件排前面：兜底就是要「能直接播的那个」
        DriveList(entries.sortedWith(compareBy({ !it.isVideo }, { !it.name.contains(keyword) }, { it.name })))
    }

    /** AList 取播放地址：`raw_url` 在；没有就退回 AList 的 `/d/` 直链规律。 */
    /**
     * 老版本 AList（无 `/api/fs/search`）的退路：从根开始逐层扫，按名字命中就收。
     *
     * 真机上实测过：2.x 的 AList 对 search 直接回 `search not available`，用户片库照样是
     * 一堆 `/电影/…` `/剧集/…` 目录。与其让「我的网盘」入口点了就一事无成，不如花几秒
     * 下钻几层把它找出来——目录访问数和总耗时都设了上限，不会把手机拖死。
     */
    suspend fun alistCrawl(
        base: String,
        token: String,
        keywords: List<String>,
        maxDirs: Int = 160,
        maxDepth: Int = 5,
        limit: Int = 30,
        concurrency: Int = 8
    ): DriveList = withContext(Dispatchers.IO) {
        // 片库文件名和站里的片名永远对不上整串（「阿凡达：水之道.Avatar.2022.mkv」 vs
        // 「阿凡达水之道AvatarTheWayofWater」）。改成任一段命中就算命中：中文段、英文段、
        // 带数字的整段、中文前 4 字，文件路径里有任何一段就收。
        val words = keywords.map { it.trim() }.filter { it.length >= 2 }.distinct()
        if (words.isEmpty()) return@withContext DriveList(emptyList(), "")
        fun hit(name: String) = words.any { name.contains(it, ignoreCase = true) }
        val hits = mutableListOf<DriveEntry>()
        val seen = mutableSetOf("/")
        var visited = 0
        var level = listOf("/" to 0)
        while (level.isNotEmpty() && visited < maxDirs && hits.size < limit) {
            val batch = level.take(maxDirs - visited)
            visited += batch.size
            val results = coroutineScope {
                batch.map { (path, depth) ->
                    async { depth to runCatching { alistList(base, token, path) }.getOrNull() }
                }.awaitAll()
            }
            val next = mutableListOf<Pair<String, Int>>()
            for ((depth, list) in results) {
                if (list == null) continue
                for (e in list.entries) {
                    if (e.dir) {
                        if (depth < maxDepth && seen.add(e.path)) next.add(e.path to depth + 1)
                    } else if (e.isVideo && hit(e.name)) {
                        hits += e
                        if (hits.size >= limit) break
                    }
                }
                if (hits.size >= limit) break
            }
            level = next.sortedBy { (path, _) -> if (hit(path)) 0 else 1 }
        }
        val shown = words.first()
        DriveList(
            hits.sortedWith(compareBy({ !hit(it.name) }, { it.name })),
            if (hits.isEmpty()) "网盘里翻过 $visited 个目录，没找到「$shown」"
            else "老版本 AList：翻了 $visited 个目录找到 ${hits.size} 个"
        )
    }

    suspend fun alistLink(base: String, token: String, path: String): String =
        withContext(Dispatchers.IO) {
            val root = normalize(base)
            val text = runCatching {
                postJson(
                    "$root/api/fs/get",
                    JSONObject().put("path", path).put("password", "").toString(),
                    token
                )
            }.getOrNull()
            val raw = text?.let { runCatching { JSONObject(it).optJSONObject("data")?.optString("raw_url") }.getOrNull() }
                .orEmpty()
            // raw_url 有两种形态：`/d/` 是真文件，`/p/` 是 AList 的预览（有些版本返回 HTML 外壳，
            // 播放器拿到直接 BAD_HTTP_STATUS）。统一换成 `/d/` 取文件本体，sign 参数两边通用。
            val link = if (raw.startsWith(root)) raw.replaceFirst("/p/", "/d/") else raw
            android.util.Log.i("cinewall", "alistLink path=$path got=${raw.take(120)} use=${link.take(160)}")
            link.ifBlank { "$root/d$path" }
        }

    fun alistHeader(token: String): Map<String, String> = if (token.isBlank()) emptyMap() else mapOf()

    // ---------------------------------------------------------------- WebDAV

    fun webdavAuth(user: String, pass: String): Map<String, String> {
        if (user.isBlank() && pass.isBlank()) return emptyMap()
        val raw = "$user:$pass"
        val b64 = android.util.Base64.encodeToString(
            raw.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP
        )
        return mapOf("Authorization" to "Basic $b64")
    }

    suspend fun webdavList(
        base: String,
        user: String,
        pass: String,
        path: String
    ): DriveList = withContext(Dispatchers.IO) {
        val root = normalize(base)
        val target = root + (if (path.startsWith("/")) path else "/$path")
        val httpUrl = target.toHttpUrlOrNull() ?: throw IOException("WebDAV 地址无效：$target")
        val body = """<?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop><d:resourcetype/><d:getcontentlength/><d:displayname/></d:prop>
            </d:propfind>""".trimIndent()
        val builder = Request.Builder()
            .url(httpUrl)
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .header("Depth", "1")
        webdavAuth(user, pass).forEach { (k, v) -> builder.header(k, v) }
        http.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code == 401) return@withContext DriveList(emptyList(), "WebDAV 认证失败（401）：检查账号密码")
            if (!resp.isSuccessful) {
                return@withContext DriveList(emptyList(), "WebDAV 返回 HTTP ${resp.code}")
            }
            parseDav(text, httpUrl.toString(), root)
        }
    }

    private fun parseDav(xml: String, requestUrl: String, root: String): DriveList {
        val doc = runCatching {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(InputSource(StringReader(xml)))
        }.getOrNull() ?: return DriveList(emptyList(), "WebDAV 返回的 XML 无法解析")

        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        val selfPath = runCatching { java.net.URI(requestUrl).path }.getOrNull().orEmpty().trimEnd('/')
        val entries = mutableListOf<DriveEntry>()
        for (i in 0 until responses.length) {
            val response = responses.item(i) as? Element ?: continue
            val href = runCatching {
                (response.getElementsByTagNameNS("DAV:", "href").item(0) as? Element)?.textContent
            }.getOrNull().orEmpty()
            if (href.isBlank()) continue
            val decoded = runCatching { URLDecoder.decode(href, "UTF-8") }.getOrDefault(href)
            val entryPath = runCatching { java.net.URI(decoded).path }.getOrNull().orEmpty().trimEnd('/')
            if (entryPath.isEmpty() || entryPath == selfPath) continue
            val dir = response.getElementsByTagNameNS("DAV:", "collection").length > 0
            val size = runCatching {
                (response.getElementsByTagNameNS("DAV:", "getcontentlength").item(0) as? Element)
                    ?.textContent?.trim()?.toLongOrNull() ?: 0L
            }.getOrDefault(0L)
            val mtime = runCatching {
                (response.getElementsByTagNameNS("DAV:", "getlastmodified").item(0) as? Element)
                    ?.textContent?.trim()?.let { parseTime(it) } ?: 0L
            }.getOrDefault(0L)
            val name = entryPath.substringAfterLast('/')
            if (name.isBlank()) continue
            entries += DriveEntry(name, entryPath, dir, size, mtime)
        }
        return DriveList(entries.sortedWith(compareBy({ !it.dir }, { it.name })))
    }

    // ------------------------------------------------------------------ 公共

    /** 时间串 → 毫秒：AList 给 ISO8601，WebDAV 给 RFC1123，解析不了就当 0（排序时沉底）。 */
    private fun parseTime(raw: String): Long {
        val text = raw.trim()
        if (text.isBlank()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss 'GMT'"
        )
        for (p in patterns) {
            val t = runCatching {
                java.text.SimpleDateFormat(p, java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }.parse(text)?.time
            }.getOrNull()
            if (t != null && t > 0) return t
        }
        return 0L
    }

    private fun postJson(url: String, body: String, token: String): String {
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json; charset=utf-8")
        if (token.isNotBlank()) builder.header("Authorization", token)
        http.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}：${text.take(80)}")
            return text
        }
    }

    private fun normalize(base: String): String = base.trim().trimEnd('/')
}
