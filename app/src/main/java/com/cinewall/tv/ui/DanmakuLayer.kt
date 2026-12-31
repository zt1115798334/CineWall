package com.cinewall.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.cinewall.tv.data.DanLine
import kotlin.math.abs

/**
 * 弹幕层：叠在视频画面之上、控制层之下。
 *
 * 位置只由播放进度决定（`posMs()`），所以暂停时弹幕会跟着冻住、拖动进度条会瞬间对上——
 * 和影视仓一样，弹幕是「时间轴上的东西」，不是独立动画。
 *
 * 行位按文本哈希固定分配，同一条弹幕不会在两条轨道间乱跳；渲染窗口只有 [now, now+速度]，
 * 一集几千条也只画当前屏上那十几条。
 */
@Composable
fun DanmakuLayer(
    lines: List<DanLine>,
    posMs: () -> Long,
    alpha: Float,
    textScale: Float,
    speedSec: Float,
    laneCount: Int,
    modifier: Modifier = Modifier
) {
    if (lines.isEmpty()) return
    val measurer = rememberTextMeasurer()
    // 文字宽度按「样式 + 文本」缓存：一集几千条弹幕，每帧重新测量会直接掉帧
    val cache = remember(lines.size, textScale) { HashMap<String, TextLayoutResult>() }
    // 重绘驱动：跟着屏幕刷新走
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { tick = it }
        }
    }

    val lanes = laneCount.coerceIn(2, 14)
    val speed = speedSec.coerceIn(5f, 18f)
    val scale = textScale.coerceIn(0.6f, 2.2f)
    val a = alpha.coerceIn(0.15f, 1f)

    Canvas(modifier) {
        // 读一下 tick，让 Canvas 每帧重组（否则只有数据变化才重绘）
        @Suppress("UNUSED_EXPRESSION") tick
        val now = posMs()
        val dur = speed * 1000f
        val style = TextStyle(fontSize = (17f * scale).sp, fontWeight = FontWeight.Medium)
        val laneH = size.height / lanes
        val edge = Color.Black.copy(alpha = a * 0.85f)
        for (l in lines) {
            val pass = now - l.atSec * 1000f
            if (pass < 0f || pass > dur) continue
            val layout = cache.getOrPut(l.text) { measurer.measure(l.text, style) }
            val w = layout.size.width.toFloat()
            // 从右边缘进场、左边缘出场
            val x = size.width - (pass / dur) * (size.width + w)
            val lane = abs(l.text.hashCode()) % lanes
            val y = lane * laneH + (laneH - layout.size.height) / 2f
            // 四向描边：白字压在亮画面上也看得清（影视仓/弹弹Play 客户端都是这个做法）
            drawText(layout, color = edge, topLeft = Offset(x - 1.5f, y - 1.5f))
            drawText(layout, color = edge, topLeft = Offset(x + 1.5f, y - 1.5f))
            drawText(layout, color = edge, topLeft = Offset(x - 1.5f, y + 1.5f))
            drawText(layout, color = edge, topLeft = Offset(x + 1.5f, y + 1.5f))
            drawText(
                layout,
                color = Color(0xFF000000L or l.color.toLong()).copy(alpha = a),
                topLeft = Offset(x, y)
            )
        }
    }
}
