package com.cinewall.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 网盘分享链接直解。
 *
 * 采集源的「4K 原画」线路十有八九不是流地址，而是**网盘分享页**：
 * `https://pan.quark.cn/s/xxxx`、`https://pan.baidu.com/s/xxxx?pwd=abcd`、
 * `https://www.alipan.com/s/xxxx`。影视仓/TVBox 能播这类线路，靠的是两件事：
 *   1. 配置里的 `parses`（JSON 解析接口）——通用兜底，[Resolver] 负责；
 *   2. App 自己认识网盘，直接问网盘要直链——这个类负责。
 *
 * 现实约束（写清楚，免得再被当成 bug 排查一遍）：
 *  - **阿里云盘**分享可以匿名拿播放地址（转码 m3u8），不需要账号，这条路是真的能播；
 *  - **夸克 / 百度**列目录还能匿名，但「拿下载直链」必须带登录 Cookie，
 *    所以设置里留了 Cookie 输入框，没填就明确告诉用户要填什么，而不是黑屏。
 */
object Netdisk {

    enum class Kind(val label: String) {
        ALI("阿里云盘"),
        QUARK("夸克网盘"),
        BAIDU("百度网盘"),
        UC("UC网盘"),
        OTHER("网盘")
    }

    sealed interface Outcome {
        /** 不是网盘链接，交给后面的解析路径。 */
        data object NotNetdisk : Outcome

        data class Ok(val url: String, val kind: Kind, val note: String) : Outcome

        /** 认识这个网盘，但缺凭证：给用户一句能照着做的话。 */
        data class NeedLogin(val kind: Kind, val hint: String) : Outcome

        data class Failed(val kind: Kind, val reason: String) : Outcome
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Safari/537.36"

    private val VIDEO_EXT = listOf(".mp4", ".mkv", ".ts", ".mov", ".m4v", ".avi", ".flv", ".webm")

    fun kindOf(url: String): Kind? {
        val host = url.substringAfter("://", "").substringBefore('/').lowercase()
        return when {
            host.endsWith("alipan.com") || host.endsWith("aliyundrive.com") -> Kind.ALI
            host.endsWith("quark.cn") -> Kind.QUARK
            host.endsWith("baidu.com") -> Kind.BAIDU
            host.endsWith("uc.cn") -> Kind.UC
            host.endsWith("115.com") || host.endsWith("123pan.com") || host.endsWith("lanzou") ||
                host.endsWith("pikpak.me") || host.endsWith("xunlei.com") -> Kind.OTHER
            else -> null
        }
    }

    suspend fun resolve(url: String, context: Context?): Outcome = withContext(Dispatchers.IO) {
        when (kindOf(url)) {
            null -> Outcome.NotNetdisk
            Kind.ALI -> resolveAli(url)
            Kind.QUARK, Kind.UC -> resolveQuark(url, context)
            Kind.BAIDU -> resolveBaidu(url, context)
            Kind.OTHER -> Outcome.Failed(
                kindOf(url) ?: Kind.OTHER,
                "这类网盘的分享链接 App 里没有内置解析（需要登录 + 客户端协议），换别的线路或配解析接口"
            )
        }
    }

    // ------------------------------------------------------------------ 阿里云盘

