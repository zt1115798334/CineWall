package com.cinewall.tv.data

import android.content.Context

/** 只有两个地址要持久化，用 SharedPreferences 足够，不必上 DataStore。 */
object Store {
    private const val FILE = "cinewall"
    private const val KEY_CONFIG = "config_url"
    private const val KEY_SERVER = "server_url"
    private const val KEY_COMPACT = "force_compact"
    private const val KEY_PARSES = "parses_json"
    private const val KEY_QUARK = "quark_cookie"
    private const val KEY_BAIDU = "baidu_bduss"
    private const val KEY_ALIST = "alist_url"
    private const val KEY_HIST_LIMIT = "history_limit"
    private const val KEY_DECODE = "decode_mode"
    private const val KEY_SUBTITLE = "subtitle_url"
    private const val KEY_LIVE = "live_url"
    private const val KEY_WEBDAV = "webdav_url"
    private const val KEY_WEBDAV_USER = "webdav_user"
    private const val KEY_WEBDAV_PASS = "webdav_pass"
    private const val KEY_ALIST_TOKEN = "alist_token"
    private const val KEY_EPG = "epg_url"
    private const val KEY_LIVE_FAV = "live_fav"
    private const val KEY_AUTO_FALLBACK = "auto_fallback"
    private const val KEY_SEARCH_HIST = "search_history"

    private fun sp(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun configUrl(context: Context): String = sp(context).getString(KEY_CONFIG, "").orEmpty()

    fun saveConfigUrl(context: Context, url: String) {
        sp(context).edit().putString(KEY_CONFIG, url).apply()
    }

    fun serverUrl(context: Context): String = sp(context).getString(KEY_SERVER, "").orEmpty()

    fun saveServerUrl(context: Context, url: String) {
        sp(context).edit().putString(KEY_SERVER, url).apply()
    }

    /** 调试用：强制走紧凑布局，方便在电视上验证手机横屏那一档。 */
    fun forceCompact(context: Context): Boolean = sp(context).getBoolean(KEY_COMPACT, false)

    fun saveForceCompact(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_COMPACT, value).apply()
    }

    // ---------------------------------------------------------------- 解析接口 / 网盘凭证

    /** 配置里解析出来的 `parses`（JSON 文本）。播放前要拿它解分享页，冷启动就得还在。 */
    fun parsesJson(context: Context): String = sp(context).getString(KEY_PARSES, "").orEmpty()

    fun saveParsesJson(context: Context, json: String) {
        sp(context).edit().putString(KEY_PARSES, json).apply()
    }

    /** 夸克网盘登录 Cookie（`__puus=...; __uid=...`）：没有它只能列出文件、拿不到下载直链。 */
    fun quarkCookie(context: Context): String = sp(context).getString(KEY_QUARK, "").orEmpty()

    fun saveQuarkCookie(context: Context, value: String) {
        sp(context).edit().putString(KEY_QUARK, value.trim()).apply()
    }

    /** 百度网盘 BDUSS：取直链必需。 */
    fun baiduBduss(context: Context): String = sp(context).getString(KEY_BAIDU, "").orEmpty()

    fun saveBaiduBduss(context: Context, value: String) {
        sp(context).edit().putString(KEY_BAIDU, value.trim()).apply()
    }

    /** AList / WebDAV 入口（影视仓「网盘」页同一套思路：外面挂一份 alist，App 只当客户端）。 */
    fun alistUrl(context: Context): String = sp(context).getString(KEY_ALIST, "").orEmpty()

    fun saveAlistUrl(context: Context, value: String) {
        sp(context).edit().putString(KEY_ALIST, value.trim()).apply()
    }

    /** 解码方式：0 自动（硬解失败回退软解）、1 优先硬解、2 强制软解。 */
    fun decodeMode(context: Context): Int = sp(context).getInt(KEY_DECODE, 0)

