package com.cinewall.tv

import android.content.Intent
import androidx.activity.compose.BackHandler
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.cinewall.tv.ui.CategoryScreen
import com.cinewall.tv.ui.CineWallTheme
import com.cinewall.tv.ui.ConfigScreen
import com.cinewall.tv.ui.DetailScreen
import com.cinewall.tv.ui.DriveScreen
import com.cinewall.tv.ui.LiveScreen
import com.cinewall.tv.ui.LibraryScreen
import com.cinewall.tv.ui.SearchScreen
import com.cinewall.tv.ui.SourcesScreen
import com.cinewall.tv.ui.WallScreen

class MainActivity : ComponentActivity() {

    private lateinit var state: AppState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 电视上没有状态栏，但同一份 APK 装到平板/带 UI 的盒子上会被 SystemBar 挤位，
        // 这里统一走 edge-to-edge 并隐藏系统栏，保证 720p/1080p/4K 下画面都是满屏。
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        state = AppState(applicationContext)
        applyLaunchConfig(intent)
        state.boot()

        setContent {
            CineWallTheme(forceCompact = state.forceCompact, imageScale = state.imageScale()) {
                when (state.screen) {
                    Screen.Wall -> {
                        WallScreenWithDoubleBack(state) { finish() }
                    }
                    Screen.Config -> ConfigScreen(state)
                    Screen.Detail -> DetailScreen(state)
                    Screen.Sources -> SourcesScreen(state)
                    Screen.Category -> CategoryScreen(state)
                    Screen.Search -> SearchScreen(state)
                    Screen.Library -> LibraryScreen(state)
                    Screen.Drive -> DriveScreen(state)
                    Screen.Live -> LiveScreen(state)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyLaunchConfig(intent)
    }

    override fun onResume() {
        super.onResume()
        // 播放器退出时把进度写进了 SharedPreferences，这里刷新一次供「继续观看」使用
        if (::state.isInitialized) state.reloadLibrary()
    }

    /**
     * 电视上用遥控器输入长地址基本不可行，所以支持命令行注入：
     * adb shell am start -n com.cinewall.tv/.MainActivity --es config "http://192.168.1.11:18091/api/v1/tvbox/config"
     */
    private fun applyLaunchConfig(intent: Intent?) {
        // 深链：cinewall://config?config=<url>&server=<url>
        val data = intent?.data
        if (data != null && data.scheme == "cinewall") {
            val cfg = data.getQueryParameter("config").orEmpty().trim()
            val srv = data.getQueryParameter("server").orEmpty().trim()
            if (cfg.isNotEmpty() || srv.isNotEmpty()) {
                state.saveConfig(cfg.ifEmpty { state.configUrl }, srv.ifEmpty { state.serverUrl })
                return
            }
        }
        val config = intent?.getStringExtra(EXTRA_CONFIG).orEmpty().trim()
        if (config.isNotEmpty() && config != state.configUrl) {
            val server = intent?.getStringExtra(EXTRA_SERVER).orEmpty().trim()
            state.saveConfig(config, server.ifEmpty { state.serverUrl })
        }
    }

    companion object {
        const val EXTRA_CONFIG = "config"
        const val EXTRA_SERVER = "server"
    }
}

/**
 * 首页壳：返回键改成「两秒内按两次才退出」，避免手掌一滑就把 App 关掉。
 * 第一次只提示，第二次真的走人——和国内主播放器的习惯一致。
 */
@androidx.compose.runtime.Composable
private fun WallScreenWithDoubleBack(state: AppState, onExit: () -> Unit) {
    val lastBack = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0L) }
    BackHandler {
        val now = System.currentTimeMillis()
        if (now - lastBack.value > 2000L) {
            lastBack.value = now
            android.widget.Toast
                .makeText(state.ctx, "再按一次返回退出 CineWall", android.widget.Toast.LENGTH_SHORT)
                .show()
        } else {
            onExit()
        }
    }
    WallScreen(state)
}
