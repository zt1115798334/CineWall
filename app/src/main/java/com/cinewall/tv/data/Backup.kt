package com.cinewall.tv.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.google.gson.Gson
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 配置备份 / 恢复。
 *
 * 影视仓的 BackUpActivity 干的也是这件事：把「换台机器还能还原出一个可用 App」的东西打成一个 JSON。
 * 这里列的字段刻意收窄到「配置 + 凭证 + 书签」——片源本身永远从接口拿，不备份缓存，
 * 否则备份文件会带着几百 MB 的海报或 IP 泄露的地址。
 */
object Backup {

    private val gson = Gson()

    data class Payload(
        val schema: Int = 1,
        val exportedAt: Long = System.currentTimeMillis(),
        val appVersion: String = "",
        val configUrl: String = "",
        val serverUrl: String = "",
        val parsesJson: String = "",
        val quarkCookie: String = "",
        val baiduBduss: String = "",
        val alistUrl: String = "",
        val forceCompact: Boolean = false,
        val historyLimit: Int = 100,
        val favorites: List<FavoriteEntry> = emptyList(),
        val history: List<HistoryEntry> = emptyList()
    )

    /** 导出：返回 (JSON 文本, 落盘文件)。文件放在 `filesDir/backup/` 下，用户能用文件管理器取走。 */
    fun export(context: Context, appVersion: String): Pair<String, File?> {
        val payload = Payload(
            appVersion = appVersion,
            configUrl = Store.configUrl(context),
            serverUrl = Store.serverUrl(context),
            parsesJson = Store.parsesJson(context),
            quarkCookie = Store.quarkCookie(context),
            baiduBduss = Store.baiduBduss(context),
            alistUrl = Store.alistUrl(context),
            forceCompact = Store.forceCompact(context),
            historyLimit = Store.historyLimit(context),
            favorites = Library.favorites(context),
            history = Library.history(context)
        )
        val json = gson.toJson(payload)
        val file = runCatching {
            val dir = File(context.filesDir, "backup").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            File(dir, "cinewall-$stamp.json").apply { writeText(json) }
        }.getOrNull()
        copyToClipboard(context, json)
        return json to file
    }

    /** 恢复：入参是 JSON 文本。返回一句人能看懂的结果，失败时说明是哪一段不对。 */
    fun import(context: Context, text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return "剪贴板里没有内容"
        if (!trimmed.startsWith("{")) return "不是备份 JSON（应以 { 开头）"
        val payload = runCatching { gson.fromJson(trimmed, Payload::class.java) }.getOrNull()
            ?: return "JSON 解析失败，可能不是 CineWall 的备份"
        if (payload.schema <= 0) return "备份缺少 schema 字段，拒绝导入"

        Store.saveConfigUrl(context, payload.configUrl)
        Store.saveServerUrl(context, payload.serverUrl)
        Store.saveParsesJson(context, payload.parsesJson)
        Store.saveQuarkCookie(context, payload.quarkCookie)
        Store.saveBaiduBduss(context, payload.baiduBduss)
        Store.saveAlistUrl(context, payload.alistUrl)
        Store.saveForceCompact(context, payload.forceCompact)
        if (payload.historyLimit in 10..1000) Store.saveHistoryLimit(context, payload.historyLimit)
        Library.saveFavorites(context, payload.favorites)
        Library.saveHistory(context, payload.history)

        val stamp = if (payload.exportedAt > 0) {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(payload.exportedAt))
        } else "未知时间"
        val tail = if (payload.configUrl.isBlank()) "（备份里没有接口地址）" else ""
        return "已恢复 $stamp 的备份：${payload.favorites.size} 个收藏、${payload.history.size} 条历史$tail"
    }

    fun clipboardText(context: Context): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount <= 0) return ""
        return clip.getItemAt(0).coerceToText(context).toString()
    }

    fun copyToClipboard(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        runCatching { cm.setPrimaryClip(ClipData.newPlainText("CineWall 备份", text)) }
    }
}
