package com.cinewall.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter

/**
 * 影视详情 / 选源页的沉浸式底子，做法照商业流媒体（Netflix、Apple TV+、Disney+）拆成三层：
 *
 * **① 氛围层（ambient）** 同一张图放大 1.18、重度模糊、提饱和，铺满整屏。
 *   它的作用不是"糊掉画面"，而是把整块屏幕染成这部电影的颜色——左边压字、右边透光，
 *   页面底色来自海报本身而不是一块死黑，商业app 那种"画面往外渗"的观感就来自这一层。
 *
 * **② 主体层（hero / poster）**
 *   - 有横版剧照：清晰剧照铺满，用横向渐变遮罩从左往右擦出来（左虚右实），
 *     再叠一道纵向渐隐，让画面上下都融进背景，不出硬边。
 *   - 只有竖版海报：右侧放一张清晰海报，但**四边全部渐隐**（见 [PosterHero]），
 *     海报化进氛围层、屏上不留直角边，不做"半张海报铺满 16:9"那种糊墙，
 *     也不做"贴着一张带投影的卡片"那种出戏感。
 *
 * **③ 遮罩层** 见 [CinematicScrim]：顶部压暗、底部渐入页面底色当"内容纸"，横向只压文字那一侧。
 *
 * 三层都跟着同一个 Ken Burns 缩放/视差位移走，所以层次之间不会错位。
 */
@Composable
fun CinematicBackdrop(
    model: Any?,
    /** 海报加载不出来时用的片名首字，卡片不会空成一块黑板 */
    name: String = "",
    modifier: Modifier = Modifier,
    posterMode: Boolean = false,
    /** 海报模式下是否真在右侧立那张卡；手机横屏高度不够，立卡会压住正文，由调用方关掉 */
    showPosterCard: Boolean = true,
    zoom: Float = 1f,
    stretchY: Float = 1f,
    translationY: Float = 0f,
    blurRadius: Dp = 30.dp,
    alpha: Float = 1f,
    /** 主体层从屏宽哪个位置开始由虚转实（0~1） */
    clearFrom: Float = 0.36f,
    /** 到这里完全清晰 */
    clearTo: Float = 0.94f
) {
    Box(modifier.fillMaxSize()) {
        // ① 氛围层
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            // 提饱和 + 压暗：模糊后的色块要"有颜色但不抢戏"
            colorFilter = ColorFilter.colorMatrix(
                ColorMatrix().apply { setToSaturation(1.45f) }
            ),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom * 1.18f
                    scaleY = zoom * 1.18f * stretchY
                    this.translationY = translationY
                    // 海报模式下氛围层压得更暗：背景若和海报一样亮，清晰那张就"浮"不出来
                    this.alpha = alpha * (if (posterMode) 0.68f else 0.85f)
                }
                .blur(blurRadius)
        )

        if (posterMode) {
            if (showPosterCard) {
                PosterHero(
                    model = model,
                    name = name,
                    zoom = zoom,
                    translationY = translationY,
                    alpha = alpha
                )
            }
        } else {
            HeroLayer(
                model = model,
                zoom = zoom,
                stretchY = stretchY,
                translationY = translationY,
                alpha = alpha,
                clearFrom = clearFrom,
                clearTo = clearTo
            )
        }
    }
}

/** 横版剧照：清晰画面**留着**，左半用横向渐变擦掉、上下用纵向渐变融进背景。 */
@Composable
private fun BoxScope.HeroLayer(
    model: Any?,
    zoom: Float,
    stretchY: Float,
    translationY: Float,
    alpha: Float,
    clearFrom: Float,
    clearTo: Float
) {
    AsyncImage(
        model = model,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = zoom
                scaleY = zoom * stretchY
                this.translationY = translationY
                this.alpha = alpha
            }
            // 离屏层：DstIn 只作用于本层，否则会把下层的氛围图一起擦掉
            .graphicsLayer { this.alpha = 0.999f }
            .drawWithContent {
                drawContent()
                // 横向：左侧全透明（露出氛围底 + 压字），右侧全实。
                // 多档过渡，避免 4 档渐变在大屏上出现色带。
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        (clearFrom * 0.55f) to Color.Transparent,
                        clearFrom to Color.Black.copy(alpha = 0.22f),
                        (clearFrom + clearTo) / 2f to Color.Black.copy(alpha = 0.72f),
                        clearTo to Color.Black,
                        1.00f to Color.Black
                    ),
                    blendMode = BlendMode.DstIn
                )
                // 纵向：顶部轻薄、底部渐淡，画面不要在屏幕边缘被切成直角
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = 0.72f),
                        0.12f to Color.Black,
                        0.72f to Color.Black,
                        0.92f to Color.Black.copy(alpha = 0.55f),
                        1.00f to Color.Black.copy(alpha = 0.12f)
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
    )
}

