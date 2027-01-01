package com.cinewall.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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

    /**
     * 内置兜底解析接口：只在**配置里的 `parses` 全部失败之后**才跑（并发、8 秒封顶）。
     *
     * 为什么要有它：饭太硬这类配置靠公共解析站把「腾讯/爱奇艺分享页」换成 m3u8，
     * 那几个站经常整批挂掉（实测 4 条全无结果），于是整部片都播不了 —— 但片子本身是有货的。
     * 这批接口都是「拼分享页 URL」型（type 0），不依赖任何账号，挂了也只是拖慢 8 秒。
     * 用户可以在设置里关掉。
     */
    private val BUILTIN_PARSES = listOf(
        ParseApi("内置·M1907", 0, "https://z1.m1907.cn/?jx="),
        ParseApi("内置·XMFLV", 0, "https://jx.xmflv.com/?url="),
        ParseApi("内置·OKJX", 0, "https://okjx.cc/?url="),
        ParseApi("内置·2S0", 0, "https://jx.2s0.cn/player/?url="),
        ParseApi("内置·JSON", 0, "https://jx.jsonplayer.com/player/?url="),
        ParseApi("内置·M3U8", 0, "https://jx.m3u8.tv/jx.php?url="),
        ParseApi("内置·PLAYERJY", 0, "https://jx.playerjy.com/?url="),
        ParseApi("内置·AIDOUER", 0, "https://jx.aidouer.net/?url=")
    )

    /**
     * 解析接口的「健康记录」：30 分钟内失败过的站直接跳过，成功一次立刻恢复。
     *
     * 真机实测：饭太硬配置里那 4 条公共解析（王/二/小/帅）整批失效，每条都要等 9 秒超时，
     * 起播时白等一轮才轮到内置兜底。跳过已知挂掉的，起播就直接进下一步；
     * 设置页「测」按钮走的是 [testParse]，它是强制测、不看记录，测通了就把记录清掉。
     */
    object ParseHealth {
        private const val TTL_MS = 30 * 60 * 1000L

        fun isBad(context: Context?, name: String): Boolean {
            if (context == null) return false
            val ts = Store.parseBadMap(context)[name] ?: return false
            return System.currentTimeMillis() - ts < TTL_MS
        }

        fun markBad(context: Context?, name: String) {
            if (context == null) return
            Store.markParseBad(context, name)
        }

        fun markOk(context: Context?, name: String) {
            if (context == null) return
            Store.markParseOk(context, name)
        }
    }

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
        context: Context? = null,
        builtinFallback: Boolean = true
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

        // ② 解析接口：**并发 race**，谁先吐出地址就用谁。
        //    以前是串行一个个试，单条 9 秒、8 条全死就要干等 70 秒（实测「正在解析播放地址…」
        //    能转半分钟）。并发之后最坏情况只等最慢的那一条。
        raceParses(raw, parses, header, trail, context)?.let { (parse, hit) ->
            return@withContext Result(
                hit, "解析·${parse.name}", extraHeader(parse) + header, trail + "解析·${parse.name} 成功"
            )
        }

        // ②' 配置的解析全军覆没 → 拿内置那批再并发试一次（设置里可关）
        if (builtinFallback) {
            trail += "改用内置兜底解析"
            raceParses(raw, BUILTIN_PARSES, header, trail, context)?.let { (parse, hit) ->
                return@withContext Result(
                    hit, parse.name, extraHeader(parse) + header, trail + "${parse.name} 成功"
                )
            }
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

    /**
     * 设置页「解析自测」：拿一条真实的分享页 URL，单独试一条解析接口。
     *
     * 为什么值得做：饭太硬那 4 条公共解析会整批失效，而界面上只有一句「播不了」。
     * 有了这个，用户能自己看见「解析·王 通 / 解析·帅 无结果」，从而知道该关谁、
     * 或者该去别处找一条能用的。测试串用的是配置里真实出现过的腾讯分享页。
     */
    suspend fun testParse(parse: ParseApi, share: String = TEST_SHARE): Result =
        withContext(Dispatchers.IO) {
            val hay = withTimeoutOrNull(PARSE_TIMEOUT_MS) {
                runCatching { tryParse(share, parse, emptyMap()) }.getOrNull()
            }
            if (hay.isNullOrBlank()) {
                Result("", "解析·${parse.name} 无结果", emptyMap(), listOf("解析·${parse.name} 无结果"))
            } else {
                Result(hay, "解析·${parse.name}", extraHeader(parse), listOf("解析·${parse.name} 通"))
            }
        }

    /** 解析自测用的分享页：实测能被多数 type0 解析站识别成一条「可播」的片子页。 */
    const val TEST_SHARE = "https://v.qq.com/x/cover/mzc00200nkzol5n/w41031n"

    /**
     * 并发跑所有解析接口，第一个拿到流地址的直接返回，其余协程立刻取消。
     *
     * 失败的那些逐个写进 trail（顺序不保证，排查够用），这样失败页上还能看到
     * 「解析·帅 无结果 / 解析·小 无结果」这类逐条结论。
     */
    private suspend fun raceParses(
        raw: String,
        parses: List<ParseApi>,
        header: Map<String, String>,
        trail: MutableList<String>,
        context: Context? = null
    ): Pair<ParseApi, String>? = coroutineScope {
        val limit = parses.take(MAX_PARSES)
        // 已知挂掉的先剔除：它们每条都要等满 9 秒，留着只会把起播拖慢一整轮。
        // 全都被标挂了就整批跳过（30 分钟后记录过期会自动再试，不会永久封死）。
        val list = limit.filterNot { ParseHealth.isBad(context, it.name) }
        if (list.size < limit.size) {
            trail += "跳过 ${limit.size - list.size} 条已知无结果的解析站"
        }
        if (list.isEmpty()) return@coroutineScope null
        val channel = Channel<Pair<ParseApi, String?>>(Channel.UNLIMITED)
        val jobs = list.map { parse ->
            launch {
                val hit = withTimeoutOrNull(PARSE_TIMEOUT_MS) { tryParse(raw, parse, header) }
                channel.send(parse to hit)
            }
        }
        var winner: Pair<ParseApi, String>? = null
        for (i in list.indices) {
            val (parse, hit) = channel.receive()
            if (!hit.isNullOrBlank()) {
                ParseHealth.markOk(context, parse.name)
                winner = parse to hit
                break
            }
            ParseHealth.markBad(context, parse.name)
            trail += "解析·${parse.name} 无结果"
        }
        jobs.forEach { it.cancel() }
        winner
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
