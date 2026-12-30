package com.cinewall.tv

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.cinewall.tv.data.CmsClient
import com.cinewall.tv.data.HistoryEntry
import com.cinewall.tv.data.Library
import com.cinewall.tv.data.PlayParser
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private var entry: HistoryEntry? = null
    private var saved = false

    /** 最近一次播放失败的原因，直接显示在播放器上。 */
    private val errorText = androidx.compose.runtime.mutableStateOf<String?>(null)

    /** 正在把分享页解析成真实流地址。 */
    private val resolving = androidx.compose.runtime.mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        if (url.isBlank()) {
            finish()
            return
        }
        entry = Library.entryFromJson(intent.getStringExtra(EXTRA_PROGRESS))

        val startMs = entry?.positionMs ?: 0L
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        // 播放失败必须说出来：黑屏 + 00:00 会让用户以为 App 卡死，实际是源给错了流
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                errorText.value = "${error.errorCodeName}：${error.message.orEmpty().take(160)}"
            }
        })

        // 采集源的第一条线路常常是「分享页」（`/share/<hash>` 的 HTML），
        // 直接丢给 ExoPlayer 必然报 UnrecognizedInputFormat。这里先把页面解析成真实流地址再播。
        if (PlayParser.looksPlayable(url)) {
            start(exo, url, startMs)
        } else {
            resolving.value = true
            lifecycleScope.launch {
                val direct = runCatching { resolveStream(url) }.getOrNull()
                resolving.value = false
                if (direct != null) {
                    start(exo, direct, startMs)
                } else {
                    errorText.value = "这条线路是分享页，页内没有解析出 m3u8/mp4，请在详情页换一条线路"
                }
            }
        }

        setContent { PlayerScreen(exo, title) }
    }

    private fun start(exo: ExoPlayer, url: String, startMs: Long) {
        exo.setMediaItem(mediaItemFor(url), startMs.coerceAtLeast(0L))
        exo.prepare()
        exo.playWhenReady = true
    }

    /** 抓分享页 HTML，取出真实播放地址；很多站点要求带浏览器 UA 才肯回页面。 */
    private suspend fun resolveStream(pageUrl: String): String? {
        val html = CmsClient().raw(
            pageUrl,
            mapOf(
                "User-Agent" to MOBILE_UA,
                "Referer" to pageUrl
            )
        )
        return PlayParser.extractStream(html)
    }

    /**
     * 采集源给的播放地址大多是 HLS 播放列表，但**URL 常常没有 `.m3u8` 后缀**
     * （`https://xx/20260101/abc/index.m3u8` 少数，`https://xx/play/xxx` 多数），
     * `MediaItem.fromUri` 靠后缀猜类型，猜不到就按 progressive 走，
     * 于是 ExoPlayer 抛出 `UnrecognizedInputFormatException: None of the available extractors ...`，
     * 用户看到的就是一块黑屏 + 00:00。
     *
     * 这里不猜：凡是播放列表形态的地址直接标 MIME，让 DefaultMediaSourceFactory 走 HlsMediaSource。
     */
    private fun mediaItemFor(url: String): MediaItem {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val mime = when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") || url.contains("m3u8", true) ->
                MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        return MediaItem.Builder()
            .setUri(url)
            .apply { if (mime != null) setMimeType(mime) }
            .build()
    }

    @Composable
    private fun PlayerScreen(exo: ExoPlayer, title: String) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exo
                        useController = true
                        controllerShowTimeoutMs = 3000
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            if (title.isNotBlank()) {
                Text(
                    text = title,
                    color = Color(0x99FFFFFF),
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(24.dp)
                )
            }
            val err = errorText.value
            if (!err.isNullOrBlank()) {
                Text(
                    text = "播放失败：$err",
                    color = Color(0xFFFF9E80),
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(24.dp)
                )
            }
            if (resolving.value) {
                Text(
                    text = "正在解析播放地址…",
                    color = Color(0xCCFFFFFF),
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(24.dp)
                )
            }
        }
    }

    /** 播放进度落库：暂停、退出都会被记录，回来就能续播。 */
    private fun persistProgress() {
        val exo = player ?: return
        val base = entry ?: return
        val position = exo.currentPosition.coerceAtLeast(0L)
        val duration = exo.duration.takeIf { it > 0L } ?: base.durationMs
        if (position <= 0L && duration <= 0L) return
        val updated = base.copy(
            positionMs = position,
            durationMs = duration,
            updatedAt = System.currentTimeMillis()
        )
        Library.upsertHistory(applicationContext, updated)
        entry = updated
        saved = true
    }

    override fun onPause() {
        persistProgress()
        super.onPause()
        player?.pause()
    }

    override fun onDestroy() {
        if (!saved) persistProgress()
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PROGRESS = "progress"

        /** 分享页多半按 UA 分流，用移动端 UA 拿到的是同一份页面，体积更小。 */
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
