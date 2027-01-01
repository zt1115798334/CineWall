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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import com.cinewall.tv.SourceDigest
import com.cinewall.tv.data.SourcedVod

/**
 * 选源页 = **电影详情 + 下方的源列表**（影视仓「点片 → 详情里挑源」那一步）。
 *
 * 0.11 之前这页只有一行片名和几个大卡，看着像"来源清单"而不是"这部电影"；
 * 现在上半部分是完整的详情：竖版海报 + 片名 + 元信息 + 主演 + 简介，
 * 下半部分才是源，而且每个源压成一行（约 40dp），一屏能看七八个，
 * 不用再一个个往下翻。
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
    // 同详情页：backdrop 与 pic 相同（源站把竖版海报同时填了两个字段）就不能当横版剧照用
    val backdropModel = vod.backdrop.ifBlank { vod.pic }
    val posterMode = rememberPosterMode(backdropModel, hint = vod.backdrop.isBlank())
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
        CinematicBackdrop(
            model = backdropModel,
            name = vod.name,
            posterMode = posterMode,
            // 手机横屏（紧凑档）高度只有 360dp，右侧再立一张海报卡会把正文全压住
            showPosterCard = !Ui.compact,
            zoom = zoom,
            blurRadius = 34.dp,
            alpha = entered,
            clearFrom = 0.38f,
            clearTo = 0.96f
        )
        // 和详情页同一套遮罩，两页观感一致
        CinematicScrim(hero = !posterMode)

        // ------------------------------------------------------------------ 内容
        Column(
            Modifier
                // widthIn 必须在外层：先 fillMaxSize 会把宽度钉死成满屏，后面的 widthIn 直接被忽略，
                // 这正是之前"字压在海报上"的根因。
                .widthIn(max = if (posterMode && !Ui.compact) 640.dp else 940.dp)
                .fillMaxHeight()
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
            Spacer(Modifier.height(8.dp))

            // -------------------------------------------------------- 详情区
            // 左海报 + 右文字：这是"这部电影"的落点，下面才是"在哪能看"
            Row(Modifier.fillMaxWidth()) {
                // 海报构图时右侧已经有那张大卡，左边再放一张小海报就是重复；
                // 只有横版剧照构图（右侧没有海报）才需要这张"能看清的图"。
                if (!posterMode || Ui.compact) {
                    FilmPoster(name = vod.name, pic = vod.pic, width = Ui.detailPoster)
                    Spacer(Modifier.width(16.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = vod.name,
                        color = TextMain,
                        fontSize = Ui.detailTitle,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = (Ui.detailTitle.value * 1.18f).sp
                    )
                    val meta = listOfNotNull(
                        // 采集源常把没有的评分为 0，别把它当真实评分显示
                        vod.score.takeIf { it.isNotBlank() && it != "0" && it != "0.0" }?.let { "评分 $it" },
                        vod.year.takeIf { it.isNotBlank() && it != "0" },
                        vod.area.takeIf { it.isNotBlank() },
                        vod.typeName.takeIf { it.isNotBlank() },
                        cleanRemarks(vod.remarks).takeIf { it.isNotBlank() }
                    )
                    if (meta.isNotEmpty()) {
                        Spacer(Modifier.height(7.dp))
                        Text(
                            text = meta.joinToString("   ·   "),
                            color = Gold,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (vod.actor.isNotBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = "主演  ${vod.actor}",
                            color = Color(0xFF9C9CAC),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (vod.director.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "导演  ${vod.director}",
                            color = Color(0xFF9C9CAC),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (vod.content.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = cleanIntro(vod.content),
                            color = Color(0xFFB9B9C6),
                            fontSize = 12.sp,
                            lineHeight = 19.sp,
                            maxLines = if (Ui.compact) 2 else 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("在哪里看", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "   ${sources.size} 个源 · ${state.aggNote}",
                    color = TextDim,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(8.dp))

            // -------------------------------------------------------- 源列表（一行一个）
            Text(
                "点「试看」或长按整行：先播 10 秒看画质，不用进详情再退出来",
                color = TextDim.copy(alpha = 0.8f),
                fontSize = 11.sp,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                sources.forEachIndexed { index, item ->
                    SourceRow(
                        item = item,
                        index = index,
                        digest = state.sourceDigests[item.site.key],
                        modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                        onLongClick = { state.previewSource(item) }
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
                // 站里再多源也可能会全废：自己片库的入口就摆在源列表正下方
                AlistSection(state, vod.id, vod.name)
            }
        }
    }
}

/**
 * 采集源喜欢把「没有信息」写成 `评分：0`，这行字对用户没有任何意义，
 * 还会让人以为这部片真的 0 分。只丢掉这种纯占位值，其它备注（更新至第 8 集等）原样保留。
 */
