package com.cinewall.tv.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/** 持久化用的站点快照：历史/收藏要能在重启后还原出站点，才能继续拉详情。 */
data class StoredSite(
    val key: String,
    val name: String,
    val api: String,
    val type: Int = 1
) {
    fun toSite(): TvSite = TvSite(key = key, name = name, api = api, type = type)

    companion object {
        fun of(site: TvSite) = StoredSite(site.key, site.name, site.api, site.type)
    }
}

data class FavoriteEntry(
    val site: StoredSite,
    val vodId: String,
    val name: String,
    val pic: String = "",
    val remarks: String = "",
    val year: String = "",
    val addedAt: Long = 0L
) {
    fun toVod(): Vod = Vod(id = vodId, name = name, pic = pic, remarks = remarks, year = year)
}

data class HistoryEntry(
    val site: StoredSite,
    val vodId: String,
    val name: String,
    val pic: String = "",
    val remarks: String = "",
    val year: String = "",
    val lineIndex: Int = 0,
    val lineName: String = "",
    val episodeIndex: Int = 0,
    val episodeName: String = "",
    val episodeUrl: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = 0L
) {
    fun toVod(): Vod = Vod(id = vodId, name = name, pic = pic, remarks = remarks, year = year)

    fun progressText(): String {
        val episode = episodeName.ifBlank { "第${episodeIndex + 1}集" }
        return if (durationMs > 0) "$episode · ${clock(positionMs)}/${clock(durationMs)}" else episode
    }

    fun positionText(): String = clock(positionMs)

    private fun clock(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }
}

/**
 * 收藏与历史存储。数量级只有几百条，用 Gson + SharedPreferences 就够，
 * 引 Room 会多出 KSP 注解处理，构建成本和收益不成正比。
 */
object Library {
    private const val FILE = "cinewall_library"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_HISTORY = "history"
    private const val HISTORY_LIMIT = 100

    private val gson = Gson()
    private val favoriteType = object : TypeToken<List<FavoriteEntry>>() {}.type
    private val historyType = object : TypeToken<List<HistoryEntry>>() {}.type

    private fun sp(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun favorites(context: Context): List<FavoriteEntry> = read(context, KEY_FAVORITES, favoriteType)

    fun history(context: Context): List<HistoryEntry> = read(context, KEY_HISTORY, historyType)

    private fun <T> read(context: Context, key: String, type: java.lang.reflect.Type): List<T> {
        val raw = sp(context).getString(key, null) ?: return emptyList()
        return runCatching { gson.fromJson<List<T>>(raw, type) }.getOrNull().orEmpty()
    }

    fun saveFavorites(context: Context, list: List<FavoriteEntry>) {
        sp(context).edit().putString(KEY_FAVORITES, gson.toJson(list)).apply()
    }

    fun saveHistory(context: Context, list: List<HistoryEntry>) {
        sp(context).edit().putString(KEY_HISTORY, gson.toJson(list)).apply()
    }

    fun upsertHistory(context: Context, entry: HistoryEntry): List<HistoryEntry> {
        val merged = (listOf(entry) + history(context).filterNot {
            it.site.key == entry.site.key && it.vodId == entry.vodId
        }).take(HISTORY_LIMIT)
        saveHistory(context, merged)
        return merged
    }

    fun removeHistory(context: Context, siteKey: String, vodId: String): List<HistoryEntry> {
        val merged = history(context).filterNot { it.site.key == siteKey && it.vodId == vodId }
        saveHistory(context, merged)
        return merged
    }

    fun clearHistory(context: Context): List<HistoryEntry> {
        saveHistory(context, emptyList())
        return emptyList()
    }

    fun entryToJson(entry: HistoryEntry): String = gson.toJson(entry)

    fun entryFromJson(json: String?): HistoryEntry? =
        if (json.isNullOrBlank()) null else runCatching { gson.fromJson(json, HistoryEntry::class.java) }.getOrNull()
}
