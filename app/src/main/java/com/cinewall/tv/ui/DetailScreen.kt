package com.cinewall.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cinewall.tv.AppState
import com.cinewall.tv.Screen
import com.cinewall.tv.data.PlayParser

@Composable
fun DetailScreen(state: AppState) {
    val vod = state.current
    val site = state.currentSite
    if (vod == null || site == null) {
        state.navigate(Screen.Wall)
        return
    }

    BackHandler { state.navigate(Screen.Wall) }

    val lines = remember(vod.id, vod.playFrom, vod.playUrl) { PlayParser.lines(vod, site.api) }
    var lineIndex by remember(vod.id) { mutableStateOf(0) }
    val isFavorite = state.isFavorite(vod, site)
    val resumeEntry = state.historyFor(vod, site)

    Box(Modifier.fillMaxSize().background(Bg)) {
        // 沉浸式背景：优先 TMDB 横版剧照（增强服务提供），没有才退回竖版海报
        AsyncImage(
            model = vod.backdrop.ifBlank { vod.pic },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().blur(28.dp).alpha(0.5f)
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color(0xCC000000), Bg.copy(alpha = 0.92f), Bg)
                )
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    listOf(Color(0xB0000000), Color(0x66000000), Color(0x00000000))
                )
            )
        )

        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 36.dp)) {
            Row(Modifier.fillMaxWidth()) {
                AsyncImage(
                    model = vod.pic,
                    contentDescription = vod.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(196.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardBg)
                )
                Spacer(Modifier.width(28.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = vod.name,
                        color = TextMain,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(10.dp))
                    val meta = listOfNotNull(
                        vod.year.takeIf { it.isNotBlank() },
                        vod.area.takeIf { it.isNotBlank() },
                        vod.typeName.takeIf { it.isNotBlank() },
                        vod.score.takeIf { it.isNotBlank() }?.let { "评分 $it" }
                    ).joinToString("  ·  ")
                    if (meta.isNotBlank()) {
                        Text(meta, color = Gold, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    if (vod.actor.isNotBlank()) {
                        Text(
                            text = "主演：${vod.actor}",
                            color = TextDim,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        text = vod.content.ifBlank { "暂无简介" },
                        color = Color(0xFFC2C2CC),
                        fontSize = 13.sp,
                        lineHeight = 21.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill(if (isFavorite) "★ 已收藏" else "☆ 收藏") { state.toggleFavorite(vod, site) }
                        if (resumeEntry != null) {
                            Pill("▶ 继续 ${resumeEntry.progressText()}") { state.resume(resumeEntry) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            val selectedLine = lines.getOrNull(lineIndex) ?: lines.firstOrNull()
            if (selectedLine == null) {
                Text(
                    text = if (state.detailLoading) "正在拉取播放地址…" else "该条目没有可用播放线路",
                    color = TextDim,
                    fontSize = 14.sp
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    lines.forEachIndexed { index, line ->
                        LineChip(line.name, index == lineIndex) { lineIndex = index }
                    }
                }
                Spacer(Modifier.height(14.dp))
                LazyRow(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(selectedLine.episodes) { index, episode ->
                        EpisodeChip(episode.name) {
                            state.play(vod, site, selectedLine, lines.indexOf(selectedLine), episode, index)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LineChip(text: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val background = when {
        selected -> Gold
        focused -> Color(0xFF2C2C34)
        else -> Color(0xFF1B1B21)
    }
    val foreground = if (selected) Color(0xFF17130E) else Color(0xFFE0E0E8)
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text, color = foreground, fontSize = 13.sp)
    }
}

@Composable
private fun EpisodeChip(text: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused) Color(0xFF2C2C34) else Color(0xFF1B1B21))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            color = if (focused) Gold else Color(0xFFDADAE2),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