internal fun cleanRemarks(raw: String): String {
    val t = raw.trim()
    if (t.isEmpty()) return ""
    if (t.matches(Regex("""评分\s*[:：]?\s*0+(\.0+)?"""))) return ""
    return t
}

/**
 * 一个源一行（约 40dp）。
 *
 * 之前每个源都顶着 38dp 的小海报、两行文字，四个源就吃掉一屏；现在压成单行：
 * `序号 · 站点名 · SPIDER/HTTP · 本身备注 · ›`，靠站点名和徽标区分，够认了。
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun SourceRow(
    item: SourcedVod,
    index: Int,
    digest: SourceDigest? = null,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) Color(0xFF23232B) else CardBg.copy(alpha = 0.86f), label = "srcBg")
    val badge = if (item.site.isSpider) "SPIDER" else "HTTP"
    val sub = listOfNotNull(
        cleanRemarks(item.vod.remarks).takeIf { it.isNotBlank() },
        item.vod.year.takeIf { it.isNotBlank() && it != "0" },
        item.vod.area.takeIf { it.isNotBlank() }
    ).joinToString(" · ")

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Gold else Color(0xFF262630),
                shape = RoundedCornerShape(9.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "试看 10 秒"
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${index + 1}",
            color = if (focused) Gold else TextDim,
            fontSize = 12.sp,
            modifier = Modifier.width(20.dp)
        )
        // 站点名不强制撑满：徽标紧跟在名字后面，右侧留给「备注 / ›」，
        // 否则名字短的源（如「🐂【免费分享】🐂」）徽标会被推到最右边，读起来像表格。
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = item.site.name,
                color = TextMain,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = badge,
                color = if (item.site.isSpider) Gold else Color(0xFF8FB9FF),
                fontSize = 9.sp,
                modifier = Modifier
                    .border(
                        1.dp,
                        if (item.site.isSpider) Gold.copy(alpha = 0.55f) else Color(0x558FB9FF),
                        RoundedCornerShape(3.dp)
                    )
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        // 探路结果：3 线路 · 40 集 · 4K。探测不到就不显示，不占位
        if (digest != null) {
            val text = buildString {
                if (digest.lines > 0) append("${digest.lines} 线路")
                if (digest.episodes > 1) {
                    if (isNotEmpty()) append(" · ")
                    append("${digest.episodes} 集")
                }
                if (digest.quality.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(digest.quality)
                }
            }
            if (text.isNotBlank()) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = text,
                    color = if (digest.quality.isNotBlank()) Gold.copy(alpha = 0.92f) else TextDim,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // 手机横屏够窄了：这一列限宽，别把站点名挤成两个字
                    modifier = Modifier.widthIn(max = 112.dp)
                )
            }
        }
        if (sub.isNotBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = sub,
                color = TextDim,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp)
            )
        }
        // 试看：触摸屏点这里（长按整行也行）；遥控器上按住确认键同样能触发
        if (onLongClick != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = "试看",
                color = if (focused) Color(0xFF17130E) else Gold,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (focused) Gold else Gold.copy(alpha = 0.16f))
                    .clickable { onLongClick.invoke() }
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(text = "›", color = if (focused) Gold else TextDim, fontSize = 15.sp)
    }
}
