package com.cinewall.tv.data

import android.content.Context

/** 只有两个地址要持久化，用 SharedPreferences 足够，不必上 DataStore。 */
object Store {
    private const val FILE = "cinewall"
    private const val KEY_CONFIG = "config_url"
    private const val KEY_SERVER = "server_url"
    private const val KEY_COMPACT = "force_compact"
    private const val KEY_FILM_ONLY = "film_only"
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
    private const val KEY_SKIP_INTRO = "skip_intro_sec"
    private const val KEY_SKIP_OUTRO = "skip_outro_sec"
    private const val KEY_LAST_LINE = "last_line_name"
    private const val KEY_PROFILES = "config_profiles"
    private const val KEY_AUTO_UPDATE = "auto_update_check"
    private const val KEY_IMAGE_SIZE = "image_size"
    private const val KEY_INCOGNITO = "incognito"
    private const val KEY_WALL_FLAT = "wall_flat"
    private const val KEY_WALLPAPER = "wallpaper_url"
    private const val KEY_ENGINE = "player_engine"
    private const val KEY_UA = "player_user_agent"
    private const val KEY_BG_PLAY = "background_play"
    private const val KEY_BUFFER = "buffer_scale"
    private const val KEY_PLAY_SPEED = "play_speed"
    private const val KEY_PLAY_SCALE = "play_scale"
    private const val KEY_GESTURE_TIP = "gesture_tip_shown"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_AD_SKIP = "smart_ad_skip"
    private const val KEY_DOH = "doh_enabled"
    private const val KEY_BUILTIN_PARSE = "builtin_parse"
    private const val KEY_CONFIG_HIST = "config_history"
    private const val KEY_DISABLED_SITES = "disabled_sites"
    // 弹幕（对齐影视仓/FongMi 的「弹幕」开关与密度）
    private const val KEY_DANMAKU_ON = "danmaku_on"
    private const val KEY_DANMAKU_API = "danmaku_api"
    private const val KEY_DANMAKU_ALPHA = "danmaku_alpha"
    private const val KEY_DANMAKU_SCALE = "danmaku_scale"
    private const val KEY_DANMAKU_SPEED = "danmaku_speed"
    private const val KEY_DANMAKU_LANES = "danmaku_lanes"
    private const val KEY_DANMAKU_FILE = "danmaku_file"
    // 字幕翻译（外挂字幕一键中译）
    private const val KEY_SUB_TRANS_LANG = "subtitle_translate_lang"

    /** 解析接口健康记录：`name|时间戳;name|时间戳`，只记最近一次「无结果」，成功一次就删掉。 */
    private const val KEY_PARSE_BAD = "parse_bad"

    /** 直播频道健康记录：上次播不动的 m3u8 地址，播放成功一次就删掉。 */
    private const val KEY_LIVE_BAD = "live_bad"

    /**
     * 上次拉到的直播源原文（m3u/txt）。
     * 存盘的理由：直播列表每次都要现拉，网一抖或列表站超时，进直播页就是「未加载」，
     * 用户得自己点「重新加载」才看到频道。存下来就能开页即出，再后台刷新。
     */
    private const val KEY_LIVE_CACHE = "live_cache"

    /**
     * 各站点自带的 filters（分类页「地区/年份/类型」那排）。
     * 存盘的理由：它随影视墙刷新一起下发，冷启动到刷新完的这 20 多秒里，
     * 先进「分类」的用户看到的是一排空白——等于这功能没做。
     */
    private const val KEY_SITE_FILTERS = "site_filters"

