package com.cinewall.tv.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * `vod_play_from` 用 `$$$` 分隔线路，`vod_play_url` 同样用 `$$$` 分线路、
 * 线路内部用 `#` 分集、集名与地址之间用 `$` 分隔。
 *
 * 注意：片名里可能出现 `$`，所以分隔符必须取**最后一个** `$`。
 */
object PlayParser {

    /**
     * 智能去广（设置页可关）：线路名里带「广告/推广/福利/加群」这类标记的直接不摆出来。
     * 采集源爱在 `vod_play_from` 里插一条引流线路，点进去是 30 秒广告或一个加群页，
     * 用户看到的就是「这部片播不了」。开关由 AppState 启动时从设置同步过来。
     */
    @Volatile
    var skipAds: Boolean = true

    private val AD_WORDS = listOf("广告", "推广", "福利", "公告", "加群", "ad_", "gg")

    fun lines(vod: Vod, siteApi: String): List<PlayLine> {
        val froms = vod.playFrom.split("$$$").map { it.trim() }.filter { it.isNotEmpty() }
        val urls = vod.playUrl.split("$$$").filter { it.isNotBlank() }
        val count = maxOf(froms.size, urls.size)
        if (count == 0) return emptyList()

        val base = siteApi.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }

        return (0 until count).map { index ->
            val name = froms.getOrNull(index) ?: "线路${index + 1}"
            val raw = urls.getOrNull(index).orEmpty()
            val episodes = raw.split("#").mapNotNull { segment ->
                val piece = segment.trim()
                if (piece.isEmpty()) return@mapNotNull null
                val split = piece.lastIndexOf('$')
                if (split <= 0) {
                    Episode(piece, absolutize(piece, base))
                } else {
                    Episode(
                        piece.substring(0, split).trim(),
                        absolutize(piece.substring(split + 1).trim(), base)
                    )
                }
            }
            PlayLine(name, episodes)
        }.filter { it.episodes.isNotEmpty() }
            .filter { line -> !skipAds || AD_WORDS.none { w -> line.name.contains(w, ignoreCase = true) } }
    }

    private fun absolutize(url: String, base: String?): String {
        if (url.startsWith("http://") || url.startsWith("https://")) return url
        if (url.startsWith("//")) return "https:$url"
        if (url.startsWith("/") && base != null) return base + url
        return url
    }

    /**
     * 这个地址能不能直接喂给播放器？
     *
     * 采集源的 `vod_play_from` 里常见两条线路：`feifan`（`/share/<hash>` 分享页，给浏览器看的 HTML）
     * 和 `ffm3u8`（真正的 `index.m3u8`）。TVBox 之所以能播，是它的 spider 在播放前去把分享页
     * 解析成真实的播放地址；我们直接把分享页塞给 ExoPlayer，只会得到
     * `UnrecognizedInputFormatException: None of the available extractors ... could read the stream`。
     * 所以先按后缀判断，不像流地址的就得先解析。
     */
    fun looksPlayable(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        if (url.contains("m3u8", true)) return true
        return path.endsWith(".mp4") || path.endsWith(".m3u") || path.endsWith(".mpd") ||
            path.endsWith(".flv") || path.endsWith(".ts") || path.endsWith(".mkv")
    }

    /**
     * 从分享页 HTML 里捞出真正的播放地址。
     * 这类页面通常把地址写在 JS 变量或 JSON 里（`"url":"https:\/\/x\/index.m3u8"`），
     * 所以要先还原转义斜杠再匹配。取不到就返回 null，由调用方给出可读提示，不要静默黑屏。
     */
    fun extractStream(html: String): String? {
        val text = html.replace("\\/", "/").replace("\\\\", "\\")
        val patterns = listOf(
            Regex("""https?://[^"'\s\\]+?\.m3u8[^"'\s\\]*""", RegexOption.IGNORE_CASE),
            Regex("""https?://[^"'\s\\]+?\.mp4[^"'\s\\]*""", RegexOption.IGNORE_CASE),
            Regex("""https?://[^"'\s\\]+?\.mpd[^"'\s\\]*""", RegexOption.IGNORE_CASE)
        )
        for (pattern in patterns) {
            val hit = pattern.find(text)?.value?.trim()
            if (!hit.isNullOrBlank()) return hit
        }
        return null
    }
}
