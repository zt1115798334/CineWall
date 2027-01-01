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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.window.Dialog
import com.cinewall.tv.AppState
import com.cinewall.tv.PlayerActivity
import com.cinewall.tv.Screen
import com.cinewall.tv.data.CmsClient
import com.cinewall.tv.data.EpgGuide
import com.cinewall.tv.data.LiveChannel
import com.cinewall.tv.data.LiveSource
import com.cinewall.tv.data.Store
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 直播页：频道列表 + 收藏 + 节目单（EPG）。
 *
 * 节目单只认用户自己填的 XMLTV：解析不出就显示「无节目单」，绝不编时间轴。
 * 每 30 秒刷一次「正在播」，跨整点时自动跟着走。
 */
@Composable
fun LiveScreen(state: AppState) {
    BackHandler { state.navigate(Screen.Wall) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var liveUrl by remember { mutableStateOf(Store.liveUrl(context)) }
    val epgUrl = remember { Store.epgUrl(context) }

    // 先吃上次存下来的频道列表：直播页一打开就该有台，而不是「未加载」等用户点重新加载
    var channels by remember { mutableStateOf(LiveSource.parse(Store.liveCache(context))) }
    var guide by remember { mutableStateOf(EpgGuide.EMPTY) }
    var guideNote by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("全部") }
    var note by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var favs by remember { mutableStateOf(Store.liveFavorites(context)) }
    var sheetChannel by remember { mutableStateOf<LiveChannel?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var fetchingBuiltin by remember { mutableStateOf(false) }
    // 「上次播不动」的频道地址：从播放器回来后要能立刻看到，所以每 2 秒从设置里读一次
    var badSet by remember { mutableStateOf(Store.liveBad(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            badSet = Store.liveBad(context)
        }
    }

    /**
     * 一键内置直播源：按顺序试几条公开列表，谁先解析出频道就存谁。
     * 不需要账号、不需要用户手里有 m3u —— 这是「直播页开箱能用」唯一靠谱的做法。
     */
    fun fillBuiltin() {
        if (fetchingBuiltin) return
        fetchingBuiltin = true
        note = "正在试几条公开直播源…"
        scope.launch {
            var hit: String? = null
            for (candidate in LiveSource.BUILTIN_CANDIDATES) {
                val text = runCatching { CmsClient().raw(candidate) }.getOrNull()
                if (text.isNullOrBlank()) continue
                if (LiveSource.parse(text).isNotEmpty()) {
                    hit = candidate
                    break
                }
            }
            fetchingBuiltin = false
            if (hit == null) {
                note = "几条公开直播源这会儿都拉不到（网络可能把它们拦了）。可以自己填一个 m3u 地址。"
            } else {
                liveUrl = hit
                if (Store.liveUrl(context).trim() != hit.trim()) Store.clearLiveCache(context)
                Store.saveLiveUrl(context, hit)
                note = ""
            }
        }
    }

    // 「正在播」需要跟着时间走：30 秒一刷，跨整点自动切到下一个节目
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    fun loadEpg() {
        if (epgUrl.isBlank()) {
            guide = EpgGuide.EMPTY
            guideNote = ""
            return
        }
        scope.launch {
            val xml = runCatching { CmsClient().raw(epgUrl) }.getOrNull()
            if (xml.isNullOrBlank()) {
                guideNote = "EPG 拉取失败：检查节目表地址"
                guide = EpgGuide.EMPTY
                return@launch
            }
            val parsed = EpgGuide.parse(xml)
            guide = parsed
            guideNote = if (parsed.isEmpty) {
                "EPG 已下载但没解析出节目（确认是 XMLTV 格式）"
            } else {
                ""
            }
        }
    }

    fun load() {
        if (liveUrl.isBlank()) {
            note = "还没配直播源：到设置里填 m3u 或 txt 地址"
            return
        }
        loading = true
        note = ""
        scope.launch {
            val text = runCatching { CmsClient().raw(liveUrl) }
                .getOrElse {
                    // 拉不到就用上次缓存的台，别把整页清空
                    note = if (channels.isNotEmpty()) {
                        "远程列表没拉到（${it.message}），先用上次缓存的 ${channels.size} 个频道"
                    } else {
                        "拉取直播源失败：${it.message}"
                    }
                    loading = false
                    return@launch
                }
            val parsed = LiveSource.parse(text)
            if (parsed.isNotEmpty()) {
                Store.saveLiveCache(context, text)
                channels = parsed
                group = parsed.first().group
                note = ""
            } else if (channels.isEmpty()) {
                note = "这个地址里没解析出频道（支持 m3u 与 TVBox txt 列表）"
            }
            loading = false
        }
        loadEpg()
    }

    LaunchedEffect(liveUrl, epgUrl) { load() }

    val groups = remember(channels, favs) {
        buildList {
            if (favs.isNotEmpty()) add("收藏")
            add("全部")
            channels.map { it.group }.distinct().forEach { add(it) }
        }
    }
    val visible = (when (group) {
        "收藏" -> channels.filter { it.url in favs }
        "全部" -> channels
        else -> channels.filter { it.group == group }
    })
        // 上次播不动的沉到最后：526 个频道里混着一堆死链，用户点十次才碰上一个能看的，
        // 这才是「直播页不好用」的真实原因。稳定排序（sortedBy 是稳定的），组内顺序不变。
        .sortedBy { if (it.url in badSet) 1 else 0 }

    fun play(channel: LiveChannel) {
        val intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, channel.url)
            putExtra(PlayerActivity.EXTRA_TITLE, channel.name)
            // 告诉播放器「这是直播频道」：播失败要把这条地址记成「不通」，下次排到最后
            putExtra(PlayerActivity.EXTRA_LIVE, true)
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
                text = when {
                    channels.isEmpty() -> "未加载"
                    guide.isEmpty && epgUrl.isNotBlank() -> "${channels.size} 个频道 · 节目单未就绪"
                    guide.isEmpty -> "${channels.size} 个频道 · 无节目单"
                    else -> "${channels.size} 个频道 · 节目单已加载"
                },
                color = TextDim, fontSize = 13.sp
            )
            Spacer(Modifier.weight(1f))
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.width(20.dp).height(20.dp), color = Gold, strokeWidth = 2.dp
                )
                Spacer(Modifier.width(10.dp))
            }
            if (badSet.isNotEmpty()) {
                Text("查出 ${badSet.size} 个上次不通", color = Color(0xFFE09A72), fontSize = 12.sp)
                TextButton(onClick = {
                    Store.clearLiveBad(context)
                    badSet = emptySet()
                    note = "已清空「上次不通」记录，526 个频道重新从第一条开始试"
                }) { Text("清空记录", color = TextDim, fontSize = 13.sp) }
                Spacer(Modifier.width(6.dp))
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

        if (note.isNotBlank() || guideNote.isNotBlank()) {
            Text(
                text = listOf(note, guideNote).filter { it.isNotBlank() }.joinToString("　"),
                color = Color(0xFFE09A72), fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = Ui.pagePad, vertical = 4.dp)
            )
        }

        if (visible.isEmpty() && !loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (liveUrl.isBlank()) "还没有直播源：可以直接用内置的公开列表，也能自己填 m3u" else "没有频道",
                        color = TextDim, fontSize = 15.sp
                    )
                    if (liveUrl.isBlank() || fetchingBuiltin) {
                        Spacer(Modifier.height(14.dp))
                        TextButton(onClick = { fillBuiltin() }, enabled = !fetchingBuiltin) {
                            Text(
                                if (fetchingBuiltin) "正在试公开直播源…" else "一键内置直播源（公开列表，免账号）",
                                color = Gold, fontSize = 15.sp
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = Ui.pagePad, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                // 同一路频道可能被多个源重复收录（url+name 完全相同），裸拼 key 会撞；带上下标兜住
                itemsIndexed(visible, key = { i, c -> "$i|${c.url}" }) { _, channel ->
                    val now = guide.current(channel.name, nowMs)
                    ChannelRow(
                        channel = channel,
                        now = now?.let { "${it.title}　${it.timeText}" }.orEmpty(),
                        starred = channel.url in favs,
                        hasGuide = !guide.isEmpty,
                        dim = channel.url in badSet,
                        onStar = {
                            val next = if (channel.url in favs) favs - channel.url else favs + channel.url
                            favs = next
                            Store.saveLiveFavorites(context, next)
                        },
                        onGuide = { sheetChannel = channel },
                        onPlay = { play(channel) }
                    )
                }
            }
        }
    }

    val sheet = sheetChannel
    if (sheet != null) {
        ProgramSheet(
            channel = sheet,
            programs = guide.forChannel(sheet.name),
            now = nowMs,
            onPlay = { play(sheet); sheetChannel = null },
            onClose = { sheetChannel = null }
        )
    }
}

