package com.cinewall.tv.data

/**
 * 非影视条目过滤（0.28.3）。
 *
 * 饭太硬这类「大合集」TVBox 接口里，除了影视站还夹着音乐/MV、有声书、小说漫画、
 * 盒子教程、壁纸这几类站点。影视仓首页之所以「全是电影」，是因为它只吃影视源；
 * 我们的墙是跨站混排，不先拦一遍，电影中间就会冒出「程响无损」「Apple Music」
 * 「电视安装权限」这种条目，而它们大多不带封面 —— 用户看到的是一片首字黑格子。
 *
 * 两道闸：
 *  1. [badSite]  整站不进墙（站点名是强信号，命中一片就全清掉）；
 *  2. [badItem]  单条不进墙（兜住混在影视站里的 MV/合集条目）。
 *
 * 关键词只取「影视片名里基本不会出现」的词，刻意不收「音乐」「歌」这类
 * 会把《音乐之声》《歌手》误伤的短词。
 */
object ContentFilter {

    /** 站点名命中即整站跳过：音乐、MV、有声书、小说漫画、教程、壁纸、直播源。 */
    private val BAD_SITES = listOf(
        "音乐", "无损", "music", "mv", "ost", "原声", "歌单", "铃声", "电台",
        "听书", "有声书", "有声小说", "相声评书", "小说", "漫画", "壁纸", "主题美化",
        "教程", "固件", "刷机", "电视安装", "节目单", "epg", "直播源", "短视频"
    )

    /** 条目名命中即跳过：只收不会出现在片名里的词。 */
    private val BAD_ITEMS = listOf(
        "无损", "歌单", "专辑", "单曲", "铃声", "mv合集", "ost", "原声带", "hifi", "试音",
        "煲机", "教程", "刷机", "固件", "安装权限", "壁纸", "节目单", "直播源", "演唱会", "巡回演唱会",
        "听书", "有声书", "有声小说", "漫画"
    )

    /** 分类名（typeName）命中：如「音乐」「MV」「教程」，说明这条来自非影视分类。 */
    private val BAD_CLASSES = listOf("音乐", "歌单", "mv", "ost", "原声", "铃声", "有声", "小说", "漫画", "壁纸", "教程", "直播")

    fun badSite(name: String): Boolean {
        if (name.isBlank()) return false
        val n = name.lowercase()
        return BAD_SITES.any { n.contains(it) }
    }

    /** 站名 + 条目名 + 分类名的三重合判断。 */
    fun badItem(name: String, typeName: String = "", siteName: String = ""): Boolean {
        if (badSite(siteName)) return true
        val n = name.lowercase()
        if (BAD_ITEMS.any { n.contains(it) }) return true
        if (typeName.isNotBlank()) {
            val c = typeName.lowercase()
            if (BAD_CLASSES.any { c.contains(it) }) return true
        }
        return false
    }
}