    private fun sp(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun configUrl(context: Context): String = sp(context).getString(KEY_CONFIG, "").orEmpty()

    fun saveConfigUrl(context: Context, url: String) {
        sp(context).edit().putString(KEY_CONFIG, url).apply()
    }

    /**
     * 落盘的墙「属于哪个资源接口」。换接口后旧墙必须作废，
     * 否则冷启动会拿上一个源的片冒充新源，用户看到的就是「换了地址没变化」。
     */
    fun wallConfig(context: Context): String =
        sp(context).getString("wall_config", "").orEmpty()

    fun saveWallConfig(context: Context, url: String) {
        sp(context).edit().putString("wall_config", url).apply()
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

    /**
     * 首页只摆影视：默认开。
     * 关掉之后音乐/MV/有声书/教程类条目也会上墙（饭太硬那类大合集接口的原始面貌）。
     */
    fun filmOnly(context: Context): Boolean = sp(context).getBoolean(KEY_FILM_ONLY, true)

    fun saveFilmOnly(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_FILM_ONLY, value).apply()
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

    /** 上次成功拉到的直播源原文；换直播源时清空，免得把 A 站的频道当成 B 站的。 */
    fun liveCache(context: Context): String = sp(context).getString(KEY_LIVE_CACHE, "").orEmpty()

    fun saveLiveCache(context: Context, text: String) {
        runCatching {
            // 列表一般 100~300KB，留 400K 上限，超了就说明不是正常 m3u
            if (text.length in 1..400_000) sp(context).edit().putString(KEY_LIVE_CACHE, text).apply()
            else sp(context).edit().remove(KEY_LIVE_CACHE).apply()
        }
    }

    fun clearLiveCache(context: Context) {
        runCatching { sp(context).edit().remove(KEY_LIVE_CACHE).apply() }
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

    // ------------------------------------------------------------ 播放：跳过片头片尾

    /** 片头跳过秒数：0 = 不跳。只在「从 0 起播」时生效，续播的进度不会被它推走。 */
    fun skipIntroSec(context: Context): Int = sp(context).getInt(KEY_SKIP_INTRO, 0).coerceIn(0, 600)

    fun saveSkipIntroSec(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_SKIP_INTRO, value.coerceIn(0, 600)).apply()
    }

    /** 片尾提前多少秒算「这集看完了」，自动进下一集。0 = 不跳。 */
    fun skipOutroSec(context: Context): Int = sp(context).getInt(KEY_SKIP_OUTRO, 0).coerceIn(0, 300)

    fun saveSkipOutroSec(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_SKIP_OUTRO, value.coerceIn(0, 300)).apply()
    }

    // ------------------------------------------------------------ 播放偏好（跨集/跨片都记住）

    /**
     * 上次选的倍速。切集、退出去再进来、换一部片都沿用——
     * 用户把 1.25× 调出来一般是"我就看这个速度"，每次回到 1× 等于每次都要重设一遍。
     */
    fun playSpeed(context: Context): Float =
        sp(context).getFloat(KEY_PLAY_SPEED, 1f).let { if (it in 0.25f..4f) it else 1f }

    fun savePlaySpeed(context: Context, value: Float) {
        sp(context).edit().putFloat(KEY_PLAY_SPEED, value.coerceIn(0.25f, 4f)).apply()
    }

    /** 画面比例：0 适应 / 1 填充 / 2 拉伸。 */
    fun playScale(context: Context): Int = sp(context).getInt(KEY_PLAY_SCALE, 0).coerceIn(0, 2)

    fun savePlayScale(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_PLAY_SCALE, value.coerceIn(0, 2)).apply()
    }

    /** 播放手势的首次引导只弹一次。 */
    fun gestureTipShown(context: Context): Boolean = sp(context).getBoolean(KEY_GESTURE_TIP, false)

    fun resetGestureTip(context: Context) {
        sp(context).edit().putBoolean(KEY_GESTURE_TIP, false).apply()
    }

    fun markGestureTipShown(context: Context) {
        sp(context).edit().putBoolean(KEY_GESTURE_TIP, true).apply()
    }

    /** 主题：0 跟随系统 / 1 深色 / 2 浅色。 */
    fun themeMode(context: Context): Int = sp(context).getInt(KEY_THEME, 0).coerceIn(0, 2)