@Composable
private fun ChannelRow(
    channel: LiveChannel,
    now: String,
    starred: Boolean,
    hasGuide: Boolean,
    /** 上次用这条地址播过、没播起来：灰一档并在名字后面标一句，别让用户反复点。 */
    dim: Boolean,
    onStar: () -> Unit,
    onGuide: () -> Unit,
    onPlay: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (focused) Color(0xFF24242C) else Color.Transparent)
            .clickable(onClick = onPlay)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (starred) "★" else "☆",
            color = if (starred) Gold else TextDim,
            fontSize = 15.sp,
            modifier = Modifier.width(28.dp).clickable(onClick = onStar)
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = if (dim) "${channel.name}　· 上次不通" else channel.name,
                color = if (dim) Color(0xFF9A8E7A) else TextMain,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (now.isNotBlank()) {
                Text(now, color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (hasGuide) {
            TextButton(onClick = onGuide) { Text("节目单", color = Gold, fontSize = 13.sp) }
        }
        Text(channel.group, color = TextDim, fontSize = 12.sp)
    }
}

/** 单频道节目单：今天这一串节目 + 当前进度，点「播放」直接看。 */
@Composable
private fun ProgramSheet(
    channel: LiveChannel,
    programs: List<com.cinewall.tv.data.EpgProgram>,
    now: Long,
    onPlay: () -> Unit,
    onClose: () -> Unit
) {
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .background(Color(0xF0141414), RoundedCornerShape(14.dp))
                .padding(20.dp)
                .heightIn(max = 520.dp)
        ) {
            Text(
                text = channel.name,
                color = Gold, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            if (programs.isEmpty()) {
                Text(
                    "这个频道没有节目单（EPG 里没有同名频道，或没配节目表地址）",
                    color = TextDim, fontSize = 13.sp
                )
            } else {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    programs.forEach { program ->
                        val live = program.isLive(now)
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (live) "▶" else " ",
                                color = Gold, fontSize = 12.sp, modifier = Modifier.width(18.dp)
                            )
                            Text(
                                text = program.timeText,
                                color = if (live) Gold else TextDim,
                                fontSize = 12.sp,
                                modifier = Modifier.width(96.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = program.title,
                                    color = if (live) Color(0xFFEDEDF2) else Color(0xFFC2C2CC),
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (live && program.desc.isNotBlank()) {
                                    Text(
                                        text = program.desc,
                                        color = TextDim, fontSize = 11.sp, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = onPlay) { Text("播放", color = Gold, fontSize = 14.sp) }
                TextButton(onClick = onClose) { Text("关闭", color = TextDim, fontSize = 14.sp) }
            }
        }
    }
}
