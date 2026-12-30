package com.cinewall.tv

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cinewall.tv.data.CmsClient
import com.cinewall.tv.data.ConfigLoader
import com.cinewall.tv.data.SearchLoader
import com.cinewall.tv.data.SourcedVod
import com.cinewall.tv.data.Store
import com.cinewall.tv.data.TvSite
import com.cinewall.tv.data.Vod
import com.cinewall.tv.data.VodClass
import com.cinewall.tv.data.WallLoader
import com.cinewall.tv.data.WallRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Wall : Screen
    data object Config : Screen
    data object Detail : Screen
    data object Category : Screen
    data object Search : Screen
}

/**
 * 全部界面状态收在这里，没有导航库：电视端页面少，用状态切换比 NavHost 更省心。
 */
class AppState(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cms = CmsClient()
    private val configLoader = ConfigLoader(cms)
    private val wallLoader = WallLoader(cms)
    private val searchLoader = SearchLoader(cms)

    var screen by mutableStateOf<Screen>(Screen.Wall)
        private set

    var configUrl by mutableStateOf(Store.configUrl(context))
        private set

    var serverUrl by mutableStateOf(Store.serverUrl(context))
        private set

    var sites by mutableStateOf<List<TvSite>>(emptyList())
        private set

    var rows by mutableStateOf<List<WallRow>>(emptyList())
        private set

    /** site.key -> 分类表，影视墙加载时顺带带回。 */
    var siteClasses by mutableStateOf<Map<String, List<VodClass>>>(emptyMap())
        private set

    var loading by mutableStateOf(false)
        private set

    var status by mutableStateOf("尚未加载资源接口")
        private set

    // ---------------------------------------------------------------- 详情

    var current by mutableStateOf<Vod?>(null)
        private set

    var currentSite by mutableStateOf<TvSite?>(null)
        private set

    var detailLoading by mutableStateOf(false)
        private set

    // ------------------------------------------------------------ 分类浏览

    var browseSite by mutableStateOf<TvSite?>(null)
        private set

    var browseClass by mutableStateOf<VodClass?>(null)
        private set

    var browseItems by mutableStateOf<List<Vod>>(emptyList())
        private set

    var browsePage by mutableStateOf(1)
        private set

    var browseHasMore by mutableStateOf(false)
        private set

    var browseLoading by mutableStateOf(false)
        private set

    // ---------------------------------------------------------------- 搜索

    var searchQuery by mutableStateOf("")
        private set

    var searchResults by mutableStateOf<List<SourcedVod>>(emptyList())
        private set

    var searchLoading by mutableStateOf(false)
        private set

    var searchInfo by mutableStateOf("输入关键词后按搜索，会并发查询全部站点并跨站去重")
        private set

    fun navigate(target: Screen) {
        screen = target
    }

    fun boot() {
        if (configUrl.isNotBlank()) load()
    }

    fun saveConfig(url: String, server: String) {
        configUrl = url.trim()
        serverUrl = server.trim()
        Store.saveConfigUrl(context, configUrl)
        Store.saveServerUrl(context, serverUrl)
        load()
    }

    fun load() {
        if (configUrl.isBlank()) {
            status = "请先填写资源接口地址"
            return
        }
        scope.launch {
            loading = true
            status = "正在拉取资源接口…"
            val loaded = runCatching { configLoader.load(configUrl) }
                .onFailure { status = "接口加载失败：${it.message}" }
                .getOrDefault(emptyList())
            sites = loaded
            if (loaded.isEmpty()) {
                loading = false
                if (status.startsWith("正在")) status = "接口里没有可用的 type 0/1 站点"
                return@launch
            }
            status = "已加载 ${loaded.size} 个站点，正在生成影视墙…"
            runCatching { wallLoader.build(loaded) }
                .onSuccess { built ->
                    rows = built.rows
                    siteClasses = built.classes
                    status = "影视墙就绪：${built.rows.size} 行 / ${built.rows.sumOf { row -> row.items.size }} 张海报"
                }
                .onFailure { status = "影视墙生成失败：${it.message}" }
            loading = false
        }
    }

    fun openDetail(vod: Vod, site: TvSite) {
        current = vod
        currentSite = site
        screen = Screen.Detail
        if (vod.playUrl.isNotBlank()) return
        scope.launch {
            detailLoading = true
            runCatching { cms.detail(site, vod.id) }
                .onSuccess { detail -> if (detail != null) current = detail }
            detailLoading = false
        }
    }

    fun play(url: String, title: String) {
        if (url.isBlank()) return
        val intent = Intent(context, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_URL, url)
            .putExtra(PlayerActivity.EXTRA_TITLE, title)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    // ------------------------------------------------------------ 分类浏览

    fun openCategory(site: TvSite) {
        browseSite = site
        browseItems = emptyList()
        browsePage = 1
        browseHasMore = true
        browseLoading = false
        val first = siteClasses[site.key].orEmpty().firstOrNull()
        browseClass = first
        screen = Screen.Category
        if (first == null) {
            status = "该站点没有返回分类，无法浏览"
        } else {
            loadCategoryPage(reset = true)
        }
    }

    fun selectClass(cls: VodClass) {
        if (browseClass?.typeId == cls.typeId) return
        browseClass = cls
        browseItems = emptyList()
        browsePage = 1
        browseHasMore = true
        loadCategoryPage(reset = true)
    }

    fun loadMoreCategory() {
        if (browseLoading || !browseHasMore) return
        loadCategoryPage(reset = false)
    }

    private fun loadCategoryPage(reset: Boolean) {
        val site = browseSite ?: return
        val cls = browseClass ?: return
        if (browseLoading) return
        scope.launch {
            browseLoading = true
            val nextPage = if (reset) 1 else browsePage + 1
            val page = runCatching { cms.category(site, cls.typeId, nextPage) }.getOrNull()
            if (page == null || page.list.isEmpty()) {
                browseHasMore = false
                browseLoading = false
                return@launch
            }
            val before = if (reset) emptyList() else browseItems
            val merged = (before + page.list).distinctBy { "${it.id}|${it.name}" }
            browseItems = merged
            browsePage = nextPage
            // 没有 total 字段的源靠“本页是否带来新条目”判断是否到底
            browseHasMore = merged.size > before.size && nextPage < 60
            browseLoading = false
        }
    }

    // ---------------------------------------------------------------- 搜索

    fun updateSearchQuery(query: String) {
        searchQuery = query
    }

    fun runSearch() {
        val query = searchQuery.trim()
        if (query.isEmpty()) return
        val targets = sites.filter { it.searchable }
        if (targets.isEmpty()) {
            searchInfo = "没有可搜索的站点，先在资源设置里加载接口"
            return
        }
        scope.launch {
            searchLoading = true
            searchInfo = "正在并发搜索 ${targets.size} 个站点…"
            val results = runCatching { searchLoader.search(targets, query) }
                .onFailure { searchInfo = "搜索失败：${it.message}" }
                .getOrDefault(emptyList())
            searchResults = results
            searchInfo = if (results.isEmpty()) {
                "没有找到「$query」"
            } else {
                "「$query」命中 ${results.size} 条（已跨站去重）"
            }
            searchLoading = false
        }
    }
}
