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

    /**
     * 海报库版本号：卡片在 compose 里读它，库一更新（补到新图 / 判成坏图）就自动重算
     * 「这张卡该显示哪张图」。不加这个的话，后台补好的封面要等整面墙重新发布才肯出现，
     * 真机上表现为「继续观看」里同一部片一张有图、墙上那张还是首字占位。
     */
    val version: Int get() = versionState.intValue

    private val versionState = androidx.compose.runtime.mutableIntStateOf(0)

    private fun bump() {
        versionState.intValue += 1
    }

    /**
     * 这张卡到底该显示哪张图：自己的 pic 能用就用，不能用（空 / 已判坏）就按片名回库取。
     * 视频墙、分类页、搜索、继续观看、收藏共用一套判定，免得各处各写一份还写不一致。
     */
    fun resolve(name: String, pic: String): String {
        val key = Aggregator.nameKey(name)
        val own = if (pic.isNotBlank() && (key.isEmpty() || !isBad(key))) pic else ""
        if (own.isNotBlank()) return own
        return get(key)
    }

    /**
     * 「这部片没图，去补一张」的入口，由 AppState 在 init 里挂上 [PosterFiller] 那一套。
     * 卡片自己不知道站点和网络，只能喊一声；真正的搜图在后台跑，补到就 bump 版本让卡片换图。
     */
    var request: ((Vod) -> Unit)? = null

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
            sp?.edit()?.putString(missKey(nameKey), System.currentTimeMillis().toString())?.apply()
        }
    }

    fun isMiss(nameKey: String): Boolean =
        nameKey.isNotEmpty() && runCatching { sp?.getString(missKey(nameKey), null) != null }.getOrDefault(false)

    /** 上次"搜过没图"到现在多久了。老版本记的是 "1"，当作很久以前，允许立刻重试。 */
    fun missAgeMs(nameKey: String): Long {
        val raw = runCatching { sp?.getString(missKey(nameKey), null) }.getOrNull() ?: return Long.MAX_VALUE
        val at = raw.toLongOrNull() ?: return Long.MAX_VALUE
        return (System.currentTimeMillis() - at).coerceAtLeast(0L)
    }

    /**
     * miss 记录的键带版本号：0.28.5 换掉了「拿整串带标签片名去搜」的旧逻辑，
     * 旧版本记下的 miss（`!某片`）现在必须全部失效 —— 否则升级后那批黑格子要等 7 天
     * 过期才会再试一次，用户看到的就是「升级了还是没图」。
     */
    private fun missKey(nameKey: String) = "!v2:$nameKey"

    fun put(nameKey: String, pic: String) {
        if (nameKey.isEmpty() || pic.isBlank()) return
        // 换到新图就把「上次这张图打不开」的坏图标记一起清掉
        runCatching { sp?.edit()?.putString(nameKey, pic)?.remove(badKey(nameKey))?.apply() }
        bump()
    }

    /**
     * 图「有地址但打不开」的标记（防盗链 403 / 图床挂 / 地址过期）。
     *
     * 墙上大量黑格子其实不是「没有 pic」，而是「pic 给了但拉不动」：
     * 卡片那边一加载失败就记一笔，下一轮重算墙时把这张图当成没有，
     * 交给 [PosterFiller] 重新去详情页/豆瓣找一张 —— 否则这部片永远是一个大字。
     */
    fun markBad(nameKey: String) {
        if (nameKey.isEmpty()) return
        runCatching { sp?.edit()?.remove(nameKey)?.putString(badKey(nameKey), "1")?.apply() }
        bump()
    }

    fun isBad(nameKey: String): Boolean =
        nameKey.isNotEmpty() && runCatching { sp?.getString(badKey(nameKey), null) != null }.getOrDefault(false)

    /** 坏图标记也带版本：换过取图逻辑之后旧结论不该继续生效。 */
    private fun badKey(nameKey: String) = "?v2bad:$nameKey"

    /** 已收录多少条，设置页「海报库」用得上。 */
    fun size(): Int = runCatching { sp?.all?.size ?: 0 }.getOrDefault(0)

    fun clear() {
        runCatching { sp?.edit()?.clear()?.apply() }
        bump()
    }
}
