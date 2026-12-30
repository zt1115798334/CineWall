package com.cinewall.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cinewall.tv.AppState
import com.cinewall.tv.Screen
import com.cinewall.tv.data.PlayParser

/**
 * 沉浸式详情页。
 *
 * 三层观感：**满屏背景（横版剧照优先）+ 纵向/横向双遮罩 + 前景信息卡**。
 * 三条细节决定它像"影院页"而不是"资料页"：
 *  1. 有剧照时用 TMDB 横版剧照，并加 14s 一次的极慢 Ken Burns 微推（1.00 → 1.06），静止画面也有呼吸感；
 *  2. 没有剧照（未刮削条目 / 本地 CMS 模式）**不硬裁竖版海报铺 16:9**——那张图会被放大 4 倍再模糊，
 *     糊成一团灰。改为：海报整体压成低透明氛围底（只轻模糊），本体以卡片形式立在右侧，左侧照常压暗放信息；
 *  3. 进场分两段：背景 360ms 淡入，信息层延后 90ms 淡入并上浮 26dp，切换有"镜头推进"的层次。
 */
@Composable
fun DetailScreen(state: AppState) {
    val vod = state.current
    val site = state.currentSite
    if (vod == null || site == null) {
        state.navigate(Screen.Wall)
        return
    }

    BackHandler { state.goBackFromDetail() }

    val lines = remember(vod.id, vod.playFrom, vod.playUrl) { PlayParser.lines(vod, site.api) }
    var lineIndex by remember(vod.id) { mutableStateOf(0) }
    val isFavorite = state.isFavorite(vod, site)
    val resumeEntry = state.historyFor(vod, site)
    val hasBackdrop = vod.backdrop.isNotBlank()

    // 进场动画：背景先到位，信息层延后上浮
    var entered by remember(vod.id) { mutableStateOf(false) }
    LaunchedEffect(vod.id) { entered = true }
    val bgAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(360, easing = LinearOutSlowInEasing),
        label = "detailBg"
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(280, delayMillis = 90),
        label = "detailContent"
    )
    val contentRise by animateFloatAsState(
        targetValue = if (entered) 0f else 26f,
        animationSpec = tween(320, delayMillis = 90, easing = LinearOutSlowInEasing),
        label = "detailRise"
    )

    // Ken Burns：极慢的缩放往返，避免画面完全静止
    val kenBurns = rememberInfiniteTransition(label = "kenBurns")
    val zoom by kenBurns.animateFloat(
        initialValue = 1f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(14000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "zoom"
    )

    val selectedLine = lines.getOrNull(lineIndex) ?: lines.firstOrNull()
    val useEpisodeFocus = selectedLine?.episodes?.isNotEmpty() == true
    // 首焦：优先第一个选集（用户下一步就是选它），没有选集就落到第一个线路
    val primaryFocus = remember(vod.id) { FocusRequester() }
    LaunchedEffect(vod.id, lines.size, useEpisodeFocus) {
        if (lines.isEmpty()) return@LaunchedEffect
        runCatching { primaryFocus.requestFocus() }
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        // ---------------------------------------------------------------- 背景
        if (hasBackdrop) {
            AsyncImage(
                model = vod.backdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                    }
                    .blur(24.dp)
                    .alpha(0.55f * bgAlpha)
            )
        } else {
            // 竖版海报：淡成一团没有意义，压成氛围底 + 右侧立一张清晰海报
            AsyncImage(
                model = vod.pic,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                    }
                    .blur(10.dp)
                    .alpha(0.32f * bgAlpha)
            )
            AsyncImage(
                model = vod.pic,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = if (Ui.compact) 18.dp else 56.dp)
                    .width(Ui.rightPoster)
                    .aspectRatio(2f / 3f)
                    .graphicsLayer { alpha = 0.92f * bgAlpha }
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp))
            )
        }

        // ------------------------------------------------------------ 遮罩两层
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
                    listOf(Color(0xC8000000), Color(0x66000000), Color(0x00000000))
                )
            )
        )

        // ---------------------------------------------------------------- 信息
        Column(
            Modifier
                .fillMaxHeight()
                // 手机横屏只有 360dp 高，简介 + 收藏 + 线路 + 选集必然超出一屏，必须可滚（电视上一屏放得下，滚也不影响）
                .verticalScroll(rememberScrollState())
                // 用绝对边距而不是百分比：无剧照时右侧立着 300dp 海报（右缘 56dp），
                // 信息区让出 360dp 就永远不压图，且与屏幕宽窄无关。
                .padding(
                    start = Ui.detailPadX, top = Ui.detailPadY, bottom = Ui.detailPadY,
                    end = if (hasBackdrop) Ui.detailPadX else Ui.rightReserve
                )
                .graphicsLayer {
                    alpha = contentAlpha
                    translationY = contentRise
                }
        ) {
            Row(Modifier.fillMaxWidth()) {
                AsyncImage(
                    model = vod.pic,
                    contentDescription = vod.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(Ui.detailPoster)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardBg)
                )
                Spacer(Modifier.width(if (Ui.compact) 14.dp else 28.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = vod.name,
                        color = TextMain,
                        fontSize = Ui.detailTitle,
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
                        Pill(
                            if (isFavorite) "★ 已收藏" else "☆ 收藏",
                            modifier = if (lines.isEmpty()) Modifier.focusRequester(primaryFocus)
                            else Modifier
                        ) { state.toggleFavorite(vod, site) }
                        if (resumeEntry != null) {
                            Pill("▶ 继续 ${resumeEntry.progressText()}") { state.resume(resumeEntry) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            if (selectedLine == null) {
                Text(
                    text = if (state.detailLoading) "正在拉取播放地址…" else "该条目没有可用播放线路",
                    color = TextDim,
                    fontSize = 14.sp
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    lines.forEachIndexed { index, line ->
                        LineChip(
                            text = line.name,
                            selected = index == lineIndex,
                            modifier = if (index == 0 && !useEpisodeFocus) {
                                Modifier.focusRequester(primaryFocus)
                            } else Modifier
                        ) { lineIndex = index }
                    }
                }
                Spacer(Modifier.height(14.dp))
                LazyRow(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(selectedLine.episodes) { index, episode ->
                        EpisodeChip(
                            text = episode.name,
                            modifier = if (index == 0 && useEpisodeFocus) {
                                Modifier.focusRequester(primaryFocus)
                            } else Modifier
                        ) {
                            state.play(vod, site, selectedLine, lines.indexOf(selectedLine), episode, index)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LineChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val background = when {
        selected -> Gold
        focused -> Color(0xFF2C2C34)
        else -> Color(0xFF1B1B21)
    }
    val foreground = if (selected) Color(0xFF17130E) else Color(0xFFE0E0E8)
    Box(
        modifier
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
private fun EpisodeChip(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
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
