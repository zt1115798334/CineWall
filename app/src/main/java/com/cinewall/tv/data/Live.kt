package com.cinewall.tv.data

/**
 * 直播源解析。
 *
 * 影视仓「直播」页吃两种最常见的格式，两种都认：
 *
 * **m3u**：
 * ```
 * #EXTM3U
 * #EXTINF:-1 tvg-name="CCTV1" group-title="央视",CCTV-1 综合
 * http://x/live/cctv1.m3u8
 * ```
 * **txt（TVBox 标准）**：
 * ```
 * 央视频道,#genre#
 * CCTV-1,http://x/live/cctv1.m3u8
 * 地方频道,#genre#
 * 湖南卫视,http://x/live/hunan.m3u8
 * ```
 * 空行、`#` 注释、重复地址都会被丢掉。
 */
data class LiveChannel(val name: String, val group: String, val url: String)

object LiveSource {

    fun parse(raw: String): List<LiveChannel> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val list = if (text.contains("#EXTINF", ignoreCase = true)) parseM3u(text) else parseTxt(text)
        return list.distinctBy { it.name + "|" + it.url }
    }

    private fun parseM3u(text: String): List<LiveChannel> {
        val out = mutableListOf<LiveChannel>()
        var group = "默认"
        var title = ""
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    group = attr(line, "group-title").ifBlank { group }
                    title = line.substringAfterLast(',').trim().ifBlank {
                        attr(line, "tvg-name").ifBlank { "未命名频道" }
                    }
                }
                line.startsWith("#") -> Unit
                line.startsWith("http", ignoreCase = true) -> {
                    out += LiveChannel(
                        name = title.ifBlank { urlTail(line) },
                        group = group,
                        url = line
                    )
                    title = ""
                }
            }
        }
        return out
    }

    private fun parseTxt(text: String): List<LiveChannel> {
        val out = mutableListOf<LiveChannel>()
        var group = "默认"
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            if (line.endsWith("#genre#")) {
                group = line.removeSuffix("#genre#").trim().ifBlank { "默认" }
                return@forEach
            }
            val cut = line.lastIndexOf(',')
            if (cut <= 0) return@forEach
            val name = line.substring(0, cut).trim()
            val url = line.substring(cut + 1).trim()
            if (!url.startsWith("http", ignoreCase = true)) return@forEach
            out += LiveChannel(name.ifBlank { urlTail(url) }, group, url)
        }
        return out
    }

    private fun attr(line: String, key: String): String {
        val regex = Regex("""$key\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        return regex.find(line)?.groupValues?.getOrNull(1).orEmpty().trim()
    }

    private fun urlTail(url: String): String =
        url.substringAfterLast('/').substringBefore('?').ifBlank { "频道" }
}
