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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.cinewall.tv.data.HistoryEntry
import com.cinewall.tv.data.Library

class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private var entry: HistoryEntry? = null
    private var saved = false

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
        val exo = ExoPlayer.Builder(this).build().apply {
            setMediaItem(MediaItem.fromUri(url), startMs.coerceAtLeast(0L))
            prepare()
            playWhenReady = true
        }
        player = exo

        setContent { PlayerScreen(exo, title) }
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
    }
}
