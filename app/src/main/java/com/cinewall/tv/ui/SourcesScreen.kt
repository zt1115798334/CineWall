package com.cinewall.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.cinewall.tv.data.SourcedVod

/**
 * 聚合来源页（影视仓那条主线的第二级）。
 *
 * 影视仓的流程是「墙 → 点片 → 详情里选线路 → 选集 → 播」。CineWall 把「选线路」这一步
 * 提前成独立一页，并换成**跨站聚合**：点进来的那个源先摆在第一位（零等待），
 * 其余站点用同名判定在后台陆续补上，所以一页里能看见「这部片在几个源有」。
 *
 * 观感沿用详情页那一套：满屏剧照 + 双层遮罩 + 左侧信息流，不做列表页那种白底资料表。
 */
@Composable
fun SourcesScreen(state: AppState) {
    val vod = state.aggVod
    if (vod == null) {
        state.navigate(Screen.Wall)
        return
    }

    BackHandler { state.goBackFromSources() }

    val sources = state.aggSources
    val firstFocus = remember(vod.id) { FocusRequester() }
    // 只在进页时抢一次焦点：之后列表陆续长出新源，不能让焦点自己乱跳
    LaunchedEffect(vod.id) {
        if (sources.isNotEmpty()) runCatching { firstFocus.requestFocus() }
    }

    val entered by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(320, easing = LinearOutSlowInEasing),
        label = "sourcesIn"
    )
    val kenBurns = rememberInfiniteTransition(label = "sourcesKen")
    val zoom by kenBurns.animateFloat(
        initialValue = 1f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(16000, easing = LinearEasing), RepeatMode.Reverse),
        label = "sourcesZoom"
    )

    Box(Modifier.fillMaxSize().background(Bg)) {
        // ------------------------------------------------------------------ 背景
        // 来源页的背景要「看得见电影」，又不能盖住文字：30% 亮度 + 轻模糊刚好，
        // 比详情页再淡一点（这页信息量更大、停留时间更长）。
        AsyncImage(
            model = vod.backdrop.ifBlank { vod.pic },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = zoom; scaleY = zoom }
                .blur(if (vod.backdrop.isNotBlank()) 16.dp else 10.dp)
                .alpha(0.82f * entered)
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.00f to Color(0xA0000000),
                        0.40f to Color(0x4D101014),
                        1.00f to Bg
                    )
                )
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    listOf(Color(0xCC000000), Color(0x77000000), Color(0x14000000))
                )
            )
        )

        // ------------------------------------------------------------------ 内容
        Column(
            Modifier
                .fillMaxSize()
                .widthIn(max = 880.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = Ui.detailPadX, top = Ui.detailPadY, bottom = Ui.detailPadY, end = Ui.detailPadX)
        ) {
            // 平板是触屏，遥控有返回键但手指没有：给一个可点的返回口，别让人以为走进来了出不去
            Row(
                Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable { state.goBackFromSources() }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("‹", color = TextDim, fontSize = 16.sp)
                Text(" 返回", color = TextDim, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))

            Text(
                text = vod.name,
                color = TextMain,
                fontSize = Ui.detailTitle,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = (Ui.detailTitle.value * 1.2f).sp
            )

            val meta = listOfNotNull(
                vod.year.takeIf { it.isNotBlank() },
                vod.area.takeIf { it.isNotBlank() },
                vod.typeName.takeIf { it.isNotBlank() },
                vod.score.takeIf { it.isNotBlank() }?.let { "评分 $it" },
                vod.remarks.takeIf { it.isNotBlank() }
            )
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = meta.joinToString("   ·   "),
                    color = Gold,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (vod.content.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = vod.content,
                    color = Color(0xFFB9B9C6),
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                    maxLines = if (Ui.compact) 2 else 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("选择来源", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "   ${sources.size} 个 · ${state.aggNote}",
                    color = TextDim,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEachIndexed { index, item ->
                    SourceRow(
                        item = item,
                        index = index,
                        modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier
                    ) { state.chooseSource(item) }
                }
                if (state.aggSearching) {
                    Text(
                        text = "正在其他站点继续找…",
                        color = TextDim,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                    )
                }
            }
        }
    }
}

/** 一个源一张卡：站点名 + 类型徽标 + 本身备注 + 右侧箭头。焦点到位时描金边。 */
@Composable
private fun SourceRow(
    item: SourcedVod,
    index: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) Color(0xFF23232B) else CardBg.copy(alpha = 0.86f), label = "srcBg")
    val badge = if (item.site.isSpider) "SPIDER" else "HTTP"

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Gold else Color(0xFF262630),
                shape = RoundedCornerShape(10.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${index + 1}",
            color = if (focused) Gold else TextDim,
            fontSize = 13.sp,
            modifier = Modifier.padding(end = 10.dp)
        )
        // 源自己的封面：每个站给的图不一样（尺寸、水印、清晰度），有图才分得清谁是谁
        Box(
            Modifier
                .width(38.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(5.dp))
                .background(Color(0xFF101014))
        ) {
            if (item.vod.pic.isNotBlank()) {
                AsyncImage(
                    model = item.vod.pic,
                    contentDescription = item.vod.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.site.name,
                    color = TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = badge,
                    color = if (item.site.isSpider) Gold else Color(0xFF8FB9FF),
                    fontSize = 9.sp,
                    modifier = Modifier
                        .border(1.dp, if (item.site.isSpider) Gold.copy(alpha = 0.55f) else Color(0x558FB9FF), RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            val sub = listOfNotNull(
                item.vod.remarks.takeIf { it.isNotBlank() },
                item.vod.year.takeIf { it.isNotBlank() },
                item.vod.area.takeIf { it.isNotBlank() }
            ).joinToString(" · ")
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(sub, color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(text = "剧集", color = if (focused) Gold else TextDim, fontSize = 12.sp)
        Text(text = "  ›", color = if (focused) Gold else TextDim, fontSize = 14.sp)
    }
}
