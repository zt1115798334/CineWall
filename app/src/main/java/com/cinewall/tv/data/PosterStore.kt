package com.cinewall.tv.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 海报补全的本地账本：`干净片名 → 海报地址`。
 *
 * 为什么需要它：饭太硬里带 spider 的站点（尤其是那些只抓某个老片站的分支）
 * 列表里常常整页不带 pic，聚合到墙上就是一排黑格子。补图只能靠「拿片名去别的站搜」，
 * 一次搜索几百毫秒，不可能每次进墙都重来。
 *
 * 所以补到的图必须落盘：同一个片名只搜一次，之后冷启动、换接口、翻页都直接读本地。
 * 用 SharedPreferences 而不是数据库 —— 数据就是一张几百上千条的字符串表，
 * 读的时候要同步拿到（进墙渲染时就要用），数据库的异步查询反而碍事。
 */
object PosterStore {

    private const val PREF = "poster_store_v1"
    private var sp: SharedPreferences? = null

    fun attach(context: Context) {
        if (sp == null) sp = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    }

    fun get(nameKey: String): String {
        if (nameKey.isEmpty()) return ""
        return runCatching { sp?.getString(nameKey, null).orEmpty() }.getOrDefault("")
    }

    /**
     * 搜过但确实没图：记一笔带时间戳，免得每次进墙都重新搜同一批空手而归的片名。
     *
     * 记时间戳是为了**能过期重试**：站点是活的，今天没图的老片，下周可能就有站上了图；
     * 永久拉黑的话，一部片错过一次就永远是黑格子（真机上「虎胆龙威3」这批就是这样）。
     */
    fun markMiss(nameKey: String) {
        if (nameKey.isEmpty()) return
        runCatching {
            sp?.edit()?.putString("!$nameKey", System.currentTimeMillis().toString())?.apply()
        }
    }

    fun isMiss(nameKey: String): Boolean =
        nameKey.isNotEmpty() && runCatching { sp?.getString("!$nameKey", null) != null }.getOrDefault(false)

    /** 上次"搜过没图"到现在多久了。老版本记的是 "1"，当作很久以前，允许立刻重试。 */
    fun missAgeMs(nameKey: String): Long {
        val raw = runCatching { sp?.getString("!$nameKey", null) }.getOrNull() ?: return Long.MAX_VALUE
        val at = raw.toLongOrNull() ?: return Long.MAX_VALUE
        return (System.currentTimeMillis() - at).coerceAtLeast(0L)
    }

    fun put(nameKey: String, pic: String) {
        if (nameKey.isEmpty() || pic.isBlank()) return
        runCatching { sp?.edit()?.putString(nameKey, pic)?.apply() }
    }

    /** 已收录多少条，设置页「海报库」用得上。 */
    fun size(): Int = runCatching { sp?.all?.size ?: 0 }.getOrDefault(0)

    fun clear() = runCatching { sp?.edit()?.clear()?.apply() }
}
