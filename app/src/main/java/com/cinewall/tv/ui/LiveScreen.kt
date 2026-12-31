package com.cinewall.tv.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cinewall.tv.AppState
import com.cinewall.tv.PlayerActivity
import com.cinewall.tv.Screen
import com.cinewall.tv.data.CmsClient
import com.cinewall.tv.data.LiveChannel
import com.cinewall.tv.data.LiveSource
import com.cinewall.tv.data.Store
import kotlinx.coroutines.launch

/**
 * 直播页：节目表（EPG）先不做——没有稳定的 XMLTV 源时，编出来的节目表都是错的；
 * 这里只把 m3u / TVBox txt 里的频道列表拉起来、能点开就看，这是电视端 80% 的实际用法。
 */
@Composable
fun LiveScreen(state: AppState) {
    BackHandler { state.navigate(Screen.Wall) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val liveUrl = remember { Store.liveUrl(context) }

    var channels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var group by remember { mutableStateOf("全部") }
    var note by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    fun load() {
        if (liveUrl.isBlank()) {
            note = "还没配直播源：到设置里填 m3u 或 txt 地址"
            return
        }
        loading = true
        note = ""
        scope.launch {
            val text = runCatching { CmsClient().raw(liveUrl) }
                .getOrElse { note = "拉取直播源失败：${it.message}"; loading = false; return@launch }
            val parsed = LiveSource.parse(text)
            channels = parsed
            group = parsed.firstOrNull()?.group ?: "全部"
            if (parsed.isEmpty()) note = "这个地址里没解析出频道（支持 m3u 与 TVBox txt 列表）"
            loading = false
        }
    }

    LaunchedEffect(liveUrl) { load() }

    val groups = remember(channels) { listOf("全部") + channels.map { it.group }.distinct() }
    val visible = if (group == "全部") channels else channels.filter { it.group == group }

    fun play(channel: LiveChannel) {
        val intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, channel.url)
            putExtra(PlayerActivity.EXTRA_TITLE, channel.name)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { note = "播放器打不开：${it.message}" }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.pagePad, vertical = Ui.headerPadY),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("直播", color = Gold, fontSize = Ui.headerSp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(14.dp))
            Text(
                text = if (channels.isEmpty()) "未加载" else "${channels.size} 个频道 · ${groups.size - 1} 个分组",
                color = TextDim, fontSize = 13.sp
            )
            Spacer(Modifier.weight(1f))
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.width(20.dp).height(20.dp), color = Gold, strokeWidth = 2.dp
                )
                Spacer(Modifier.width(10.dp))
            }
            TextButton(onClick = { load() }) { Text("重新加载", color = Gold, fontSize = 14.sp) }
            TextButton(onClick = { state.navigate(Screen.Config) }) {
                Text("设置直播源", color = Gold, fontSize = 14.sp)
            }
            TextButton(onClick = { state.navigate(Screen.Wall) }) {
                Text("回影视墙", color = Gold, fontSize = 14.sp)
            }
        }

        if (groups.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Ui.pagePad),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(groups) { g ->
                    Pill(g, selected = g == group) { group = g }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (note.isNotBlank()) {
            Text(
                note, color = Color(0xFFE09A72), fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = Ui.pagePad, vertical = 4.dp)
            )
        }

        if (visible.isEmpty() && !loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (liveUrl.isBlank()) "还没有直播源，去设置里填一个 m3u 地址" else "没有频道",
                    color = TextDim, fontSize = 15.sp
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = Ui.pagePad, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(visible) { channel ->
                    ChannelRow(channel) { play(channel) }
                }
            }
        }
    }
}

@Composable
private fun ChannelRow(channel: LiveChannel, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (focused) Color(0xFF24242C) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = channel.name,
            color = TextMain,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(channel.group, color = TextDim, fontSize = 12.sp)
    }
}
