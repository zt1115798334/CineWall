package com.cinewall.tv.data

/** 一个采集站点：type 0 = XML CMS，type 1 = JSON CMS。 */
data class TvSite(
    val key: String,
    val name: String,
    val api: String,
    val type: Int = 1,
    val searchable: Boolean = true,
    val header: Map<String, String> = emptyMap()
)

data class VodClass(val typeId: String, val typeName: String)

data class Vod(
    val id: String,
    val name: String,
    val pic: String = "",
    /** 横版剧照：只有增强服务（TMDB）能给，普通 CMS 源为空。 */
    val backdrop: String = "",
    val remarks: String = "",
    val year: String = "",
    val area: String = "",
    val actor: String = "",
    val director: String = "",
    val content: String = "",
    val playFrom: String = "",
    val playUrl: String = "",
    val typeName: String = "",
    val score: String = ""
)

data class CmsPage(
    val classes: List<VodClass> = emptyList(),
    val list: List<Vod> = emptyList(),
    val page: Int = 1,
    val pageCount: Int = 1
)

/** 影视墙的一行：站点 + 该行的海报集合。 */
data class WallRow(
    val title: String,
    val site: TvSite,
    val items: List<Vod>
)

/** 跨站搜索/聚合后的条目：必须记住它来自哪个站点，详情与播放都要用。 */
data class SourcedVod(val vod: Vod, val site: TvSite)

/** 一次影视墙装配的产物：行 + 各站点的分类，分类页要用。 */
data class WallBuild(
    val rows: List<WallRow>,
    val classes: Map<String, List<VodClass>>
)

data class Episode(val name: String, val url: String)

data class PlayLine(val name: String, val episodes: List<Episode>)