    fun saveThemeMode(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_THEME, value.coerceIn(0, 2)).apply()
    }

    // ------------------------------------------------------------ 记住上次用的线路

    /** 上一次实际播放的线路名（如 `ffm3u8`）。同一部片再进来，默认就落在这条线上。 */
    fun lastLineName(context: Context): String = sp(context).getString(KEY_LAST_LINE, "").orEmpty()

    fun saveLastLineName(context: Context, name: String) {
        sp(context).edit().putString(KEY_LAST_LINE, name.trim()).apply()
    }

    // ------------------------------------------------------------ 常用资源接口（多套一键切换）

    fun profiles(context: Context): List<ConfigProfile> {
        val raw = sp(context).getString(KEY_PROFILES, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<ConfigProfile>()
        runCatching {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url").trim()
                if (url.isEmpty()) continue
                out += ConfigProfile(o.optString("name").trim().ifBlank { url }, url)
            }
        }
        return out
    }

    fun saveProfiles(context: Context, list: List<ConfigProfile>) {
        val arr = org.json.JSONArray()
        list.forEach { p ->
            arr.put(org.json.JSONObject().put("name", p.name).put("url", p.url))
        }
        sp(context).edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    // ------------------------------------------------------------ 更新检查

    /** 启动时是否静默查一次新版本（查到只在设置页提示，不打扰用户）。 */
    fun autoUpdateCheck(context: Context): Boolean = sp(context).getBoolean(KEY_AUTO_UPDATE, true)

    fun saveAutoUpdateCheck(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_AUTO_UPDATE, value).apply()
    }

    // —— 以下对齐 FongMi/影视仓 的设置项（图片尺寸、无痕、壁纸、播放引擎…） ——

    /** 海报尺寸档：0 小 / 1 中 / 2 大。 */
    fun imageSize(context: Context): Int = sp(context).getInt(KEY_IMAGE_SIZE, 1)

    fun saveImageSize(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_IMAGE_SIZE, value.coerceIn(0, 2)).apply()
    }

    /** 无痕模式：开着就不写观看历史，退出即走。 */
    fun incognito(context: Context): Boolean = sp(context).getBoolean(KEY_INCOGNITO, false)

    fun saveIncognito(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_INCOGNITO, value).apply()
    }

    /** 首页是否用「一片连排」的聚合网格（影视仓样式）；关掉回到按站点分行。 */
    fun wallFlat(context: Context): Boolean = sp(context).getBoolean(KEY_WALL_FLAT, true)

    fun saveWallFlat(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_WALL_FLAT, value).apply()
    }

    /** 壁纸源：和 FongMi 一样可填一个图片/接口地址当首页背景，留空就是纯黑。 */
    fun wallpaperUrl(context: Context): String = sp(context).getString(KEY_WALLPAPER, "").orEmpty()

    fun saveWallpaperUrl(context: Context, value: String) {
        sp(context).edit().putString(KEY_WALLPAPER, value.trim()).apply()
    }

    /** 播放引擎：0 = 系统 EXO（默认），1 = 内置 IJK 软解。 */
    fun playerEngine(context: Context): Int = sp(context).getInt(KEY_ENGINE, 0)

    fun savePlayerEngine(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_ENGINE, value.coerceIn(0, 1)).apply()
    }

    /** 播放器 User-Agent：部分源会按 UA 拦流，留空走内置浏览器 UA。 */
    fun playerUserAgent(context: Context): String = sp(context).getString(KEY_UA, "").orEmpty()

    fun savePlayerUserAgent(context: Context, value: String) {
        sp(context).edit().putString(KEY_UA, value.trim()).apply()
    }

    /** 后台播放：退到桌面继续出声。 */
    fun backgroundPlay(context: Context): Boolean = sp(context).getBoolean(KEY_BG_PLAY, true)
    fun saveBackgroundPlay(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_BG_PLAY, value).apply()
    }

    /** 缓冲时间倍率：1 / 2 / 3 倍（越大越抗卡，起播越慢）。 */
    fun bufferScale(context: Context): Int = sp(context).getInt(KEY_BUFFER, 1)

    fun saveBufferScale(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_BUFFER, value.coerceIn(1, 3)).apply()
    }

    /** 智能去广：解析线路里带「广告/推广」标记的地址自动跳过。 */
    fun smartAdSkip(context: Context): Boolean = sp(context).getBoolean(KEY_AD_SKIP, true)

    fun saveSmartAdSkip(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_AD_SKIP, value).apply()
    }

    /** DoH：开启后 DNS 走加密解析（防投毒 / 绕过部分劫持）。 */
    fun dohEnabled(context: Context): Boolean = sp(context).getBoolean(KEY_DOH, false)

    fun saveDohEnabled(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_DOH, value).apply()
    }

    /**
     * 内置兜底解析：配置里那几条 `parses` 全部无结果时（饭太硬这类配置很常见，
     * 公共解析站经常整批挂掉），再拿一批内置的通用解析接口并发试一次。
     * 默认开 —— 它只在「配置的解析全失败」之后才跑，不影响正常起播速度。
     */
    fun builtinParse(context: Context): Boolean = sp(context).getBoolean(KEY_BUILTIN_PARSE, true)

    fun saveBuiltinParse(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_BUILTIN_PARSE, value).apply()
    }

    /** 资源接口历史：FongMi 地址行上那个「🕘」按钮，点开就是这些。 */
    fun configHistory(context: Context): List<String> {
        val raw = sp(context).getString(KEY_CONFIG_HIST, "[]").orEmpty()
        val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }

    fun pushConfigHistory(context: Context, url: String) {
        val u = url.trim()
        if (u.isEmpty()) return
        val next = (listOf(u) + configHistory(context).filter { it != u }).take(8)
        val arr = org.json.JSONArray().apply { next.forEach { put(it) } }
        sp(context).edit().putString(KEY_CONFIG_HIST, arr.toString()).apply()
    }

    fun clearConfigHistory(context: Context) {
        sp(context).edit().remove(KEY_CONFIG_HIST).apply()
    }

    /** 被用户停用的站点：饭太硬 99 个 spider 里有不少是重复站/慢站，全开只会拖慢出墙。 */
    fun disabledSites(context: Context): Set<String> =
        sp(context).getStringSet(KEY_DISABLED_SITES, emptySet())?.toSet() ?: emptySet()

    fun saveDisabledSites(context: Context, value: Set<String>) {
        sp(context).edit().putStringSet(KEY_DISABLED_SITES, value).apply()
    }

    /**
     * 站点健康度：上一次这站在墙上出了几部片。
     *
     * 为什么需要：饭太硬那种 99 个 spider 的仓库，App 每轮只跑前 24 个（跑全量会拖死电视），
     * 而这 24 个是按配置文件顺序取的 —— 前 24 个里可能一半是死站/重复站，
     * 结果就是「300 个源但墙上一两百部」。记下每站上次出片数之后，
     * 下一轮先把能出片的站排进名额，死站自然沉底：同一份配置能出的片更多、首屏也更快。
     *
     * 0 = 上次没出片；-1 表示从没跑过（排在「出过片」的后面，但比 0 靠前）。
     */
    fun siteScore(context: Context, key: String): Int = sp(context).getInt("site_ok_$key", -1)

    fun saveSiteScore(context: Context, key: String, count: Int) {
        sp(context).edit().putInt("site_ok_$key", count).apply()
    }

    /** 上一次这站为什么没出片（"超时" / "HTTP 403" / "DNS 解析失败" / "分类为空"）。 */
    fun siteError(context: Context, key: String): String = sp(context).getString("site_err_$key", "").orEmpty()

    fun saveSiteError(context: Context, key: String, reason: String) {
        sp(context).edit().putString("site_err_$key", reason.take(80)).apply()
    }

    /** 上一次这站给出的条目里，带海报的比例（0..100）。 */
    fun sitePicRate(context: Context, key: String): Int = sp(context).getInt("site_pic_$key", -1)

    fun saveSitePicRate(context: Context, key: String, rate: Int) {
        sp(context).edit().putInt("site_pic_$key", rate.coerceIn(0, 100)).apply()
    }

    /**
     * 站点整体打分，三个因素一起算：
     *  - 出片数（主角，片多才有墙上内容）；
     *  - **带图率**：只按片数排会让"一次吐 30 部但整页没封面"的站挤掉带图的老站，
     *    真机现象是「刷新后冒出一排首字占位」。带图率 0 的站权重砍到四成，图率满的站全额；
     *  - 耗时：极慢的站每 30 秒扣 1 分，别为它拖住首屏。
     */
    fun siteRank(context: Context, key: String): Double {
        val score = siteScore(context, key)
        if (score <= 0) return score.toDouble()
        val rate = sitePicRate(context, key).let { if (it < 0) 60 else it } / 100.0
        val ms = sp(context).getInt("site_ms_$key", 0)
        return score * (0.4 + 0.6 * rate) - ms / 30_000.0
    }

    fun saveSiteMs(context: Context, key: String, ms: Long) {
        sp(context).edit().putInt("site_ms_$key", ms.toInt()).apply()
    }

    // —— 弹幕与字幕翻译（对齐影视仓/FongMi 的播放设置） ——

    /** 弹幕总开关（默认开）。 */
    fun danmakuOn(context: Context): Boolean = sp(context).getBoolean(KEY_DANMAKU_ON, true)

    fun saveDanmakuOn(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_DANMAKU_ON, value).apply()
    }

    /** 自定义弹幕接口（`{name}`/`{ep}` 占位）；留空 = 内置弹弹Play。 */
    fun danmakuApi(context: Context): String = sp(context).getString(KEY_DANMAKU_API, "").orEmpty()

    fun saveDanmakuApi(context: Context, value: String) {
        sp(context).edit().putString(KEY_DANMAKU_API, value.trim()).apply()
    }

    fun danmakuAlpha(context: Context): Float = sp(context).getFloat(KEY_DANMAKU_ALPHA, 0.85f)

    fun saveDanmakuAlpha(context: Context, value: Float) {
        sp(context).edit().putFloat(KEY_DANMAKU_ALPHA, value.coerceIn(0.2f, 1f)).apply()
    }

    fun danmakuScale(context: Context): Float = sp(context).getFloat(KEY_DANMAKU_SCALE, 1f)

    fun saveDanmakuScale(context: Context, value: Float) {
        sp(context).edit().putFloat(KEY_DANMAKU_SCALE, value.coerceIn(0.7f, 2f)).apply()
    }

    /** 一条弹幕从右走到左要几秒：越小越快、越密。 */
    fun danmakuSpeed(context: Context): Float = sp(context).getFloat(KEY_DANMAKU_SPEED, 9f)

    fun saveDanmakuSpeed(context: Context, value: Float) {
        sp(context).edit().putFloat(KEY_DANMAKU_SPEED, value.coerceIn(5f, 16f)).apply()
    }

    /** 外挂弹幕文件（B 站 XML / 弹弹Play JSON 地址）：留空就用上面的接口。 */
    fun danmakuFile(context: Context): String = sp(context).getString(KEY_DANMAKU_FILE, "").orEmpty()

    fun saveDanmakuFile(context: Context, value: String) {
        sp(context).edit().putString(KEY_DANMAKU_FILE, value.trim()).apply()
    }

    fun danmakuLanes(context: Context): Int = sp(context).getInt(KEY_DANMAKU_LANES, 6)

    fun saveDanmakuLanes(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_DANMAKU_LANES, value.coerceIn(2, 12)).apply()
    }

    /** 字幕翻译目标语言：zh-CN / zh-TW / en / ja。 */
    fun subtitleTranslateLang(context: Context): String =
        sp(context).getString(KEY_SUB_TRANS_LANG, "zh-CN").orEmpty().ifBlank { "zh-CN" }

    fun saveSubtitleTranslateLang(context: Context, value: String) {
        sp(context).edit().putString(KEY_SUB_TRANS_LANG, value.trim()).apply()
    }

    // ---------------------------------------------------------------- 解析接口 / 直播频道健康记录

    /**
     * 哪些解析接口是「刚测过、无结果」的。
     *
     * 为什么要记：饭太硬自带那 4 条公共解析会整批挂掉（实测王/二/小/帅全无结果），
     * 不记的话每次起播都要把这 4 条再并发跑一遍、干等 9 秒才轮到内置兜底。
     * 记下来之后，已知挂掉的直接跳过，起播立刻走到下一步。
     */
    fun parseBadMap(context: Context): Map<String, Long> {
        val raw = sp(context).getString(KEY_PARSE_BAD, "").orEmpty()
        if (raw.isBlank()) return emptyMap()
        val out = mutableMapOf<String, Long>()
        raw.split(';').forEach { piece ->
            val cut = piece.lastIndexOf('|')
            if (cut <= 0) return@forEach
            val name = piece.substring(0, cut).trim()
            val ts = piece.substring(cut + 1).trim().toLongOrNull() ?: return@forEach
            if (name.isNotEmpty()) out[name] = ts
        }
        return out
    }

    fun markParseBad(context: Context, name: String) {
        val map = parseBadMap(context).toMutableMap()
        map[name] = System.currentTimeMillis()
        val text = map.entries.joinToString(";") { "${it.key}|${it.value}" }
        sp(context).edit().putString(KEY_PARSE_BAD, text).apply()
    }

    fun markParseOk(context: Context, name: String) {
        val map = parseBadMap(context)
        if (!map.containsKey(name)) return
        val text = (map - name).entries.joinToString(";") { "${it.key}|${it.value}" }
        sp(context).edit().putString(KEY_PARSE_BAD, text).apply()
    }

    /** 上次播不动的直播频道（按地址记）：下次进直播页把它们排到最后并标「上次不通」。 */
    /** 站点 filters：一行一条 `key|{"1":[…]}`，key 是站点 key，后面是原样 JSON。 */
    fun siteFilters(context: Context): Map<String, String> {
        val raw = sp(context).getString(KEY_SITE_FILTERS, "").orEmpty()
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.split('\n').forEach { line ->
            val cut = line.indexOf('|')
            if (cut <= 0 || cut >= line.length - 1) return@forEach
            out[line.substring(0, cut).trim()] = line.substring(cut + 1)
        }
        return out
    }

    fun saveSiteFilters(context: Context, filters: Map<String, String>) {
        // 只留真正有内容的，且给个上限：换接口后旧站的 filters 别无限堆着
        val text = filters.entries
            .filter { it.key.isNotBlank() && it.value.isNotBlank() }
            .takeLast(200)
            .joinToString("\n") { "${it.key}|${it.value}" }
        sp(context).edit().putString(KEY_SITE_FILTERS, text).apply()
    }

    fun liveBad(context: Context): Set<String> {
        val raw = sp(context).getString(KEY_LIVE_BAD, "").orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun markLiveBad(context: Context, url: String) {
        val next = (liveBad(context).toList() + url).takeLast(300)
        sp(context).edit().putString(KEY_LIVE_BAD, next.joinToString("\n")).apply()
    }

    fun markLiveGood(context: Context, url: String) {
        val cur = liveBad(context)
        if (url !in cur) return
        sp(context).edit().putString(KEY_LIVE_BAD, (cur - url).joinToString("\n")).apply()
    }

    fun clearLiveBad(context: Context) {
        sp(context).edit().putString(KEY_LIVE_BAD, "").apply()
    }
}

/** 一套资源接口（饭太硬、自建、朋友分享的仓库地址…），设置页可一键切换。 */
data class ConfigProfile(val name: String, val url: String)
