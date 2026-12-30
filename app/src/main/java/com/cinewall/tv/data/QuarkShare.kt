package com.cinewall.tv.data

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 「网盘指令」直解 —— 花卷 / 多多这一批 spider 的 4K 线路真正存的东西。
 *
 * 它们的 `vod_play_url` 不是 URL，是一段 base64：
 * ```
 * eyJhIjoicXVhcmsiLCJiIjoie1wiYVwiOlwiZmM5MzY2ZjEzODcwNDdiMGI0NGQ3NzYyYmQ4NWZlMWNcIi...  ```
 * 解出来是：
 * ```json
 * {"a":"quark",                                  // 网盘类型
 *  "b":"{\"a\":\"<fid>\",\"b\":\"<fid2>\",\"c\":\"<pwd_id>\",\"d\":\"<stoken>\",\"e\":\"07.mp4\"}",
 *  "c":"original","d":"[2.8GB]07.mp4【剧名/4K】"}
 * ```
 * 也就是说它给的是「网盘分享 id + 文件 fid」，要播必须自己走一遍夸克分享：
 * `token`（换 stoken）→ `save`（转存到自己网盘）→ `task`（等转存完成拿新 fid）→ `file/download`（取直链）。
 *
 * 全程要**登录态 Cookie**（`__puus`）；没有登录态夸克只会回 `31001 require login`。
 * 这就是为什么这类线路在影视仓里也必须先「网盘登录」——不是解析没写对。
 */
object QuarkShare {

    /** 一条网盘指令解出来的全部信息。 */
    data class Directive(
        val disk: String,     // quark / uc / aliyun ...
        val fid: String,      // 分享里的文件 id
        val pwdId: String,    // 分享 id
        val stoken: String,   // 分享令牌（可能已过期，会重新换）
        val name: String      // 剧集名，用来给用户看进度
    )

    enum class Outcome { NONE, OK, NEED_LOGIN, FAILED }

