package com.cinewall.tv.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 播放会话：进播放页时把「这部片在这个源的全部线路 + 其它源」一起带过去。
 *
 * 影视仓的播放页为什么能选集、切线路、换源？因为它拿的是整个 Detail 对象，
 * 而不是一条地址。CineWall 之前只传了一个 URL，所以播放页只能播一集、出事只能退出去重选。
 *
 * 站点要用完整字段（spider 站的 `api`/`ext`/jar 都得带上），否则换源时拉不起 spider。
 */
data class SessionSite(
    val key: String,
    val name: String,
    val api: String,
    val type: Int = 1,
    val header: Map<String, String> = emptyMap(),
    val spiderApi: String = "",
    val ext: String = "",
    val jarUrl: String = "",
    val jarMd5: String = ""
) {
    fun toSite(): TvSite = TvSite(
        key = key, name = name, api = api, type = type, header = header,
        spiderApi = spiderApi, ext = ext, jarUrl = jarUrl, jarMd5 = jarMd5
    )

    companion object {
        fun of(site: TvSite) = SessionSite(
            key = site.key, name = site.name, api = site.api, type = site.type,
            header = site.header, spiderApi = site.spiderApi, ext = site.ext,
            jarUrl = site.jarUrl, jarMd5 = site.jarMd5
        )

        fun fromJson(o: JSONObject): SessionSite {
            val header = mutableMapOf<String, String>()
            o.optJSONObject("header")?.let { h -> h.keys().forEach { header[it] = h.optString(it) } }
            return SessionSite(
                key = o.optString("key"),
                name = o.optString("name"),
                api = o.optString("api"),
                type = o.optInt("type", 1),
                header = header,
                spiderApi = o.optString("spiderApi"),
                ext = o.optString("ext"),
                jarUrl = o.optString("jarUrl"),
                jarMd5 = o.optString("jarMd5")
            )
        }
    }
}

data class SessionSource(val site: SessionSite, val vodId: String, val name: String)

data class PlayerSession(
    val vodName: String,
    val vodId: String,
    val site: SessionSite,
    val lines: List<PlayLine>,
    val lineIndex: Int,
    val episodeIndex: Int,
    val startMs: Long = 0L,
    /** 同一部片的其它源：播放页「换源」直接换，不必退回去重挑。 */
    val sources: List<SessionSource> = emptyList()
) {
    val line: PlayLine? get() = lines.getOrNull(lineIndex)
    val episode: Episode? get() = line?.episodes?.getOrNull(episodeIndex)

    fun toJson(): String {
        val obj = JSONObject()
            .put("vodName", vodName)
            .put("vodId", vodId)
            .put("site", site.toJson())
            .put("lineIndex", lineIndex)
            .put("episodeIndex", episodeIndex)
            .put("startMs", startMs)
        val lineArr = JSONArray()
        lines.forEach { line ->
            val eps = JSONArray()
            line.episodes.forEach { eps.put(JSONObject().put("name", it.name).put("url", it.url)) }
            lineArr.put(JSONObject().put("name", line.name).put("episodes", eps))
        }
        obj.put("lines", lineArr)
        val srcArr = JSONArray()
        sources.forEach {
            srcArr.put(
                JSONObject().put("site", it.site.toJson()).put("vodId", it.vodId).put("name", it.name)
            )
        }
        obj.put("sources", srcArr)
        return obj.toString()
    }

    companion object {
        fun fromJson(raw: String?): PlayerSession? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val lines = mutableListOf<PlayLine>()
                val lineArr = obj.optJSONArray("lines") ?: JSONArray()
                for (i in 0 until lineArr.length()) {
                    val l = lineArr.optJSONObject(i) ?: continue
                    val eps = mutableListOf<Episode>()
                    val epArr = l.optJSONArray("episodes") ?: JSONArray()
                    for (j in 0 until epArr.length()) {
                        val e = epArr.optJSONObject(j) ?: continue
                        eps += Episode(e.optString("name"), e.optString("url"))
                    }
                    lines += PlayLine(l.optString("name"), eps)
                }
                val sources = mutableListOf<SessionSource>()
                val srcArr = obj.optJSONArray("sources") ?: JSONArray()
                for (i in 0 until srcArr.length()) {
                    val s = srcArr.optJSONObject(i) ?: continue
                    sources += SessionSource(
                        SessionSite.fromJson(s.optJSONObject("site") ?: JSONObject()),
                        s.optString("vodId"),
                        s.optString("name")
                    )
                }
                PlayerSession(
                    vodName = obj.optString("vodName"),
                    vodId = obj.optString("vodId"),
                    site = SessionSite.fromJson(obj.optJSONObject("site") ?: JSONObject()),
                    lines = lines,
                    lineIndex = obj.optInt("lineIndex", 0),
                    episodeIndex = obj.optInt("episodeIndex", 0),
                    startMs = obj.optLong("startMs", 0L),
                    sources = sources
                )
            }.getOrNull()
        }
    }
}

fun SessionSite.toJson(): JSONObject {
    val o = JSONObject()
        .put("key", key).put("name", name).put("api", api).put("type", type)
        .put("spiderApi", spiderApi).put("ext", ext).put("jarUrl", jarUrl).put("jarMd5", jarMd5)
    if (header.isNotEmpty()) {
        val h = JSONObject()
        header.forEach { (k, v) -> h.put(k, v) }
        o.put("header", h)
    }
    return o
}
