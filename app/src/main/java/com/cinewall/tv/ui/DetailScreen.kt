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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cinewall.tv.AppState
import com.cinewall.tv.Screen
import com.cinewall.tv.data.PlayParser
import com.cinewall.tv.data.Store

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
    // 默认落到「能直接播」的那条线路上：采集源第一条往往是 `/share/<hash>` 分享页（HTML），
    // 选中它点播放只会黑屏，用户会以为 App 坏了。真能出片的通常是 `ffm3u8` 这类直链线路。
    // 线路默认选中优先级：① 这部片上次看的那条 → ② 上次用过的线路名（跨片记忆）
    // → ③ 第一条能直接播的（采集源第一条常是分享页 HTML，选中只会黑屏）→ ④ 第 0 条
    var lineIndex by remember(vod.id, site.key) {
        val resumeName = state.historyFor(vod, site)?.lineName.orEmpty()
        val lastName = state.lastLineName()
        val resumable = lines.indexOfFirst { it.name.isNotBlank() && it.name == resumeName }
        val remembered = lines.indexOfFirst { it.name.isNotBlank() && it.name == lastName }
        val playable = lines.indexOfFirst { line -> line.episodes.any { PlayParser.looksPlayable(it.url) } }
        val pick = listOf(resumable, remembered, playable).firstOrNull { it >= 0 } ?: 0
        mutableStateOf(pick)
    }
    val isFavorite = state.isFavorite(vod, site)
    val resumeEntry = state.historyFor(vod, site)
    // 采集源经常把 backdrop 直接填成 pic（同一张竖版海报），铺成 16:9 就是"糊墙"，
    // 这种情况当没有横版剧照处理，走海报构图。
    val backdropModel = vod.backdrop.ifBlank { vod.pic }
    val posterMode = rememberPosterMode(backdropModel, hint = vod.backdrop.isBlank())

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

    // 详情页的滚动位置要做背景视差（见下），所以得先把它提出来
    val scroll = rememberScrollState()

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        // 大屏（平板/电视）把信息块整体往下压一截，让上方留出"纯画面"，
        // 这是 Netflix 详情页最关键的构图：先给画面，再给字。手机横屏 360dp 高，压下去会挤掉选集，所以不压。
        val heroGap = if (Ui.compact || maxHeight < 520.dp) 0.dp else (maxHeight * 0.24f)
        // ---------------------------------------------------------------- 背景
        // 有横版剧照就铺剧照；没有（内置源大多只有竖版海报）就**把海报铺满整屏再重模糊**。
        // 早期做法是"海报留右侧、左边压暗放信息"——结果是右半屏空着、像资料页。
        // 现在整屏都是一张图，靠遮罩把文字区压下去，才接近 Netflix 那种"画面托着文字"的观感。
        // 左糊右清楚：文字压在左边糊掉的那半边，右边留给画面本身（见 ui/Backdrop.kt）。
        // 视差：内容往下翻时背景缓慢上移，露出画面别的部分；放大到 1.35 倍留出上下余量。
        CinematicBackdrop(
            model = backdropModel,
            name = vod.name,
            posterMode = posterMode,
            // 手机横屏（紧凑档）高度只有 360dp，右侧再立一张海报卡会把正文全压住
            showPosterCard = !Ui.compact,
            zoom = zoom,
            stretchY = 1.35f,
            translationY = -scroll.value * 0.28f,
            blurRadius = 34.dp,
            alpha = bgAlpha,
            clearFrom = 0.36f,
            clearTo = 0.95f
        )

        // 遮罩统一走 CinematicScrim：顶部压暗、底部内容纸、横向只压文字侧
        CinematicScrim(hero = !posterMode)

        // ---------------------------------------------------------------- 信息
        Column(
            Modifier
                // widthIn 在外层才真的限得住宽度（先 fillMaxHeight 之后 widthIn 对宽度无约束，行会铺满屏）
                // 大屏限一下文案宽度，否则 2200px 的屏幕上简介会拉成一整行、读不动
                // 海报构图时右侧立着清晰海报，文案栏收窄，别压到画面上
                .widthIn(max = if (posterMode && !Ui.compact) 620.dp else 760.dp)
                .fillMaxHeight()
                // 手机横屏只有 360dp 高，简介 + 收藏 + 线路 + 选集必然超出一屏，必须可滚（电视上一屏放得下，滚也不影响）
                .verticalScroll(scroll)
                // 用绝对边距而不是百分比；整屏都是背景图，所以右边不再给海报留位置
                .padding(
                    start = Ui.detailPadX, top = Ui.detailPadY, bottom = Ui.detailPadY,
                    end = Ui.detailPadX
                )
                .graphicsLayer {
                    alpha = contentAlpha
                    translationY = contentRise
                }
        ) {
            // Netflix 那一套阅读顺序：标题 → 元信息一行 → 主操作（播放为主）→ 辅料（海报/简介）
            if (heroGap > 0.dp) Spacer(Modifier.height(heroGap))
            Text(
                text = vod.name,
                color = TextMain,
                fontSize = Ui.detailTitle,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = (Ui.detailTitle.value * 1.2f).sp
            )

            val metaParts = listOfNotNull(
                vod.year.takeIf { it.isNotBlank() },
                vod.area.takeIf { it.isNotBlank() },
                vod.typeName.takeIf { it.isNotBlank() },
                vod.score.takeIf { it.isNotBlank() }?.let { "评分 $it" },
                selectedLine?.episodes?.takeIf { it.isNotEmpty() }?.let { "${it.size} 集" }
            )
            if (metaParts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = metaParts.joinToString("   ·   "),
                    color = Gold,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(18.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                // 主按钮：直接播第一集（有历史记录时优先续播）
                val playLabel = resumeEntry?.let { "▶ 继续观看" }
                    ?: selectedLine?.episodes?.firstOrNull()?.let { "▶ 播放 ${it.name}" }
                    ?: "▶ 播放"
                PlayButton(
                    text = playLabel,
                    modifier = if (lines.isNotEmpty()) Modifier.focusRequester(primaryFocus) else Modifier
                ) {
                    val line = selectedLine ?: return@PlayButton
                    if (resumeEntry != null) {
                        state.resume(resumeEntry)
                    } else {
                        val first = line.episodes.firstOrNull() ?: return@PlayButton
                        state.play(vod, site, line, lines.indexOf(line), first, 0)
                    }
                }
                if (resumeEntry != null && selectedLine?.episodes?.isNotEmpty() == true) {
                    Pill("⏮ 从头播放") {
                        val first = selectedLine.episodes.first()
                        state.play(vod, site, selectedLine, lines.indexOf(selectedLine), first, 0)
                    }
                }
                Pill(
                    if (isFavorite) "★ 已收藏" else "☆ 收藏",
                    modifier = if (lines.isEmpty()) Modifier.focusRequester(primaryFocus) else Modifier
                ) { state.toggleFavorite(vod, site) }
            }

            Spacer(Modifier.height(20.dp))

            // 背景那张是糊过的剧照/海报，**片子本身得有一张能看清的图**：
            // 左边竖版海报（清晰、带描边），右边主演 + 简介。这也正是影视仓详情页的读图顺序。
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // 海报与选源页共用 FilmPoster（尺寸、圆角、投影完全一致）；
                // 但海报构图时右侧那张大卡已经在展示画面了，这里就不再重复一张
                if (!posterMode || Ui.compact) FilmPoster(name = vod.name, pic = vod.pic, width = Ui.detailPoster)
                Column(Modifier.weight(1f)) {
                    // 现在是哪个源在放，也得写在明面上（聚合后同一部片可能来自不同站）
                    Text(
                        text = site.name + if (site.isSpider) "  ·  SPIDER" else "  ·  HTTP",
                        color = Gold.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (vod.actor.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "主演  ${vod.actor}",
                            color = TextDim,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        // 这个源的 detail 经常只回空壳（简介为空），
                        // 但选源页已经从别的站补到了剧情，直接借过来，别让用户看到"暂无简介"
                        text = vod.content.ifBlank { state.aggVod?.content.orEmpty() }.ifBlank { "暂无简介" },
                        color = Color(0xFFC6C6D0),
                        fontSize = 13.sp,
                        lineHeight = 21.sp,
                        maxLines = if (Ui.compact) 3 else 6,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            if (selectedLine == null) {
                // 一条线路都没有时给个出口：既能在本页直接换成别的站的可播源，
                // 也能退回去源页重挑（和影视仓「换源」两种走法一致）。
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (state.detailLoading) "正在拉取播放地址…" else "该源没有可用播放线路",
                        color = TextDim,
                        fontSize = 14.sp
                    )
                    if (!state.detailLoading && state.sourcesAvailable()) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "‹ 换个源试试",
                            color = Gold,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { state.backToSources() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                val alts = state.detailAlts
                val altNote = state.detailAltNote
                if (state.detailAltLoading || altNote.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = altNote,
                        color = if (alts.isEmpty()) TextDim else Gold,
                        fontSize = 12.sp
                    )
                }
                if (alts.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    // 主出口：不用先挑再点播放，一步换到能播的源并起播。
                    // 按钮旁边直接摆「会切成谁」的小卡（海报 + 站名 + 线路数），
                    // 否则用户只知道按下去会播，不知道播的是哪个源、哪条线。
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlayButton(text = "⚡ 自动换源播放", modifier = Modifier.focusRequester(primaryFocus)) {
                            state.autoPlayAlt()
                        }
                        MiniAltCard(alts.first())
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "其它可播源 · 点一下直接播",
                        color = TextDim,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    LazyRow(
                        contentPadding = PaddingValues(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(alts) { item ->
                            AltSourceCard(item) { state.autoPlayAlt(item) }
                        }
                    }
                }
            } else {
                // 饭太硬上花卷/多多/剧透这些站，线路上挂的是网盘指令（qsvip-/xfy-），
                // 只有登录夸克才换得出直链。以前这里一句提示都没有，用户只会看到播放一直转圈。
                val ctx = LocalContext.current
                val needQuark = remember(vod.id, lines.size, selectedLine.name) {
                    selectedLine.episodes.isNotEmpty() &&
                        selectedLine.episodes.none { PlayParser.looksPlayable(it.url) } &&
                        Store.quarkCookie(ctx).isBlank()
                }
                if (needQuark) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 10.dp)
                    ) {
                        Text(
                            "这条线路是网盘指令，要先登录夸克才能换出播放地址",
                            color = Color(0xFFE0C070),
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "去登录 ›",
                            color = Gold,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable {
                                runCatching {
                                    ctx.startActivity(
                                        android.content.Intent(ctx, com.cinewall.tv.NetdiskLoginActivity::class.java)
                                    )
                                }
                            }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (selectedLine.episodes.isEmpty()) "线路" else "选集",
                        color = TextDim,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.width(12.dp))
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
                }
                Spacer(Modifier.height(12.dp))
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

            // ------------------------------------------------------- 我的网盘（AList）
            // 站里的线路再多也有全废的时候，自己挂在 AList 上的片库是最后一道保险。
            // 以前只能在播放页「全部失败」之后被动兜底，这里给一个主动入口。
            if (state.alistReady()) {
                Spacer(Modifier.height(16.dp))
                LaunchedEffect(vod.id) { state.clearAlistHits(vod.name) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("我的网盘", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (state.alistSearching) "正在搜…" else "在 AList 片库里找这部片 ›",
                        color = Gold,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { state.searchAlist(vod.name) }
                    )
                }
                if (state.alistNote.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(state.alistNote, color = TextDim, fontSize = 11.sp)
                }
                if (state.alistHits.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    LazyRow(
                        contentPadding = PaddingValues(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(state.alistHits) { hit ->
                            AlistFileChip(hit.name) { state.playAlistFile(hit) }
                        }
                    }
                }
            }

            // ------------------------------------------------------------ 相关推荐
            // 看完一部能接着点，不必回墙上翻。先给「墙上同类型」的本地候选，
            // 该站分类页回来后再替换成更好的那一版（文案会说明来源）。
            val relatedList = state.related
            if (relatedList.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Text(
                    text = state.relatedNote.ifBlank { "同类型推荐" },
                    color = TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(relatedList) { item ->
                        PosterCard(
                            vod = item,
                            width = if (Ui.compact) 84.dp else 112.dp
                        ) {
                            state.openDetail(item, site, origin = Screen.Detail)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // 主操作按钮：Netflix 那种"白色/金色实心、比次要操作大一档"的存在感
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused) Color(0xFFF6DA92) else Gold)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 11.dp)
    ) {
        Text(
            text = text,
            color = Color(0xFF17130E),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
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

/**
 * 详情页里的「可播源」小卡：一张该源的剧照 + 站名 + 线路数。
 *
 * 用户提过「详情界面里也要有片源的图片」—— 影视仓的换源区就是带缩略图的，
 * 光给一行站名用户分不清哪个源画质好、有没有货。
 */
/**
 * 「将切到」的小卡：一张缩略海报 + 站名 + 线路数。
 *
 * 自动换源播放最容易让用户不放心的一点是「它自己挑了一个源」。
 * 把被选中的那个源先摆出来，按下去播的就是这张卡上的站，不用猜。
 */
@Composable
private fun MiniAltCard(item: com.cinewall.tv.data.SourcedVod) {
    val shot = item.vod.pic.ifBlank { item.vod.backdrop }
    val lineCount = remember(item.vod.id, item.site.key) {
        PlayParser.lines(item.vod, item.site.api).size
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xB314141A))
            .border(1.dp, Gold.copy(alpha = 0.42f), RoundedCornerShape(12.dp))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(66.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(Color(0xFF202028)),
            contentAlignment = Alignment.Center
        ) {
            if (shot.isNotBlank()) {
                AsyncImage(
                    model = shot,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    item.site.name.trim().take(1).ifBlank { "源" },
                    color = Color(0x66FFFFFF),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text("将切到", color = TextDim, fontSize = 10.sp)
            Text(
                item.site.name,
                color = TextMain,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp)
            )
            Spacer(Modifier.height(3.dp))
            Text(
                if (lineCount > 0) "$lineCount 条线路 · 可播" else "可播",
                color = Gold,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun AltSourceCard(item: com.cinewall.tv.data.SourcedVod, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "altScale")
    val borderColor = if (focused) Gold else Color(0x33FFFFFF)
    Column(
        modifier = Modifier
            .width(172.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(12.dp))
            .background(if (focused) Color(0xFF26262E) else Color(0xCC14141A))
            .border(if (focused) 2.dp else 1.dp, borderColor, RoundedCornerShape(12.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(8.dp)
    ) {
        val shot = item.vod.pic.ifBlank { item.vod.backdrop }
        if (shot.isBlank()) {
            // spider 站常常不给图：不要留一块死灰，用深色渐变 + 站名首字顶着，
            // 一排卡片高度、宽度都一致，看着才是一套东西。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(88.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(Color(0xFF2A2A33), Color(0xFF17171D))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.site.name.trim().take(1).ifBlank { "源" },
                    color = Color(0x66FFFFFF),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            AsyncImage(
                model = shot,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(88.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.site.name,
            color = TextMain,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        val lines = remember(item.vod.id, item.site.key) {
            PlayParser.lines(item.vod, item.site.api)
        }
        Text(
            text = if (lines.isNotEmpty()) "${lines.size} 条线路 · 点即播" else "点即播",
            color = Gold,
            fontSize = 11.sp,
            maxLines = 1
        )
    }
}

/** 网盘里的一个文件：名字太长，中段省略但保留扩展名与季集号。 */
@Composable
private fun AlistFileChip(name: String, onClick: () -> Unit) {
    Column(
        Modifier
            .widthIn(max = 300.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(CardBg)
            .border(1.dp, TextDim.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            name,
            color = TextMain,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text("点此播放", color = Gold, fontSize = 11.sp)
    }
}