    data class Result(
        val outcome: Outcome,
        val url: String = "",
        val note: String = "",
        val header: Map<String, String> = emptyMap()
    ) {
        val ok: Boolean get() = outcome == Outcome.OK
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

    /**
     * 判断并解析一条指令。不是指令返回 null（普通 URL、m3u8 都会走到这里）。
     * 只认 base64 且解出来是 JSON 带 `a`/`b` 的形态，避免把普通地址误判。
     */
    fun parse(raw: String): Directive? {
        val s = raw.trim()
        if (s.length < 24) return null
        if (s.startsWith("http", ignoreCase = true)) return null
        val text = decode(s) ?: return null
        if (!text.trimStart().startsWith("{")) return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val disk = obj.optString("a")
        val inner = obj.optString("b")
        if (disk.isBlank() || inner.isBlank()) return null
        val b = runCatching { JSONObject(inner) }.getOrNull() ?: return null
        val fid = b.optString("a")
        val pwdId = b.optString("c")
        if (fid.isBlank() || pwdId.isBlank()) return null
        return Directive(
            disk = disk.lowercase(),
            fid = fid,
            pwdId = pwdId,
            stoken = b.optString("d"),
            name = b.optString("e").ifBlank { obj.optString("d") }
        )
    }

    private fun decode(s: String): String? {
        val cleaned = s.replace("\n", "").replace("\r", "").trim()
        // base64 / base64url 都试一遍，补齐 padding
        val variants = listOf(
            Base64.URL_SAFE or Base64.NO_WRAP,
            Base64.DEFAULT
        )
        for (flags in variants) {
            val padded = cleaned + "=".repeat((4 - cleaned.length % 4) % 4)
            val out = runCatching { String(Base64.decode(padded, flags), Charsets.UTF_8) }.getOrNull()
            if (out != null && out.trimStart().startsWith("{")) return out
        }
        return null
    }

    /**
     * 完整解析一条指令。返回 [Outcome.NONE] 表示「不是指令」，交给后面的链路。
     */
    suspend fun resolve(raw: String, context: Context?): Result = withContext(Dispatchers.IO) {
        val d = parse(raw) ?: return@withContext Result(Outcome.NONE)
        when (d.disk) {
            "quark", "uc" -> resolveQuarkLike(d, context)
            else -> Result(Outcome.FAILED, note = "网盘指令「${d.disk}」暂不支持直解（目前支持夸克/UC）")
        }
    }

    private fun resolveQuarkLike(d: Directive, context: Context?): Result {
        val isUc = d.disk == "uc"
        val host = if (isUc) "https://drive-uc.quark.cn" else "https://drive-pc.quark.cn"

        // ① 换分享令牌（无提取码的分享匿名就能换）
        val tokenJson = postJson(
            "$host/1/clouddrive/share/sharepage/token?pr=ucpro&fr=pc&uc_param_str=",
            JSONObject().put("pwd_id", d.pwdId).put("passcode", "").toString(),
            headers(null)
        )
        var stoken = tokenJson?.optJSONObject("data")?.optString("stoken").orEmpty()
        if (stoken.isBlank()) stoken = d.stoken
        if (stoken.isBlank()) {
            return Result(
                Outcome.FAILED,
                note = "分享 ${d.pwdId} 换不到令牌（${tokenJson?.optString("message").orEmpty().ifBlank { "可能已失效"} }）"
            )
        }

        val cookie = context?.let { Store.quarkCookie(it) }.orEmpty()
        if (cookie.isBlank()) {
            return Result(
                Outcome.NEED_LOGIN,
                note = "《${d.name}》是夸克分享，要登录夸克才能播（转存后取直链）：设置 → 网盘凭证 → 登录夸克"
            )
        }

        // ② 转存到自己网盘
        val save = postJson(
            "$host/1/clouddrive/share/sharepage/save?pr=ucpro&fr=pc&uc_param_str=",
            JSONObject()
                .put("fid_list", JSONArray().put(d.fid))
                .put("pwd_id", d.pwdId)
                .put("stoken", stoken)
                .put("to_pdir_fid", "0")
                .put("scene", "link")
                .toString(),
            headers(cookie)
        )
        if (save == null) return Result(Outcome.FAILED, note = "转存请求无响应")
        val saveCode = save.optInt("code", -1)
        val taskId = save.optJSONObject("data")?.optString("task_id").orEmpty()
        if (saveCode != 0 && taskId.isBlank()) {
            val msg = save.optString("message").ifBlank { "code=$saveCode" }
            // 已转存过时夸克会给「文件已存在」，这时去根目录按名字找一遍
            val existing = if (msg.contains("已存在") || saveCode == 14008 || saveCode == 14009) {
                findInMyDrive(host, cookie, d.name)
            } else ""
            if (existing.isNotBlank()) {
                return download(host, cookie, existing, d)
            }
            return Result(Outcome.FAILED, note = "转存失败：$msg")
        }

        // ③ 等转存任务完成，拿新 fid
        var savedFid = ""
        var index = 0
        while (savedFid.isBlank() && index < 12) {
            if (taskId.isBlank()) break
            val t = getJson("$host/1/clouddrive/task?pr=ucpro&fr=pc&task_id=$taskId&retry_index=$index", headers(cookie))
            val saveAs = t?.optJSONObject("data")?.optJSONObject("save_as")
            val tops = saveAs?.optJSONArray("save_as_top_fids")
            if (tops != null && tops.length() > 0) savedFid = tops.optString(0).orEmpty()
            if (savedFid.isBlank()) Thread.sleep(400)
            index++
        }
        if (savedFid.isBlank()) savedFid = findInMyDrive(host, cookie, d.name)
        if (savedFid.isBlank()) return Result(Outcome.FAILED, note = "转存完成但没拿到文件（可能被限流，稍后再试）")

        // ④ 取下载直链
        return download(host, cookie, savedFid, d)
    }

    private fun download(host: String, cookie: String, fid: String, d: Directive): Result {
        val dl = postJson(
            "$host/1/clouddrive/file/download?pr=ucpro&fr=pc&uc_param_str=",
            JSONObject().put("fids", JSONArray().put(fid)).toString(),
            headers(cookie)
        ) ?: return Result(Outcome.FAILED, note = "取直链请求无响应")
        val url = dl.optJSONArray("data")?.optJSONObject(0)?.optString("download_url").orEmpty()
        return if (url.isNotBlank()) {
            Result(
                Outcome.OK,
                url = url,
                note = "夸克分享 · 转存后直链 · ${d.name}",
                header = mapOf("User-Agent" to UA, "Referer" to "https://pan.quark.cn/")
            )
        } else {
            Result(
                Outcome.FAILED,
                note = "没拿到直链：${dl.optString("message").ifBlank { "Cookie 可能过期" }}"
            )
        }
    }

    /** 在自己网盘根目录按文件名找回已转存的文件（转存重复时用）。 */
    private fun findInMyDrive(host: String, cookie: String, name: String): String {
        val list = getJson(
            "$host/1/clouddrive/file/sort?pr=ucpro&fr=pc&pdir_fid=0&_page=1&_size=200" +
                "&_fetch_total=1&_sort=file_type:asc,updated_at:desc",
            headers(cookie)
        ) ?: return ""
        val arr = list.optJSONObject("data")?.optJSONArray("list") ?: return ""
        val want = name.substringBeforeLast('.').ifBlank { name }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val n = o.optString("file_name")
            if (n == name || n.contains(want)) return o.optString("fid")
        }
        return ""
    }

    private fun headers(cookie: String?): Map<String, String> {
        val base = mutableMapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json, text/plain, */*",
            "Origin" to "https://pan.quark.cn",
            "Referer" to "https://pan.quark.cn/",
            "User-Agent" to UA
        )
        if (!cookie.isNullOrBlank()) base["Cookie"] = cookie
        return base
    }

    private fun postJson(url: String, body: String, headers: Map<String, String>): JSONObject? = runCatching {
        val builder = Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (text.isBlank()) null else JSONObject(text)
        }
    }.getOrNull()

    private fun getJson(url: String, headers: Map<String, String>): JSONObject? = runCatching {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (text.isBlank()) null else JSONObject(text)
        }
    }.getOrNull()
}
