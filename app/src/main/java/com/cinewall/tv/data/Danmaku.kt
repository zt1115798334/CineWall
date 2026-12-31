package com.cinewall.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** 一条弹幕：出现秒数、正文、颜色（0xRRGGBB）。 */
data class DanLine(val atSec: Float, val text: String, val color: Int = 0xFFFFFF)

/**
 * 弹幕源。
 *
 * 影视仓/FongMi 的弹幕是接「弹弹Play」的公开接口：先按片名+集数搜剧集，再按 episodeId 拉弹幕。
 * 它的评论接口是分段返回的（每段几十条，带 `withRelated` 会把同名的其它季一起带上），
 * 所以这里统一按 `p` 字段（`时间,模式,颜色,uid`）解析、归并、按时间排序。
 *
 * 设置里可以填自定义弹幕接口（`{name}` / `{ep}` 占位），返回格式兼容：
 * `{"comments":[{"p":"12.5,1,16777215","m":"..."}]}` 或 `[{"time":12.5,"text":"..."}]`。
 */
object Danmaku {
    private const val API = "https://api.dandanplay.net/api/v2"
    private const val UA = "CineWall/1.0 (Android)"

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .build()

    /** 拉弹幕。空列表 = 这条片子没有弹幕源（不算错误，播放器静默）。 */
    suspend fun load(
        vodName: String,
        episodeLabel: String,
        episodeIndex: Int,
        api: String = "",
        fileUrl: String = ""
    ): List<DanLine> = withContext(Dispatchers.IO) {
        // ① 用户给了弹幕文件（B 站 XML / 弹弹Play JSON）：直接读它，这类源最稳，也是各家播放器共同的兜底手段
        if (fileUrl.isNotBlank()) {
            fetchUrl(fileUrl)?.let { body -> parse(body).takeIf { it.isNotEmpty() }?.let { return@withContext it } }
        }
        val name = Aggregator.cleanName(vodName).ifBlank { vodName }
        if (name.isBlank()) return@withContext emptyList()
        val ep = episodeNo(episodeLabel, episodeIndex)
        runCatching {
            if (api.isNotBlank()) fetchTemplate(api, name, ep) else fetchDandan(name, ep)
        }.getOrDefault(emptyList())
    }

    /** 抓一个弹幕文件/接口地址（自动识别 XML 或 JSON）。 */
    suspend fun loadUrl(url: String): List<DanLine> = withContext(Dispatchers.IO) {
        fetchUrl(url)?.let { parse(it) } ?: emptyList()
    }

    private fun fetchUrl(url: String): String? = get(url)

    /**
     * 集数：详情页给的集名五花八门（`第03集` / `03` / `EP03` / `第3集 高清`），
     * 取第一个 1~4 位数字；实在没有就用「第几集」的下标。
     */
    fun episodeNo(label: String, index: Int): Int {
        Regex("\\d{1,4}").find(label)?.value?.toIntOrNull()?.let { if (it in 1..3000) return it }
        return index + 1
    }

    private fun fetchDandan(anime: String, ep: Int): List<DanLine> {
        val searchUrl = "$API/search/episodes?anime=${enc(anime)}&episode=$ep"
        val searchBody = get(searchUrl) ?: return emptyList()
        val episodes = JSONObject(searchBody).optJSONArray("animes") ?: JSONArray()
        var episodeId = 0L
        // 优先取标题完全一致的那一条，其次取第一个（弹弹Play 的模糊搜索会带出同名前传）
        outer@ for (i in 0 until episodes.length()) {
            val animeObj = episodes.optJSONObject(i) ?: continue
            val eps = animeObj.optJSONArray("episodes") ?: continue
            for (j in 0 until eps.length()) {
                val e = eps.optJSONObject(j) ?: continue
                val id = e.optLong("episodeId")
                if (id <= 0L) continue
                if (episodeId == 0L) episodeId = id
                val title = e.optString("episodeTitle")
                if (title.contains(ep.toString()) && animeObj.optString("animeTitle").let {
                        Aggregator.sameFilm(it, anime)
                    }
                ) {
                    episodeId = id
                    break@outer
                }
            }
        }
        if (episodeId <= 0L) return emptyList()
        val commentBody = get("$API/comment/$episodeId?withRelated=true&chConvert=1") ?: return emptyList()
        return parse(commentBody)
    }

    private fun fetchTemplate(tpl: String, name: String, ep: Int): List<DanLine> {
        val url = tpl.replace("{name}", enc(name)).replace("{ep}", ep.toString())
        val body = get(url) ?: return emptyList()
        return parse(body)
    }

    private fun get(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .build()
        return runCatching {
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.string()
            }
        }.getOrNull()
    }

    /** 解析：`{"comments":[{"p":..,"m":..}]}`、`{"data":[...]}`、或直接一个数组。 */
    fun parse(body: String): List<DanLine> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return emptyList()
        // B 站/AcFun 弹幕 XML：<d p="12.34,1,25,16777215,...">文本</d>
        if (trimmed.startsWith("<")) return parseXml(trimmed)
        val arr: JSONArray = runCatching {
            if (trimmed.startsWith("[")) JSONArray(trimmed)
            else JSONObject(trimmed).let {
                it.optJSONArray("comments")
                    ?: it.optJSONArray("data")
                    ?: it.optJSONArray("danmaku")
                    ?: it.optJSONObject("data")?.optJSONArray("comments")
                    ?: JSONArray()
            }
        }.getOrDefault(JSONArray())
        if (arr.length() == 0) return emptyList()
        val out = ArrayList<DanLine>(arr.length().coerceAtMost(4000))
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val text = (o.optString("m").ifBlank { o.optString("text") }).trim()
            if (text.isEmpty() || text.length > 160) continue
            val p = o.optString("p")
            val at: Float
            val color: Int
            if (p.isNotBlank()) {
                val parts = p.split(",")
                at = parts.getOrNull(0)?.toFloatOrNull() ?: continue
                val raw = parts.getOrNull(2)?.toIntOrNull() ?: 0xFFFFFF
                color = if (raw in 0..0xFFFFFF) raw else 0xFFFFFF
            } else {
                at = o.optDouble("time", -1.0).toFloat()
                if (at < 0f) continue
                color = o.optInt("color", 0xFFFFFF).let { if (it in 0..0xFFFFFF) it else 0xFFFFFF }
            }
            if (at < 0f || at > 24 * 3600f) continue
            out += DanLine(at, text, color)
        }
        out.sortBy { it.atSec }
        return if (out.size > 4000) out.subList(0, 4000) else out
    }

    /**
     * B 站弹幕 XML。
     * `p` 段位：时间(秒), 模式(1滚动/4底部/5顶部), 字号, 颜色(十进制), 时间戳, 池, 用户哈希, 行号。
     */
    fun parseXml(xml: String): List<DanLine> {
        val out = ArrayList<DanLine>()
        val re = Regex("<d\\s+p=\"([^\"]*)\"[^>]*>([^<]*)</d>")
        for (m in re.findAll(xml)) {
            if (out.size >= 4000) break
            val p = m.groupValues[1].split(",")
            val at = p.getOrNull(0)?.toFloatOrNull() ?: continue
            val color = p.getOrNull(3)?.toIntOrNull()?.let { if (it in 0..0xFFFFFF) it else 0xFFFFFF } ?: 0xFFFFFF
            val text = m.groupValues[2].trim()
            if (text.isEmpty() || at < 0f) continue
            out += DanLine(at, text, color)
        }
        out.sortBy { it.atSec }
        return out
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
