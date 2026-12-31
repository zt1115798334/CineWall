package com.cinewall.tv.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

val Bg = Color(0xFF0A0A0C)
val CardBg = Color(0xFF17171C)
val Gold = Color(0xFFE8C67C)
val TextMain = Color(0xFFEDEDF2)
val TextDim = Color(0xFF9A9AA5)

private val CineWallColors = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF17130E),
    background = Bg,
    onBackground = TextMain,
    surface = CardBg,
    onSurface = TextMain,
    surfaceVariant = Color(0xFF232329),
    onSurfaceVariant = TextDim
)

/** 设计基准画布：1080p@320dpi 与 720p@tvdpi 归一后都是 960×540dp，所有尺寸都按它定。 */
private const val BASE_WIDTH_DP = 960f

@Composable
fun CineWallTheme(forceCompact: Boolean = false, imageScale: Float = 1f, content: @Composable () -> Unit) {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    // 部分盒子/电视在 4K 输出下仍上报 320dpi，dp 空间变成 1920×1080，整套 UI 视觉缩水一半。
    // 按 dp 宽度做密度归一：宽于基准就等比放大密度，把可用 dp 空间拉回 960 宽度。
    val factor = (config.screenWidthDp / BASE_WIDTH_DP).coerceIn(1f, 2f)
    val metrics = UiMetrics(
        pxWidth = config.screenWidthDp * config.densityDpi / 160,
        pxHeight = config.screenHeightDp * config.densityDpi / 160,
        rawWidthDp = config.screenWidthDp,
        rawHeightDp = config.screenHeightDp,
        widthDp = (config.screenWidthDp / factor).toInt(),
        heightDp = (config.screenHeightDp / factor).toInt(),
        density = density.density,
        fontScale = density.fontScale,
        densityFactor = factor,
        compactOverride = forceCompact,
        imageScale = imageScale.coerceIn(0.75f, 1.35f)
    )

    if (factor > 1.02f) {
        CompositionLocalProvider(
            LocalDensity provides Density(density.density * factor, density.fontScale),
            LocalUiMetrics provides metrics
        ) {
            Theme(content)
        }
    } else {
        CompositionLocalProvider(LocalUiMetrics provides metrics) {
            Theme(content)
        }
    }
}

@Composable
private fun Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = CineWallColors, typography = Typography(), content = content)
}
