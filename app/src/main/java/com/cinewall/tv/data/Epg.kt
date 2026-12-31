package com.cinewall.tv.data

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 直播节目表（EPG / XMLTV）。
 *
 * 不做「编出来的节目表」：只解析用户自己填的 XMLTV（很多直播源都配套一个 `epg.xml`），
 * 解析不出就老实显示「无节目单」，绝不拿时间轴瞎猜——观众被假节目表骗一次就不会再信这页。
 *
 * 支持的标准写法：
 * ```
 * <tv>
 *   <channel id="cctv1"><display-name>CCTV-1</display-name><display-name>CCTV1 综合</display-name></channel>
 *   <programme start="20260101120000 +0800" stop="20260101123000 +0800" channel="cctv1">
 *     <title>新闻30分</title><desc>…</desc>
 *   </programme>
 * </tv>
 * ```
 */
data class EpgProgram(
    val channelId: String,
    val title: String,
    val desc: String,
    val startMs: Long,
    val stopMs: Long
) {
    /** 例如 `20:00-21:00`；跨天用 `23:30-00:30`，不加日期，节目单本来就是当天看。 */
    val timeText: String
        get() {
            val fmt = SimpleDateFormat("HH:mm", Locale.CHINA)
            return "${fmt.format(startMs)}-${fmt.format(stopMs)}"
        }

    fun isLive(at: Long): Boolean = at >= startMs && at < stopMs

    fun progress(at: Long): Float {
        val span = (stopMs - startMs).coerceAtLeast(1L)
        return ((at - startMs).toFloat() / span).coerceIn(0f, 1f)
    }
}

class EpgGuide(
    private val programs: List<EpgProgram>,
    private val names: Map<String, List<String>>
) {
    /** 按频道名取节目（今天及以后，按开始时间升序）。 */
    fun forChannel(channelName: String): List<EpgProgram> {
        val key = norm(channelName)
        if (key.isEmpty()) return emptyList()
        val ids = names.filter { (id, aliases) ->
            norm(id) == key || aliases.any { alias -> norm(alias) == key }
        }.keys.toMutableSet()
        if (ids.isEmpty()) {
            // 精确没命中时退一步：频道名互相包含（「CCTV1」vs「CCTV-1 综合」这种写法差异很常见）
            names.forEach { (id, aliases) ->
                val all = aliases + id
                if (all.any { alias ->
                        val n = norm(alias)
                        n.length >= 3 && key.length >= 3 && (n.contains(key) || key.contains(n))
                    }
                ) ids += id
            }
        }
        if (ids.isEmpty()) return emptyList()
        return programs.filter { it.channelId in ids }.sortedBy { it.startMs }
    }

    fun current(channelName: String, at: Long = System.currentTimeMillis()): EpgProgram? =
        forChannel(channelName).firstOrNull { it.isLive(at) }

    fun next(channelName: String, at: Long = System.currentTimeMillis()): EpgProgram? =
        forChannel(channelName).firstOrNull { it.startMs > at }

    val isEmpty: Boolean get() = programs.isEmpty()

    companion object {
        val EMPTY = EpgGuide(emptyList(), emptyMap())

        fun parse(xml: String): EpgGuide {
            if (xml.isBlank()) return EMPTY
            val doc = runCatching {
                DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
                    .newDocumentBuilder()
                    .parse(InputSource(StringReader(xml)))
            }.getOrNull() ?: return EMPTY

            val names = mutableMapOf<String, List<String>>()
            val channels = doc.getElementsByTagName("channel")
            for (i in 0 until channels.length) {
                val ch = channels.item(i) as? Element ?: continue
                val id = ch.getAttribute("id").trim()
                if (id.isEmpty()) continue
                val display = mutableListOf<String>()
                val nodes = ch.getElementsByTagName("display-name")
                for (j in 0 until nodes.length) {
                    val text = nodes.item(j)?.textContent?.trim().orEmpty()
                    if (text.isNotEmpty()) display += text
                }
                names[id] = display
            }

            val list = mutableListOf<EpgProgram>()
            val programmes = doc.getElementsByTagName("programme")
            for (i in 0 until programmes.length) {
                val p = programmes.item(i) as? Element ?: continue
                val channelId = p.getAttribute("channel").trim()
                val start = parseTime(p.getAttribute("start")) ?: continue
                val stop = parseTime(p.getAttribute("stop")) ?: (start + 30 * 60_000L)
                val title = textOf(p, "title").ifBlank { "未命名节目" }
                val desc = textOf(p, "desc")
                list += EpgProgram(channelId, title, desc, start, stop.coerceAtLeast(start + 60_000L))
            }
            return EpgGuide(list, names)
        }

        private fun textOf(parent: Element, tag: String): String {
            val nodes = parent.getElementsByTagName(tag)
            if (nodes.length == 0) return ""
            return nodes.item(0)?.textContent?.trim().orEmpty()
        }

        /** XMLTV 时间：`20260101120000 +0800` 或 `20260101120000`，带不带时区都要认。 */
        private fun parseTime(raw: String): Long? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            val patterns = listOf("yyyyMMddHHmmss Z", "yyyyMMddHHmmss", "yyyyMMddHHmm Z", "yyyyMMddHHmm")
            patterns.forEach { pattern ->
                val parsed = runCatching {
                    SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(text)
                }.getOrNull()
                if (parsed != null) return parsed.time
            }
            return null
        }

        /** 归一：去掉空格/分隔符/清晰度后缀，让「CCTV-1 综合 HD」对上「cctv1」。 */
        private fun norm(raw: String): String {
            var s = raw.lowercase(Locale.ROOT)
            s = s.replace(Regex("""[\s\-_·:：/]+"""), "")
            s = s.replace("高清", "").replace("超清", "").replace("标清", "")
            s = s.replace("hd", "").replace("4k", "").replace("频道", "")
            return s.trim()
        }
    }
}
