package com.cinewall.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 播放地址解析链 —— TVBox 播放前那一步的等价实现。
 *
 * 顺序（和影视仓一致：先问网盘、再问解析接口、最后自己扒页面）：
 *   1. 本来就是流地址 → 直接用；
 *   2. 认识这个网盘 → [Netdisk] 直解（阿里匿名可播，夸克/百度看 Cookie）；
 *   3. 配置里的 `parses` 逐个试 → 拿到 m3u8/mp4 就用它（这条最能救「分享页」线路）；
 *   4. 实在不行，抓页面 HTML 抽地址。
 *
 * 每一步的结论都记在 [Result.trail] 里：解析失败时，用户看到的是「哪一步不行、为什么」，
 * 而不是一句「播放失败」。这是排查分享页线路唯一有效的信息。
 */
object Resolver {

    data class Result(
        val url: String,
        val via: String,
        val header: Map<String, String> = emptyMap(),
        val trail: List<String> = emptyList()
    ) {
        val ok: Boolean get() = url.isNotEmpty()
    }

    private const val PARSE_TIMEOUT_MS = 9_000L
    private const val MAX_PARSES = 8

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; SM-A536B) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"

    suspend fun resolve(
        raw: String,
        header: Map<String, String> = emptyMap(),
        parses: List<ParseApi> = emptyList(),
        context: Context? = null
    ): Result = withContext(Dispatchers.IO) {
        val trail = mutableListOf<String>()
        if (raw.isBlank()) return@withContext Result("", "没有播放地址", trail = listOf("地址为空"))

        if (PlayParser.looksPlayable(raw)) {
            return@withContext Result(raw, "直链", header, listOf("已经是流地址"))
        }

        // ⓪ 网盘指令：花卷/多多这类 spider 的 `vod_play_url` 是 base64 私有协议
        //    （{a:quark,b:{a:fid,c:pwd_id,d:stoken,e:文件名}}），不是 URL，必须自己走
        //    token → save → task → file/download 才能换出真地址。
        when (val q = QuarkShare.resolve(raw, context)) {
            is QuarkShare.Result -> when (q.outcome) {
                QuarkShare.Outcome.OK -> return@withContext Result(
                    q.url, "网盘指令", q.header + header, trail + q.note
                )
                QuarkShare.Outcome.NEED_LOGIN -> trail += q.note
                QuarkShare.Outcome.FAILED -> trail += "网盘指令：${q.note}"
                QuarkShare.Outcome.NONE -> Unit
            }
        }

        // ① 网盘
        when (val disk = Netdisk.resolve(raw, context)) {
            is Netdisk.Outcome.Ok -> return@withContext Result(disk.url, "网盘·${disk.kind.label}", diskHeader(disk.kind), trail + disk.note)
            is Netdisk.Outcome.NeedLogin -> trail += disk.hint
            is Netdisk.Outcome.Failed -> trail += "${disk.kind.label}：${disk.reason}"
            Netdisk.Outcome.NotNetdisk -> trail += "不是网盘链接"
        }

        // ② 解析接口
        for (parse in parses.take(MAX_PARSES)) {
            val hit = withTimeoutOrNull(PARSE_TIMEOUT_MS) { tryParse(raw, parse, header) }
            if (!hit.isNullOrBlank()) {
                return@withContext Result(hit, "解析·${parse.name}", extraHeader(parse) + header, trail + "解析·${parse.name} 成功")
            }
            trail += "解析·${parse.name} 无结果"
        }

        // ③ 自己扒页面
        val page = withTimeoutOrNull(PARSE_TIMEOUT_MS) { fetchPage(raw, header) }
        val stream = page?.let { PlayParser.extractStream(it) }
        if (!stream.isNullOrBlank()) {
            return@withContext Result(stream, "页内直链", header, trail + "页面里找到直链")
        }
        val title = page?.let { Regex("""<title>([^<]{0,60})</title>""").find(it)?.groupValues?.get(1) } ?: ""
        if (title.isNotBlank()) trail += "页面标题：$title"
        trail += "页面里没有 m3u8/mp4"
        Result("", trail.last(), header, trail)
    }

    /** 单条解析接口：`type 0` = url 后拼播放地址，`type 1` = POST `url=...`。 */
    private fun tryParse(raw: String, parse: ParseApi, header: Map<String, String>): String? {
        val encoded = URLEncoder.encode(raw, "UTF-8")
        val extra = extraHeader(parse) + header
        val text = if (parse.type == 1) {
            postForm(parse.url, "url=$encoded", extra)
        } else {
            val target = if (parse.url.contains("?") || parse.url.endsWith("=")) parse.url + encoded
            else parse.url + encoded
            getText(target, extra)
        }
        if (text.isBlank()) return null
        return streamFromResponse(text)
    }

    /**
     * 解析接口的返回值有三种形态：
     * JSON（`{"url":"..."}` / `{"code":200,"data":"..."}`）、纯 m3u8 文本、以及 HTML。
     * 三种都按「先 JSON 字段、再正则」处理，避免只认一种而把能用的接口判死。
     */
    private fun streamFromResponse(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            if (obj != null) {
                for (key in listOf("url", "playUrl", "data", "result", "src")) {
                    val value = obj.optString(key)
                    if (value.startsWith("http") && PlayParser.looksPlayable(value)) return value
                }
            }
        }
        if ((trimmed.startsWith("http") || trimmed.startsWith("//")) && trimmed.length < 2048 &&
            !trimmed.contains(" ") && PlayParser.looksPlayable(trimmed)
        ) {
            return if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        }
        return PlayParser.extractStream(text)
    }

    private fun extraHeader(parse: ParseApi): Map<String, String> {
        if (parse.ext.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(parse.ext)
            val h = obj.optJSONObject("header") ?: return emptyMap()
            buildMap {
                h.keys().forEach { k -> h.optString(k).takeIf { it.isNotBlank() }?.let { put(k, it) } }
            }
        }.getOrDefault(emptyMap())
    }

    private fun diskHeader(kind: Netdisk.Kind): Map<String, String> = when (kind) {
        Netdisk.Kind.ALI -> mapOf("Referer" to "https://www.alipan.com/", "User-Agent" to UA)
        Netdisk.Kind.QUARK, Netdisk.Kind.UC -> mapOf("Referer" to "https://pan.quark.cn/", "User-Agent" to UA)
        Netdisk.Kind.BAIDU -> mapOf("Referer" to "https://pan.baidu.com/", "User-Agent" to UA)
        else -> mapOf("User-Agent" to UA)
    }

    private suspend fun fetchPage(url: String, header: Map<String, String>): String? {
        val h = if (header.isEmpty()) mapOf("User-Agent" to UA, "Referer" to url) else header
        return runCatching { CmsClient().raw(url, h) }.getOrNull()
    }

    private fun getText(url: String, header: Map<String, String>): String = runCatching {
        val builder = Request.Builder().url(url).get()
        if (header["User-Agent"].isNullOrBlank()) builder.header("User-Agent", UA)
        header.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { it.body?.string().orEmpty() }
    }.getOrDefault("")

    private fun postForm(url: String, body: String, header: Map<String, String>): String = runCatching {
        val builder = Request.Builder().url(url)
            .post(body.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
        if (header["User-Agent"].isNullOrBlank()) builder.header("User-Agent", UA)
        header.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { it.body?.string().orEmpty() }
    }.getOrDefault("")
}
