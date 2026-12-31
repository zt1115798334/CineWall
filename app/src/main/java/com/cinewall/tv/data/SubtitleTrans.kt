package com.cinewall.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 外挂字幕翻译。
 *
 * 影视仓/FongMi 的「字幕翻译服务」是给网盘片用的：这些片子内嵌字幕基本是外语甚至没有，
 * 外挂一个 srt 再翻一遍中文才看得懂。我们的做法：
 *  1. 下载 srt/vtt（Latin-1 与 UTF-8 都试，中文站导出经常没 BOM）；
 *  2. 按 `HH:MM:SS,mmm --> HH:MM:SS,mmm` 切块，只翻正文、时间轴原样保留；
 *  3. 译文走 Google 公共翻译端点（无需 key），每批 20 行一次请求，
 *     译文行数与原文不等时退回逐行翻，最后成功多少翻多少，失败的保留原文；
 *  4. 结果写到 `cacheDir/sub/<hash>.srt`，交回播放器当外挂字幕。
 *
 * 全部失败返回 null，播放器提示「翻译失败」，不静默改字幕。
 */
object SubtitleTrans {
    private const val GOOGLE = "https://translate.googleapis.com/translate_a/single"
    private const val BATCH = 18
    private const val MAX_CUES = 1200

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    data class Cue(val head: String, val text: String)

    /** 翻译并落盘；返回可直接交给 ExoPlayer 的本地 srt 文件。 */
    suspend fun translate(
        context: Context,
        url: String,
        targetLang: String = "zh-CN"
    ): File? = withContext(Dispatchers.IO) {
        val lang = targetLang.ifBlank { "zh-CN" }
        val dir = File(context.cacheDir, "sub").apply { mkdirs() }
        val out = File(dir, "sub_" + (url.hashCode().toUInt().toString(16)) + "_" + lang + ".srt")
        // 命中缓存直接复用：换个线路重看同一集不用再翻一遍
        if (out.exists() && out.length() > 512) return@withContext out

        val raw = download(url) ?: return@withContext null
        val cues = parse(raw)
        if (cues.isEmpty()) return@withContext null

        val sb = StringBuilder()
        var translated = 0
        var i = 0
        while (i < cues.size) {
            val end = (i + BATCH).coerceAtMost(cues.size)
            val chunk = cues.subList(i, end)
            val joined = chunk.joinToString("\n") { it.text.replace("\n", " ").trim() }
            var lines = runCatching { translateText(joined, lang) }.getOrNull()?.split("\n")
            if (lines == null || lines.size != chunk.size) {
                // 批量对不上行数就逐行走：慢一点，但不会把整块字幕整体串行
                lines = chunk.map { c ->
                    runCatching { translateText(c.text.replace("\n", " ").trim(), lang) }.getOrNull() ?: ""
                }
            }
            chunk.forEachIndexed { idx, cue ->
                val t = lines.getOrNull(idx)?.trim().orEmpty().ifBlank { cue.text }
                if (t != cue.text) translated++
                sb.append(cue.head).append('\n').append(t).append("\n\n")
            }
            i = end
        }
        if (translated == 0) return@withContext null
        val ok = runCatching { out.writeText(sb.toString(), Charsets.UTF_8) }.isSuccess
        return@withContext if (ok && out.length() > 0) out else null
    }

    private fun download(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) CineWall")
            .build()
        val bytes = runCatching {
            client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
        }.getOrNull() ?: return null
        // 字幕站常见两种编码：UTF-8（多数）与 GBK（国内老压片）。两种都试，谁不乱码用谁。
        val utf8 = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()
        if (utf8 != null && !utf8.contains('\uFFFD')) return utf8
        return runCatching { String(bytes, charset("GBK")) }.getOrNull() ?: utf8
    }

    /** 切块：兼容 srt（逗号毫秒）与 vtt（点号毫秒、带 WEBVTT 头）。 */
    fun parse(raw: String): List<Cue> {
        val text = raw.replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Cue>()
        val blocks = text.split(Regex("\n{2,}"))
        var idx = 0
        for (block in blocks) {
            if (out.size >= MAX_CUES) break
            val lines = block.trim().split("\n")
            val timeAt = lines.indexOfFirst { it.contains("-->") }
            if (timeAt < 0) continue
            val head = lines[timeAt].trim()
            val body = lines.drop(timeAt + 1)
                .joinToString("\n")
                .replace(Regex("<[^>]+>"), "")     // 去掉 <i> 之类的样式标签
                .replace(Regex("\\{[^}]*\\}"), "")  // 去掉 ass 的 {\an8} 定位标记
                .trim()
            if (body.isBlank()) continue
            idx++
            out += Cue("$idx\n$head", body)
        }
        return out
    }

    private fun translateText(text: String, lang: String): String {
        if (text.isBlank()) return text
        val q = URLEncoder.encode(text, "UTF-8")
        val url = "$GOOGLE?client=gtx&sl=auto&tl=$lang&dt=t&q=$q"
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
        val body = client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return text
            r.body?.string().orEmpty()
        }
        // 返回形如 [[["译文","原文",null,null,10],["第二行","..."]],null,"en"]
        val arr = runCatching { JSONArray(body) }.getOrNull() ?: return text
        val seg = arr.optJSONArray(0) ?: return text
        val sb = StringBuilder()
        for (i in 0 until seg.length()) {
            val part = seg.optJSONArray(i) ?: continue
            sb.append(part.optString(0))
        }
        return sb.toString().ifBlank { text }
    }
}
