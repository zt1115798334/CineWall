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

    /** 观看历史保留多少条：老电视存太多会拖慢进入「收藏 · 历史」页，所以做成可调。 */
    fun historyLimit(context: Context): Int = sp(context).getInt(KEY_HIST_LIMIT, 100).coerceIn(10, 1000)

    fun saveHistoryLimit(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_HIST_LIMIT, value.coerceIn(10, 1000)).apply()
    }
}
