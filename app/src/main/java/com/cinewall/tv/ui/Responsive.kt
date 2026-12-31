package com.cinewall.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 低于这个宽度（归一后的 dp）切到紧凑布局：手机横屏约 640dp，电视 960dp 不触发。 */
const val COMPACT_WIDTH_DP = 760

/**
 * 当前窗口的显示度量。既给布局做分级，也给「资源设置」页的调试面板直接展示，
 * 出问题时用户把这一屏报上来就能定位（不用再靠 adb 猜密度）。
 */
@Immutable
data class UiMetrics(
    val pxWidth: Int,
    val pxHeight: Int,
    /** 系统原始上报的 dp 宽度（未做密度归一）。 */
    val rawWidthDp: Int,
    val rawHeightDp: Int,
    /** 密度归一后真正可用的 dp 空间，布局按它算。 */
    val widthDp: Int,
    val heightDp: Int,
    val density: Float,
    val fontScale: Float,
    val densityFactor: Float,
    val compactOverride: Boolean,
    /** 海报尺寸档（设置里的「图片尺寸」）：0.85 小 / 1 中 / 1.15 大，只缩放卡片，不动字号。 */
    val imageScale: Float = 1f
) {
    val compact: Boolean get() = compactOverride || widthDp < COMPACT_WIDTH_DP
    val landscape: Boolean get() = widthDp >= heightDp
    val tier: String
        get() = when {
            compactOverride -> "紧凑（手动强制）"
            widthDp < COMPACT_WIDTH_DP -> "紧凑（手机横屏）"
            else -> "影院（电视 / 平板）"
        }
}

val LocalUiMetrics = staticCompositionLocalOf {
    UiMetrics(1920, 1080, 960, 540, 960, 540, 2f, 1f, 1f, false, 1f)
}

/**
 * 尺寸令牌：所有页面只引用这里，不要在页面里写死 dp。
 * 紧凑档明显收窄边距和卡片，因为手机横屏只有 360dp 高，按电视的留白等于只能看到半行海报。
 */
object Ui {
    val metrics: UiMetrics @Composable get() = LocalUiMetrics.current
    val compact: Boolean @Composable get() = metrics.compact

    /** 页面左右安全边距（同时满足电视 5% overscan）。 */
    val pagePad: Dp @Composable get() = if (compact) 16.dp else 40.dp
    /** 页面上下内边距。 */
    val pagePadY: Dp @Composable get() = if (compact) 14.dp else 32.dp
    /** 页头行垂直内边距。 */
    val headerPadY: Dp @Composable get() = if (compact) 10.dp else 18.dp
    /** 影视墙/收藏横向卡片宽度。 */
    val rowCard: Dp @Composable get() = if (compact) 100.dp else 158.dp
    /** 栅格最小列宽（Adaptive 用它决定列数）。 */
    val gridMin: Dp @Composable get() = if (compact) 92.dp else 150.dp
    /**
     * 影视墙的最小列宽：首页一行要正好铺满一屏（不再横向滚动），
     * 用比栅格页更小的值换列数——平板/电视一屏排 7 张左右，纵向大约能看到两行半。
     */
    val wallMin: Dp @Composable get() = (if (compact) 84.dp else 112.dp) * metrics.imageScale
    /** 页头标题字号。 */
    val headerSp: TextUnit @Composable get() = if (compact) 19.sp else 26.sp
    /** 详情页主标题字号。 */
    val detailTitle: TextUnit @Composable get() = if (compact) 20.sp else 30.sp
    /** 详情页左右/上下内边距。 */
    val detailPadX: Dp @Composable get() = if (compact) 18.dp else 48.dp
    val detailPadY: Dp @Composable get() = if (compact) 14.dp else 36.dp
    /** 详情页左下角竖版海报。 */
    val detailPoster: Dp @Composable get() = if (compact) 108.dp else 196.dp
    /** 无剧照降级时右侧立着的清晰海报。 */
    val rightPoster: Dp @Composable get() = if (compact) 150.dp else 300.dp
    /** 无剧照时信息区要为空出来的右边缘预留多少。 */
    val rightReserve: Dp @Composable get() = if (compact) 196.dp else 360.dp
}
