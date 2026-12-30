package com.cinewall.tv.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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

@Composable
fun CineWallTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = CineWallColors, typography = Typography(), content = content)
}
