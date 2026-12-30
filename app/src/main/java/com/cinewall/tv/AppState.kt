package com.cinewall.tv

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cinewall.tv.data.CmsClient
import com.cinewall.tv.data.ConfigLoader
import com.cinewall.tv.data.Store
import com.cinewall.tv.data.TvSite
import com.cinewall.tv.data.Vod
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
}

/**
 * 全部界面状态收在这里：影视墙 / 设置 / 详情三屏，没有导航库，
 * 电视端页面少，用状态切换比 NavHost 更省心（也避免返回栈错乱）。
 */
class AppState(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cms = CmsClient()
    private val configLoader = ConfigLoader(cms)
    private val wallLoader = WallLoader(cms)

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

    var loading by mutableStateOf(false)
        private set

    var status by mutableStateOf("尚未加载资源接口")
        private set

    var current by mutableStateOf<Vod?>(null)
        private set

    var currentSite by mutableStateOf<TvSite?>(null)
        private set

    var detailLoading by mutableStateOf(false)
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
            runCatching { wallLoader.buildRows(loaded) }
                .onSuccess { built ->
                    rows = built
                    status = "影视墙就绪：${built.size} 行 / ${built.sumOf { row -> row.items.size }} 张海报"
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
}
