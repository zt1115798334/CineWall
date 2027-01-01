package com.cinewall.tv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cinewall.tv.data.Vod

/**
 * 海报卡：影视墙、分类页、搜索结果三处共用，保证视觉与焦点行为一致。
 * [width] 传 null 表示「铺满单元格」——栅格页用它，避免固定宽度在窄屏溢出、
 * 在超宽屏留出大片空档；横向滚动行里仍传固定宽度（LazyRow 需要确定尺寸）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    vod: Vod,
    modifier: Modifier = Modifier,
    width: Dp? = 158.dp,
    /**
     * 长按动作（可空）。影视仓那种「长按海报直接收藏/删记录」就是它，
     * 不传就是纯点击，行为和老版本一模一样。
     * 注意它必须排在 [onClick] 前面：尾随 lambda 绑的是最后一个参数，
     * 放到后面会把现有的 `PosterCard(...) { … }` 全绑到长按上（编译直接报 onClick 缺失）。
     */
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (focused) 1.08f else 1f, label = "posterScale")

    // 图上哪来：自己的 pic 优先，空/坏就回海报库按片名取一张（库有更新会自动重算）。
    // 都不行就喊一声让后台去补 —— 这样「继续观看」里那张只有首字的卡也会自己长出封面，
    // 不用等用户把这部片在墙上再刷一遍。
    val posterTick = com.cinewall.tv.data.PosterStore.version
    val pic = remember(vod.pic, vod.name, posterTick) {
        com.cinewall.tv.data.PosterStore.resolve(vod.name, vod.pic)
    }
    LaunchedEffect(pic.isBlank(), vod.name) {
        if (pic.isBlank() && vod.name.isNotBlank()) {
            runCatching { com.cinewall.tv.data.PosterStore.request?.invoke(vod) }
        }
    }

    // 遥控器长按：combinedClickable 只认触摸，电视上按住 OK 只会当普通点击，
    // 「长按海报直接收藏」在盒子/电视上等于没做。这里自己计时：按下 0.5 秒算长按，
    // 长按已经触发就把抬键吃掉，免得松手时又当成一次点击跳进详情。
    val holdScope = rememberCoroutineScope()
    var holdStart by remember { mutableStateOf(0L) }
    var holdFired by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .then(if (width == null) Modifier.fillMaxWidth() else Modifier.width(width))
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (onLongPress == null) return@onPreviewKeyEvent false
                val isCenter = event.key == Key.DirectionCenter ||
                    event.key == Key.Enter || event.key == Key.NumPadEnter
                if (!isCenter) return@onPreviewKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        val cb = onLongPress
                        // 第一条路：遥控器按住不放，系统开始连发 KeyDown（repeatCount>0），
                        // 这就说明用户是在长按而不是点一下 —— 直接判成长按。
                        if (event.nativeKeyEvent.repeatCount > 0) {
                            if (!holdFired) {
                                holdFired = true
                                holdStart = 0L
                                runCatching { cb() }
                            }
                            return@onPreviewKeyEvent false
                        }
                        // 第二条路：只发了一次 KeyDown（触摸/部分遥控器），靠 500ms 计时判断
                        if (holdStart == 0L) {
                            holdStart = System.currentTimeMillis()
                            holdFired = false
                            holdScope.launch {
                                delay(500)
                                if (holdStart != 0L && !holdFired) {
                                    holdFired = true
                                    runCatching { cb() }
                                }
                            }
                        }
                        false
                    }
                    KeyEventType.KeyUp -> {
                        holdStart = 0L
                        if (holdFired) {
                            holdFired = false
                            true // 吃掉抬键：不要再多跳一次详情
                        } else false
                    }
                    else -> false
                }
            }
            .scale(scale)
            .clip(RoundedCornerShape(10.dp))
            .background(CardBg)
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) Gold else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress
            )
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Color(0xFF101014))) {
            // 底层永远先铺一张占位：pic 为空、或者图床 403/超时，露出来的也是「片名首字 + 暗渐变」，
            // 而不是一块纯黑——一整面墙几十个黑格子看起来就像 App 挂了。
            PosterFallback(vod.name)
            if (pic.isNotBlank()) {
                AsyncImage(
                    model = pic,
                    contentDescription = vod.name,
                    contentScale = ContentScale.Crop,
                    // 图「有地址但拉不动」（图床 403、地址过期）时记一笔：
                    // 下一轮重算墙会把这张当没有，交给海报补全重新找一张，
                    // 而不是让这张卡永远停在首字占位上。
                    onError = {
                        com.cinewall.tv.data.PosterStore.markBad(
                            com.cinewall.tv.data.Aggregator.nameKey(vod.name)
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            // 聚合行专用角标：这个片子有几个站能看。少于两源不标（标「1 源」是废话）
            if (vod.sourceCount > 1) {
                Text(
                    text = "${vod.sourceCount} 源",
                    color = Color(0xFF1A1206),
                    fontSize = 10.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(Gold.copy(alpha = 0.92f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
            // 「评分：0」是采集源的占位值，摆在墙上只会让人以为这部片真 0 分
            val badge = cleanRemarks(vod.remarks)
            if (badge.isNotBlank()) {
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .background(Color(0x99000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = com.cinewall.tv.data.Aggregator.cleanName(vod.name),
            color = TextMain,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 9.dp)
        )
    }
}

/**
 * 简介去重：有些采集源把同一段剧情写了两遍（真机「三国第一部：争洛阳」整段出现了两次），
 * 详情页一眼就是「这段我读过了」。两半完全一样就只留一半，差一点点就不动它。
 */
fun cleanIntro(text: String): String {
    val t = text.trim()
    if (t.length < 60) return t
    val half = t.length / 2
    val a = t.substring(0, half).trim()
    val b = t.substring(half).trim()
    return if (a.equals(b, ignoreCase = true)) a else t
}

/** 通用胶囊按钮：站点切换、分类切换都用它。 */
@Composable
fun Pill(text: String, selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val background = when {
        selected -> Gold
        focused -> Color(0xFF2C2C34)
        else -> Color(0xFF1B1B21)
    }
    val foreground = if (selected) Color(0xFF17130E) else Color(0xFFDADAE2)
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text, color = foreground, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * 海报占位：取片名里第一个有意义的字符放中央，配一层从深到浅的竖渐变。
 * 作用不是好看，而是把「没图」和「加载失败」都变成可辨认的东西——
 * 用户在墙上滚几十屏时，能靠首字认出是哪部片，也知道这里本来该有个封面。
 */
@Composable
fun PosterFallback(name: String, decorative: Boolean = false, modifier: Modifier = Modifier) {
    val ch = name.trim().firstOrNull { !it.isWhitespace() }?.toString() ?: "·"
    BoxWithConstraints(
        modifier = modifier
            // 垫在图下面用的那几处，占位本身永远看不见（真图盖在上面），
            // 留着它只会让读屏/无障碍 dump 里多出一行「士」「暂无海报」——
            // 真机上排查功能时就被这行误导成「详情页有张没图的海报」。
            .then(
                if (decorative) Modifier.clearAndSetSemantics { } else Modifier
            )
            .fillMaxSize()
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color(0xFF1D1D25), Color(0xFF0C0C10))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        // 首字大小跟着容器走：墙上小卡片是小字，详情页那张大海报就是大字，
        // 同一套占位在两种尺寸下都不会"I 一块黑底上浮着一个小点"。
        val short = minOf(maxWidth, maxHeight).value
        val fontSize = (short * 0.40f).coerceIn(22f, 92f)
        Text(
            text = ch,
            color = Gold.copy(alpha = 0.52f),
            fontSize = fontSize.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
        )
        if (short > 260f) {
            Text(
                text = "暂无海报",
                color = TextDim.copy(alpha = 0.55f),
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp)
            )
        }
    }
}

/**
 * 影视详情 / 选源页左上角那张竖版海报：**两个页面共用这一个组件**，
 * 尺寸都吃 `Ui.detailPoster`，所以来回切换不会忽大忽小。
 *
 * 和墙上卡片不同，这张是要"端起来"的：14dp 圆角 + 34dp 投影 + 一道 1dp 高光描边，
 * 商业app（Apple TV / 爱奇艺）详情页的海报都是这种"有厚度的纸"质感。
 */
@Composable
fun FilmPoster(name: String, pic: String, width: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .width(width)
            .aspectRatio(2f / 3f)
            .shadow(30.dp, RoundedCornerShape(14.dp), clip = false)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF15151B))
            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(14.dp))
    ) {
        // 占位垫在底下：图挂了也能认出是哪部片，不会留下一块黑（有图时被盖住，故为装饰层）
        PosterFallback(name, decorative = true)
        if (pic.isNotBlank()) {
            AsyncImage(
                model = pic,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
