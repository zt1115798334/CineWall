package com.cinewall.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/**
 * 详情页 / 选源页共用的沉浸式背景：**左边糊、右边清楚，中间渐变过渡**。
 *
 * 为什么不一刀切地整屏模糊：整屏糊掉像"信号不好"，画面里的脸也认不出来。
 * 沉浸感靠的是同一张画面——文字那边虚、画面那边实，边界看不出是两块图拼的。
 * Compose 的 `Modifier.blur` 只有一个半径、做不了"左 24dp 右 0dp"，所以靠叠层：
 *
 * **横版剧照（hero 模式）**
 *  1. 底层整屏模糊，给左侧标题/简介垫背；
 *  2. 上层同一张图不模糊，用 DstIn 横向渐变把它从左往右擦出来。
 *  两层同源、同缩放同位移，接缝像素对齐，看不出拼贴。
 *
 * **只有竖版海报（poster 模式）**
 *  采集源大多只给 2:3 竖版海报，铺满 16:9 会把海报标题裁成一大块糊墙。所以换构图：
 *  整屏是重模糊的海报当氛围底，右侧按原比例立起一张清晰竖版海报（高度铺满、左缘渐隐）。
 *  左边文字、右边画面，才叫沉浸，而不是"糊墙"。
 *
 * @param model 图源
 * @param posterMode true = 用竖版海报构图（没有横版剧照时）
 * @param zoom Ken Burns 缩放；同源两层必须一致，否则接缝错位
 * @param stretchY 纵向额外拉伸（详情页留视差余量用）
 * @param translationY 视差位移
 * @param blurRadius 氛围层模糊半径
 * @param alpha 整层透明度（进场淡入）
 * @param clearFrom 横版模式下从哪开始由糊转清（0~1，相对屏宽）
 * @param clearTo 到这里完全清晰
 */
@Composable
fun CinematicBackdrop(
    model: Any?,
    modifier: Modifier = Modifier,
    posterMode: Boolean = false,
    zoom: Float = 1f,
    stretchY: Float = 1f,
    translationY: Float = 0f,
    blurRadius: Dp = 18.dp,
    alpha: Float = 1f,
    clearFrom: Float = 0.26f,
    clearTo: Float = 0.78f,
) {
    Box(modifier.fillMaxSize()) {
        // 氛围底：整屏模糊，左侧文字区的靠山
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
                    this.alpha = alpha * (if (posterMode) 0.72f else 1f)
                }
                .blur(if (posterMode) blurRadius + 10.dp else blurRadius)
        )
        if (posterMode) {
            PosterHero(
                model = model,
                // 海报是"立起来的一张整图"，不能跟着 Ken Burns 缩放：一放大人脸/标题就被裁掉
                zoom = 1f + (zoom - 1f) * 0.25f,
                translationY = translationY * 0.35f,
                alpha = alpha * 0.96f
            )
        } else {
            HeroClearLayer(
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

/** 横版剧照：清晰原图，用横向渐变从左往右擦出来（左边透出底下的糊图）。 */
@Composable
private fun BoxScope.HeroClearLayer(
    model: Any?,
    zoom: Float,
    stretchY: Float,
    translationY: Float,
    alpha: Float,
    clearFrom: Float,
    clearTo: Float,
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
            // 逼出一个离屏层：DstIn 只作用于本层内容，没有离屏层会把背景一起擦掉
            .graphicsLayer { this.alpha = 0.999f }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        clearFrom to Color.Transparent,
                        (clearFrom + clearTo) / 2f to Color.Black.copy(alpha = 0.55f),
                        clearTo to Color.Black,
                        1.00f to Color.Black
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
    )
}

/** 竖版海报：右侧按 2:3 原比例立起一张清晰海报，左缘渐隐进模糊的氛围底。 */
@Composable
private fun BoxScope.PosterHero(
    model: Any?,
    zoom: Float,
    translationY: Float,
    alpha: Float,
) {
    AsyncImage(
        model = model,
        contentDescription = null,
        // 用 Fit：采集源的海报不全是标准 2:3，Crop 会把边缘的人脸/片名裁掉
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .aspectRatio(2f / 3f)
            .padding(horizontal = 1.dp)
            .graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                this.translationY = translationY
                this.alpha = alpha
            }
            .graphicsLayer { this.alpha = 0.999f }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        0.16f to Color.Transparent,
                        0.46f to Color.Black,
                        1.00f to Color.Black
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
    )
}