    fun saveDecodeMode(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_DECODE, value.coerceIn(0, 2)).apply()
    }

    /** 默认外挂字幕地址（srt/ass/vtt）：同一部剧常常一集一个地址，播放页可当场改。 */
    fun subtitleUrl(context: Context): String = sp(context).getString(KEY_SUBTITLE, "").orEmpty()

    fun saveSubtitleUrl(context: Context, value: String) {
        sp(context).edit().putString(KEY_SUBTITLE, value.trim()).apply()
    }

    /** 直播源（m3u / txt）：电视端一半时间看直播，影视仓也有这一页。 */
    fun liveUrl(context: Context): String = sp(context).getString(KEY_LIVE, "").orEmpty()

    fun saveLiveUrl(context: Context, value: String) {
        sp(context).edit().putString(KEY_LIVE, value.trim()).apply()
    }

    /** 搜索历史：电视上打字太难，能点回来的词比什么都值钱。最多留 12 条，新的排前面。 */
    fun searchHistory(context: Context): List<String> {
        val raw = sp(context).getString(KEY_SEARCH_HIST, "[]").orEmpty()
        val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val q = arr.optString(i).trim()
            if (q.isNotEmpty()) out += q
        }
        return out
    }

    fun addSearchHistory(context: Context, keyword: String): List<String> {
        val q = keyword.trim()
        if (q.isEmpty()) return searchHistory(context)
        val next = (listOf(q) + searchHistory(context).filterNot { it.equals(q, ignoreCase = true) })
            .take(12)
        val arr = org.json.JSONArray()
        next.forEach { arr.put(it) }
        sp(context).edit().putString(KEY_SEARCH_HIST, arr.toString()).apply()
        return next
    }

    fun clearSearchHistory(context: Context) {
        sp(context).edit().putString(KEY_SEARCH_HIST, "[]").apply()
    }

    /** 起播失败自动降级（重试 → 换线路 → 换源）：默认开，老源不稳时它是唯一的兜底。 */
    fun autoFallback(context: Context): Boolean = sp(context).getBoolean(KEY_AUTO_FALLBACK, true)

    fun saveAutoFallback(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_AUTO_FALLBACK, value).apply()
    }

    /** 节目表（XMLTV / epg.xml）：很多直播源都配套一个，填了就能显示「正在播」。 */
    fun epgUrl(context: Context): String = sp(context).getString(KEY_EPG, "").orEmpty()

    fun saveEpgUrl(context: Context, value: String) {
        sp(context).edit().putString(KEY_EPG, value.trim()).apply()
    }

    /** 收藏的直播频道（存地址，频道改名也不丢）。 */
    fun liveFavorites(context: Context): Set<String> {
        val parsed = runCatching { org.json.JSONArray(sp(context).getString(KEY_LIVE_FAV, "[]")) }.getOrNull()
            ?: return emptySet()
        val out = mutableSetOf<String>()
        for (i in 0 until parsed.length()) {
            val url = parsed.optString(i).trim()
            if (url.isNotEmpty()) out += url
        }
        return out
    }

    fun saveLiveFavorites(context: Context, urls: Set<String>) {
        val arr = org.json.JSONArray()
        urls.forEach { arr.put(it) }
        sp(context).edit().putString(KEY_LIVE_FAV, arr.toString()).apply()
    }

    /** WebDAV 服务器（含协议头和端口），账号密码走 Basic Auth。 */
    fun webdavUrl(context: Context): String = sp(context).getString(KEY_WEBDAV, "").orEmpty()

    fun webdavUser(context: Context): String = sp(context).getString(KEY_WEBDAV_USER, "").orEmpty()

    fun webdavPass(context: Context): String = sp(context).getString(KEY_WEBDAV_PASS, "").orEmpty()

    fun saveWebdav(context: Context, url: String, user: String, pass: String) {
        sp(context).edit()
            .putString(KEY_WEBDAV, url.trim())
            .putString(KEY_WEBDAV_USER, user.trim())
            .putString(KEY_WEBDAV_PASS, pass).apply()
    }

    /** AList 的 API token：有它才能列私有目录（公开目录不需要）。 */
    fun alistToken(context: Context): String = sp(context).getString(KEY_ALIST_TOKEN, "").orEmpty()

    fun saveAlistToken(context: Context, value: String) {
        sp(context).edit().putString(KEY_ALIST_TOKEN, value.trim()).apply()
    }

    /** 观看历史保留多少条：老电视存太多会拖慢进入「收藏 · 历史」页，所以做成可调。 */
    fun historyLimit(context: Context): Int = sp(context).getInt(KEY_HIST_LIMIT, 100).coerceIn(10, 1000)

    fun saveHistoryLimit(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_HIST_LIMIT, value.coerceIn(10, 1000)).apply()
    }
}
