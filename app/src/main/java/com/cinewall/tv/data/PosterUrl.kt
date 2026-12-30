package com.cinewall.tv.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * TVBox 的图床把「请求头」直接写进了图片地址尾部，形如：
 *
 *   http://img.example.com/a.jpg@Referer=https://www.douban.com/@User-Agent=Mozilla/5.0 ...
 *
 * 豆瓣、自建图床都靠 Referer 防盗链，少了这一行就 403 —— 墙上一整排灰格子基本都是这个原因，
 * 而不是网速问题。所以图片请求必须先把后缀拆出来当 header，再用干净的 URL 去要图。
 *
 * 解析规则：从右往左扫 `@`，每段必须是 `已知头名=值` 才算头；
 * 一旦遇到别的段（正常的 URL 片段）就停手，剩下的整串仍是 URL。
 */
object PosterUrl {

    /** 允许当请求头的名字（小写）。只认这些，避免把 URL 里的 `@` 误判成头。 */
    private val HEADER_KEYS = setOf(
        "referer", "user-agent", "cookie", "origin", "accept", "accept-language", "authorization"
    )

    /** 没有 Referer 时多数图床会 403，给一个不会更差的默认值。 */
    const val DEFAULT_REFERER = "https://www.douban.com/"

    data class Parts(val url: String, val headers: Map<String, String>)

    fun split(raw: String): Parts {
        var url = raw.trim()
        val headers = LinkedHashMap<String, String>()
        val schemeEnd = url.indexOf("://").let { if (it < 0) 0 else it + 3 }

        while (true) {
            val at = url.lastIndexOf('@')
            if (at <= schemeEnd) break
            val seg = url.substring(at + 1)
            val eq = seg.indexOf('=')
            if (eq <= 0) break
            val name = seg.substring(0, eq)
            if (name.lowercase() !in HEADER_KEYS) break
            // 后扫到的先放进 map（从右往左），同名头保留最右那一个
            headers[name] = seg.substring(eq + 1)
            url = url.substring(0, at)
        }
        // `//host/x.jpg` 这种省略协议的写法在 spider 数据里很常见
        val normalized = when {
            url.startsWith("//") -> "https:$url"
            url.isBlank() -> url
            !url.startsWith("http", ignoreCase = true) -> url
            else -> url
        }
        return Parts(normalized, headers)
    }

    /** 给 OkHttp 用：拆完能不能当成合法 URL 请求。 */
    fun toHttpUrlOrNull(raw: String) = split(raw).url.toHttpUrlOrNull()
}
