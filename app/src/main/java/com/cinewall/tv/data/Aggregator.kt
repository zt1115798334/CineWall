package com.cinewall.tv.data

/**
 * 「同一部片」的判定。
 *
 * 聚合之所以难，是因为同一部片在 8 个源里有 8 种写法：
 * `沙丘3`、`沙丘 3`、`沙丘3（杜比视界）`、`沙丘3[国语]`、`沙丘3 2026`、`沙丘3 2160P`……
 * 只按字符串相等去比，聚合出来的源永远是 1 个。这里做两层：
 *  1. `nameKey` 去掉所有装饰（括号注释、季集、画质、空白、标点），得到干净的片名；
 *  2. `sameFilm` 允许「干净片名相等」或「一个是另一个的前缀且长度差很小」，
 *     这样 `流浪地球` 与 `流浪地球2` 不会被误并（差 1 个字但语义不同 → 数字结尾单独处理）。
 */
object Aggregator {

    private val NOISE = listOf(
        // 括号注释：全角/半角/方头/书名号都算
        Regex("[（(\\[【<《][^）)\\]】>》]*[）)\\]】>》]"),
        // 季集 / 更新 / 清晰度 / 语言这类尾巴
        Regex("(第[0-9一二三四五六七八九十百]+[季集话話部]|全[0-9一二三四五六七八九十百]+[集话話]|" +
            "更新至?[0-9一二三四五六七八九十百]+[集话話]?|" +
            "[0-9]{3,4}[pP]|4[kK]|8[kK]|2160|1080|720|蓝光|超清|高清|杜比视界|杜比|HDR|" +
            "国语|粤语|英语|中字|双语|原声|完整版|未删减|加长版|修复版|导演剪辑版|" +
            "TC|HD|BD|HDTV|WEB[- ]?DL|REMUX)")
    )

    private val PUNCT = Regex("[\\s·:：~!！?？,，.。'\"“”‘’_\\-—+/\\\\|@#&*]")

    /**
     * 拿去搜索用的「人话片名」：把采集站贴在名字上的标签剥掉，但保留空格与大小写。
     *
     * 真机日志里的片名长这样：`【国剧】明日乐园.更12`、`【台剧】樱笋.更08（樱笋年光）`，
     * 拿整串去豆瓣/站内搜索必然零结果——墙上那些黑格子就是这么来的。
     * [nameKey] 是给「同一部片」比对用的（不留空格、全小写），不适合当搜索词；
     * 搜索单独走这一份：去括号注释 + 去结尾的「.更12 / 更新至12集 / 全24集 / 第2季」。
     */
    fun cleanName(raw: String): String {
        var s = raw
        repeat(2) { s = NOISE.fold(s) { acc, re -> re.replace(acc, "") } }
        // 只剥「结尾」的更新标记，避免把《更好的人》这类片名里的「更」也吃掉
        s = Regex("(?i)[\\s.·、_-]*更(新至|至|新)?\\s*[0-9一二三四五六七八九十百]+\\s*[集话話]?\\s*$").replace(s, "")
        s = Regex("(?i)[\\s.·、_-]*全\\s*[0-9]+\\s*[集话話]\\s*$").replace(s, "")
        s = Regex("第[0-9一二三四五六七八九十]+[季部]\\s*$").replace(s, "")
        return s.trim().trim('.', '·', '-', '_', '、', '　')
    }

    /** 干净片名：小写、去装噪音、去标点、去空白。 */
    fun nameKey(raw: String): String {
        var s = raw.lowercase()
        // 注释可能嵌套，去两遍
        repeat(2) { s = NOISE.fold(s) { acc, re -> re.replace(acc, "") } }
        return PUNCT.replace(s, "")
    }

    /**
     * 两个标题是不是同一部片。
     * 规则：干净片名完全相等 → 是；一方是另一方的前缀且剩余部分不含数字 → 是（`沙丘3 杜比` 已被噪音去掉）。
     * 含数字的尾巴不当同义（防 `流浪地球` 吃掉 `流浪地球2`）。
     */
    fun sameFilm(a: String, b: String): Boolean {
        val ka = nameKey(a)
        val kb = nameKey(b)
        if (ka.isEmpty() || kb.isEmpty()) return false
        // 只认「干净片名完全相等」。
        // 以前还允许「一方是另一方的前缀」放宽召回，真机代价很直接：
        // 《米诺陶》会被《米诺陶洛斯》吃掉，选源页那一行的备注就变成另一部片台词了。
        // NOISE 已经把括号注释、季集、画质、语言这些尾巴剥干净，剩下的前缀差基本都不是同一部片。
        return ka == kb
    }