    /**
     * 阿里云盘的分享**可以匿名**拿到播放地址：先用 `share_link/get_share_token` 换一个
     * 分享令牌（不需要账号），再列文件，最后 `get_video_preview_play_info` 拿转码 m3u8。
     * 这条链路是 App 内唯一不需要任何 Cookie 就能播网盘的路子。
     */
    private fun resolveAli(url: String): Outcome {
        val shareId = Regex("""/(?:s|drive)/file/([A-Za-z0-9]+)""").find(url)?.groupValues?.get(1)
            ?: Regex("""/s/([A-Za-z0-9]+)""").find(url)?.groupValues?.get(1)
            ?: return Outcome.Failed(Kind.ALI, "链接里找不到分享 id")
        val pwd = Regex("""[?&]pwd=([A-Za-z0-9]{4})""").find(url)?.groupValues?.get(1).orEmpty()

        val tokenJson = postJson(
            "https://api.alipan.com/adrive/v3/share_link/get_share_token",
            JSONObject().put("share_id", shareId).put("share_pwd", pwd).toString(),
            aliHeaders()
        ) ?: return Outcome.Failed(Kind.ALI, "换取分享令牌失败（接口无响应）")
        val shareToken = tokenJson.optString("access_token")
        if (shareToken.isBlank()) {
            val msg = tokenJson.optString("message").ifBlank { "分享失效或需要提取码" }
            return Outcome.Failed(Kind.ALI, msg)
        }

        val listJson = postJson(
            "https://api.alipan.com/adrive/v2/share_link/list",
            JSONObject()
                .put("share_id", shareId)
                .put("parent_file_id", "root")
                .put("limit", 100)
                .put("order_by", "name")
                .put("order_direction", "ASC")
                .put("share_token", shareToken)
                .toString(),
            aliHeaders()
        ) ?: return Outcome.Failed(Kind.ALI, "列分享目录失败")

        val items = listJson.optJSONArray("items") ?: return Outcome.Failed(Kind.ALI, "分享目录为空")
        var picked: JSONObject? = null
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val name = o.optString("name").lowercase()
            if (VIDEO_EXT.any { name.endsWith(it) }) {
                picked = o
                break
            }
        }
        val file = picked ?: return Outcome.Failed(Kind.ALI, "这个分享里没有视频文件")
        val fileId = file.optString("file_id")
        val driveId = file.optString("drive_id")

        val playJson = postJson(
            "https://api.alipan.com/adrive/v2/file/get_video_preview_play_info",
            JSONObject()
                .put("drive_id", driveId)
                .put("file_id", fileId)
                .put("category", "live_transcoding")
                .put("template_id", "")
                .put("url_expire_sec", 14400)
                .put("share_token", shareToken)
                .toString(),
            aliHeaders()
        ) ?: return Outcome.Failed(Kind.ALI, "取播放地址失败")

        val tasks = playJson.optJSONObject("video_preview_play_info")
            ?.optJSONArray("live_transcoding_task_list")
            ?: return Outcome.Failed(Kind.ALI, "没有转码可播流（可能是小众格式）")
        // 先挑高清，再退到任何一个已就绪的模板
        var best: String? = null
        for (i in 0 until tasks.length()) {
            val t = tasks.optJSONObject(i) ?: continue
            val u = t.optString("url")
            if (u.isBlank()) continue
            if (t.optString("template_id").contains("FHD") || t.optString("template_id") == "HD") {
                best = u
                break
            }
            if (best == null) best = u
        }
        val playUrl = best ?: return Outcome.Failed(Kind.ALI, "转码任务还没就绪")
        return Outcome.Ok(playUrl, Kind.ALI, "阿里云盘转码流 · ${file.optString("name")}")
    }

    private fun aliHeaders() = mapOf(
        "Content-Type" to "application/json",
        "Accept" to "application/json",
        "Origin" to "https://www.alipan.com",
        "Referer" to "https://www.alipan.com/",
        "User-Agent" to UA
    )

    // ------------------------------------------------------------------ 夸克 / UC