/**
 * 竖版海报：右侧一张清晰海报，**四周边缘全部渐隐**，直接化进氛围层。
 *
 * 关键取舍（0.30.2）：上一版把海报做成带投影和高光边的"卡片"，卡片是硬边的矩形，
 * 摆在整屏模糊画面上就像贴了张照片，和整体不协调。商业流媒体（Apple TV+ / Disney+）
 * 在海报页用的是**无缝融合**：海报左缘宽幅渐隐进背景、上下缘渐隐，屏上不留任何一条直角边，
 * 观感上"这张海报就是背景的一部分"，只有画面中央是清晰的。
 *
 * 所以这里不画投影、不描边、不切圆角，改用 DstIn 渐变把四边擦掉：
 * 左缘留出 34% 宽度做过渡（够宽才不会看出"竖线"），上下各留 12%，右缘只收 5% 收个口。
 */
@Composable
private fun BoxScope.PosterHero(
    model: Any?,
    name: String,
    zoom: Float,
    translationY: Float,
    alpha: Float
) {
    Box(
        Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(top = 10.dp, bottom = 10.dp)
    ) {
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                // 往右溢出屏幕：海报右缘直接出画，屏上就永远不会有"图到这儿为止"的竖切线
                .offset(x = 34.dp)
                .fillMaxHeight()
                .aspectRatio(2f / 3f)
                .graphicsLayer {
                    // 海报自己不做大幅缩放，否则人脸会被画布裁掉
                    scaleX = 1f + (zoom - 1f) * 0.25f
                    scaleY = 1f + (zoom - 1f) * 0.25f
                    this.translationY = translationY * 0.35f
                    this.alpha = alpha
                    // DstIn 只作用于本层，必须离屏合成，否则会把氛围层一起擦穿
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    // 左缘：宽幅渐隐，海报"化"进氛围层，不出竖直硬边
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.00f to Color.Transparent,
                            0.12f to Color.Black.copy(alpha = 0.06f),
                            0.24f to Color.Black.copy(alpha = 0.40f),
                            0.38f to Color.Black.copy(alpha = 0.86f),
                            0.46f to Color.Black,
                            0.86f to Color.Black,
                            0.92f to Color.Black.copy(alpha = 0.70f),
                            1.00f to Color.Transparent
                        ),
                        blendMode = BlendMode.DstIn
                    )
                    // 上下缘：渐隐，画面不在屏幕上下边被切成直角
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            0.05f to Color.Black.copy(alpha = 0.45f),
                            0.10f to Color.Black,
                            0.84f to Color.Black,
                            0.93f to Color.Black.copy(alpha = 0.55f),
                            1.00f to Color.Transparent
                        ),
                        blendMode = BlendMode.DstIn
                    )
                }
        ) {
            // 先垫首字占位：源站海报 404 时这一块不会空成黑板（图来了就盖住，故为装饰层）
            PosterFallback(name = name, decorative = true)
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // 轻提饱和：和上层模糊氛围拉开层次，海报不再"灰扑扑"
                colorFilter = ColorFilter.colorMatrix(
                    ColorMatrix().apply { setToSaturation(1.08f) }
                ),
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}


/**
 * 判定这一页该用「横版剧照」还是「竖版海报」构图。
 *
 * 光比较 `backdrop != pic` 不够：采集源很爱把同一张竖版海报同时填进两个字段，
 * 只是换个地址（甚至换个 CDN 参数），铺成 16:9 就成了一堵糊墙。
 * 所以直接量这张图本身有多宽——窄于 1.55 一律按海报构图。
 *
 * @param hint 上游已知"没有横版剧照"时直接给 true
 */
@Composable
fun rememberPosterMode(model: Any?, hint: Boolean = false): Boolean {
    if (hint) return true
    val painter = rememberAsyncImagePainter(model)
    val size = painter.intrinsicSize
    val aspect = if (size.height > 0.5f) size.width / size.height else 1.9f
    return aspect < 1.55f
}

/**
 * 遮罩层：顶部（返回、状态栏）压暗，底部渐入页面底色当"内容纸"，
 * 横向只压文字那一侧——右半边留给画面本身透光。
 *
 * @param hero 有横版剧照时左侧压得更重（画面亮），海报模式只轻压
 */
@Composable
fun CinematicScrim(hero: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        // 底部内容纸：把下面的列表"坐"在纯色上，滚动时文字始终干净。
        // 海报模式下轻压——否则整屏下半截连同右侧清晰海报一起被盖黑，海报就"糊"了。
        Box(
            Modifier.fillMaxSize().background(
                if (hero) {
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.46f to Color(0x1F0A0A0C),
                        0.68f to Color(0x8C0A0A0C),
                        0.84f to Bg.copy(alpha = 0.96f),
                        1.00f to Bg
                    )
                } else {
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.52f to Color(0x140A0A0C),
                        0.74f to Color(0x5C0A0A0C),
                        0.90f to Bg.copy(alpha = 0.72f),
                        1.00f to Bg.copy(alpha = 0.88f)
                    )
                }
            )
        )
        // 顶部：返回键那一条压暗，画面顶边不出亮带
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.00f to Color(0x8C000000),
                    0.14f to Color(0x33000000),
                    0.30f to Color.Transparent
                )
            )
        )
        // 左侧文字区
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0.00f to Color(if (hero) 0xA6000000 else 0x8A000000),
                    0.26f to Color(if (hero) 0x70000000 else 0x5C000000),
                    0.50f to Color(if (hero) 0x1F000000 else 0x14000000),
                    0.74f to Color.Transparent,
                    1.00f to Color.Transparent
                )
            )
        )
    }
}