    /**
     * 同名 + 年份能对上，才算同一部片。
     *
     * 只比片名会出真事：「死神」在 A 站是 2004 的动画、在 B 站是 2026 的泰剧，
     * 一并就把简介串成了「2026 泰国剧 CHANGE2561」，详情页直接错片。
     * 两站都给了年份且不同 → 一定不是同一部；有一边没年份就退回只比片名（宁可合，不要漏）。
     */
    fun sameFilm(a: Vod, b: Vod): Boolean {
        if (!sameFilm(a.name, b.name)) return false
        val ya = a.year.trim().takeIf { it.isNotEmpty() && it != "0" }
        val yb = b.year.trim().takeIf { it.isNotEmpty() && it != "0" }
        if (ya != null && yb != null && ya != yb) return false
        return true
    }

    /**
     * 把多源结果按「同一部片」聚成一个分组，组内按站点去重。
     * 顺序保持第一次出现的顺序，避免聚合后卡片乱跳。
     */
    fun group(items: List<SourcedVod>): List<List<SourcedVod>> {
        val groups = ArrayList<MutableList<SourcedVod>>()
        items.forEach { item ->
            val hit = groups.firstOrNull { group ->
                group.isNotEmpty() && sameFilm(group.first().vod, item.vod)
            }
            if (hit == null) groups.add(mutableListOf(item))
            else if (hit.none { it.site.key == item.site.key }) hit.add(item)
        }
        return groups.map { it.toList() }
    }

    /**
     * 影视墙置顶的「聚合」行：把各源货架上的片子按同名合并成一张卡，卡上带源数量。
     *
     * 为什么不在原来的分行里就地合并：行标题是站点名，把 B 站的卡并到 A 站那行下面会张冠李戴。
     * 所以聚合单独成行放到最上面，下面照样保留各源自己的货架，两种看法并存。
     */
    /**
     * 影视墙聚合用的分桶键：干净片名 + 年份。
     *
     * 墙上的条目只有片名和年份可靠（简介/备注常常缺）。只按片名分桶的话，
     * 2004 的动画《死神》会和 2026 的泰剧《死神》合成一张卡，
     * 卡上的备注/评分就从另一部片上借过来了 —— 用户看到的「串片」就是这个。
     * 有一边没年份的就单独一桶，宁可多出一张卡，也不要把两部片缝在一起。
     */
    fun wallKey(vod: Vod): String {
        val name = nameKey(vod.name)
        if (name.isEmpty()) return ""
        val year = vod.year.trim().takeIf { it.isNotEmpty() && it != "0" } ?: ""
        return if (year.isEmpty()) name else "$name|$year"
    }

    fun aggregateRow(rows: List<WallRow>, limit: Int = 60, filmOnly: Boolean = true): WallRow? {
        if (rows.size < 2) return null
        val groups = LinkedHashMap<String, MutableList<SourcedVod>>()
        rows.forEach { row ->
            row.items.forEach { vod ->
                val key = wallKey(vod)
                if (key.isEmpty()) return@forEach
                // 音乐/MV/教程这类条目不该出现在影视墙上：聚合前先挑一遍，
                // 否则它们会顶着首字占位混在电影中间（饭太硬大合集接口的真实面貌）。
                if (filmOnly && ContentFilter.badItem(vod.name, vod.typeName, row.site.name)) return@forEach
                groups.getOrPut(key) { mutableListOf() }.add(SourcedVod(vod, row.site))
            }
        }
        if (groups.size < 2) return null

        val items = groups.values.map { group ->
            // 门面不能随便取第一条：饭太硬里有站点的列表根本不返回 pic，
            // 谁先出现就用谁的话，墙上这些卡片就是一片黑格子。
            // 所以优先挑「有海报」的那条做门面，评分/备注也顺手从组内补齐。
            val head = group.firstOrNull { it.vod.pic.isNotBlank() } ?: group.first()
            val sites = group.map { it.site.name }.distinct()
            val poster = head.vod.pic.ifBlank { group.firstNotNullOfOrNull { it.vod.pic.takeIf { v -> v.isNotBlank() } } ?: "" }
            val score = head.vod.score.ifBlank {
                group.firstNotNullOfOrNull { it.vod.score.takeIf { v -> v.isNotBlank() } } ?: ""
            }
            val remarks = head.vod.remarks.ifBlank {
                group.firstNotNullOfOrNull { it.vod.remarks.takeIf { v -> v.isNotBlank() } } ?: ""
            }
            head.vod.copy(
                pic = poster,
                score = score,
                remarks = remarks,
                sourceCount = sites.size,
                sourceNames = if (sites.size > 1) sites.joinToString("、") else "",
                sourceKeys = group.map { it.site.key }.distinct()
            )
        }.sortedWith(compareByDescending<Vod> { it.sourceCount }.thenByDescending { it.score.toDoubleOrNull() ?: 0.0 })

        return WallRow(
            title = "全部影片 · ${items.size} 部（${rows.size} 个源合并去重）",
            site = rows.first().site,
            items = items.take(limit),
            aggregate = true
        )
    }
}
