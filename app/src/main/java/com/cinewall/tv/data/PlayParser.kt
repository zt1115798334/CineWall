package com.cinewall.tv.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * `vod_play_from` 用 `$$$` 分隔线路，`vod_play_url` 同样用 `$$$` 分线路、
 * 线路内部用 `#` 分集、集名与地址之间用 `$` 分隔。
 *
 * 注意：片名里可能出现 `$`，所以分隔符必须取**最后一个** `$`。
 */
object PlayParser {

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
    }

    private fun absolutize(url: String, base: String?): String {
        if (url.startsWith("http://") || url.startsWith("https://")) return url
        if (url.startsWith("//")) return "https:$url"
        if (url.startsWith("/") && base != null) return base + url
        return url
    }
}