    /**
     * 夸克分享页：`token` + `detail` 两个接口**匿名**就能列出文件，
     * 但最后一步 `file/download` 必须带登录 Cookie（`__puus`）。所以这里分两支：
     * 没 Cookie 就把文件名、数量取出来告诉用户「需要填夸克 Cookie」——比黑屏有用得多。
     */
    private fun resolveQuark(url: String, context: Context?): Outcome {
        val kind = if (url.contains("uc.cn")) Kind.UC else Kind.QUARK
        val host = if (kind == Kind.UC) "https://drive-uc.quark.cn" else "https://drive-pc.quark.cn"
        val pwdId = Regex("""/s/([A-Za-z0-9]+)""").find(url)?.groupValues?.get(1)
            ?: return Outcome.Failed(kind, "链接里找不到分享 id")
        val passcode = Regex("""[?&]pwd=([A-Za-z0-9]{4})""").find(url)?.groupValues?.get(1).orEmpty()
            .ifBlank { Regex("""[?&]passcode=([A-Za-z0-9]{4})""").find(url)?.groupValues?.get(1).orEmpty() }

        val tokenJson = postJson(
            "$host/1/clouddrive/share/sharepage/token?pr=ucpro&fr=pc&uc_param_str=",
            JSONObject().put("pwd_id", pwdId).put("passcode", passcode).toString(),
            quarkHeaders()
        ) ?: return Outcome.Failed(kind, "换取分享令牌失败")
        val stoken = tokenJson.optJSONObject("data")?.optString("stoken").orEmpty()
        if (stoken.isBlank()) {
            return Outcome.Failed(
                kind,
                tokenJson.optString("message").ifBlank { "分享失效或需要提取码" }
            )
        }

        val detail = getText(
            "$host/1/clouddrive/share/sharepage/detail?pr=ucpro&fr=pc&pwd_id=$pwdId" +
                "&stoken=${URLEncoder.encode(stoken, "UTF-8")}&pdir_fid=0&force=0&_page=1&_size=200",
            quarkHeaders()
        )
        val list = runCatching {
            JSONObject(detail).optJSONObject("data")?.optJSONArray("list")
        }.getOrNull()
        val videos = mutableListOf<Triple<String, String, Long>>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val name = o.optString("file_name")
                if (o.optBoolean("dir")) continue
                if (VIDEO_EXT.any { name.lowercase().endsWith(it) }) {
                    videos += Triple(o.optString("fid"), name, o.optLong("size"))
                }
            }
        }
        val summary = if (videos.isEmpty()) "没列出视频文件" else
            "${videos.size} 个视频 · 首个 ${videos.first().second}"

        val cookie = context?.let { Store.quarkCookie(it) }.orEmpty()
        if (cookie.isBlank()) {
            return Outcome.NeedLogin(
                kind,
                "$summary。夸克要登录 Cookie 才能取下载直链：设置页填一次「夸克 Cookie」（浏览器登录后复制 __puus/__uid）"
            )
        }
        val fid = videos.firstOrNull()?.first ?: return Outcome.Failed(kind, "$summary，没有可播文件")
        val dl = postJson(
            "$host/1/clouddrive/file/download?pr=ucpro&fr=pc",
            JSONObject().put("fids", org.json.JSONArray().put(fid)).toString(),
            quarkHeaders() + ("Cookie" to cookie)
        ) ?: return Outcome.Failed(kind, "取下载直链失败")
        val direct = dl.optJSONArray("data")?.optJSONObject(0)?.optString("download_url").orEmpty()
        return if (direct.isNotBlank()) {
            Outcome.Ok(direct, kind, "$summary · ${videos.first().second}")
        } else {
            Outcome.Failed(kind, "Cookie 可能已过期（${dl.optString("message").ifBlank { "无下载地址" }}）")
        }
    }

    private fun quarkHeaders() = mapOf(
        "Content-Type" to "application/json",
        "Accept" to "application/json, text/plain, */*",
        "Origin" to "https://pan.quark.cn",
        "Referer" to "https://pan.quark.cn/",
        "User-Agent" to UA
    )

    // ------------------------------------------------------------------ 百度网盘

    /**
     * 百度分享页：`/s/1xxxx` 加提取码。列目录、取 dlink 都要求 `BDUSS`，
     * 没有就直说 —— 这是百度自己的限制，不是 App 解析不出来。
     */
    private fun resolveBaidu(url: String, context: Context?): Outcome {
        val surl = Regex("""(?:/s/|surl=)([A-Za-z0-9_-]+)""").find(url)?.groupValues?.get(1)
            ?: return Outcome.Failed(Kind.BAIDU, "链接里找不到分享 id")
        val pwd = Regex("""[?&]pwd=([A-Za-z0-9]{4})""").find(url)?.groupValues?.get(1).orEmpty()
        val bduss = context?.let { Store.baiduBduss(it) }.orEmpty()
        if (bduss.isBlank()) {
            return Outcome.NeedLogin(
                Kind.BAIDU,
                "百度网盘分享（surl $surl${if (pwd.isBlank()) "" else "，提取码 $pwd"}）要 BDUSS 才能取直链：" +
                    "设置页填一次「百度 BDUSS」"
            )
        }
        // 有 BDUSS：先过验证页拿 shareid/uk，再取 dlink
        val init = getText(
            "https://pan.baidu.com/share/init?surl=$surl",
            mapOf("User-Agent" to UA, "Cookie" to "BDUSS=$bduss")
        )
        val verify = postForm(
            "https://pan.baidu.com/share/verify?surl=$surl&t=${System.currentTimeMillis()}&channel=chunlei&web=1&app_id=250528&clienttype=0",
            "pwd=$pwd&vcode=&vcode_str=",
            mapOf(
                "User-Agent" to UA,
                "Cookie" to "BDUSS=$bduss",
                "Referer" to "https://pan.baidu.com/share/init?surl=$surl"
            )
        )
        val errNo = runCatching { JSONObject(verify).optInt("errno", -1) }.getOrDefault(-1)
        val shareId = Regex(""""shareid":(\d+)""").find(init)?.groupValues?.get(1).orEmpty()
        val uk = Regex(""""share_uk":"?(\d+)""").find(init)?.groupValues?.get(1).orEmpty()
        if (errNo != 0 || shareId.isBlank()) {
            return Outcome.Failed(Kind.BAIDU, "提取码不对或分享已失效（errno=$errNo）")
        }
        val listUrl = "https://pan.baidu.com/share/list?uk=$uk&shareid=$shareId&order=other&desc=1" +
            "&showempty=0&web=1&page=1&num=100&dir=%2F&t=${System.currentTimeMillis()}&channel=chunlei&web=1&app_id=250528&clienttype=0"
        val listJson = getText(listUrl, mapOf("User-Agent" to UA, "Cookie" to "BDUSS=$bduss"))
        val fsId = Regex(""""fs_id":(\d+)""").find(listJson)?.groupValues?.get(1).orEmpty()
        if (fsId.isBlank()) return Outcome.Failed(Kind.BAIDU, "列出分享文件失败（BDUSS 可能失效）")
        val metaUrl = "https://pan.baidu.com/api/filemetas?target=%5B%22$fsId%22%5D&dlink=1" +
            "&web=1&channel=chunlei&app_id=250528&clienttype=0&t=${System.currentTimeMillis()}"
        val meta = getText(metaUrl, mapOf("User-Agent" to UA, "Cookie" to "BDUSS=$bduss"))
        val dlink = Regex(""""dlink":"(https:[^"]+)"""").find(meta)?.groupValues?.get(1)
            ?.replace("\\/", "/")
        return if (!dlink.isNullOrBlank()) {
            Outcome.Ok(dlink, Kind.BAIDU, "百度网盘直链")
        } else {
            Outcome.Failed(Kind.BAIDU, "没有拿到 dlink（BDUSS 可能失效）")
        }
    }

    // ------------------------------------------------------------------ HTTP 小工具

    private fun postJson(url: String, body: String, headers: Map<String, String>): JSONObject? = runCatching {
        val builder = Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (text.isBlank()) null else JSONObject(text)
        }
    }.getOrNull()

    private fun getText(url: String, headers: Map<String, String>): String = runCatching {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { it.body?.string().orEmpty() }
    }.getOrDefault("")

    private fun postForm(url: String, body: String, headers: Map<String, String>): String = runCatching {
        val builder = Request.Builder().url(url)
            .post(body.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { it.body?.string().orEmpty() }
    }.getOrDefault("")
}
