package com.cinewall.tv.data

import android.content.Context

/**
 * 解码方式。
 *
 * TVBox 系用户最常见的投诉不是「源不好」，而是「一播就黑屏」——老盒子硬解 H.265 花屏、
 * 部分片子的 4K 硬解直接黑，用户只能换片。影视仓的做法是给一个解码开关，我们照做：
 *  - [AUTO] 默认：ExoPlayer 首选硬解，失败自动回退软解（`enableDecoderFallback`）；
 *  - [HW] 优先硬解：只允许 hardware codec，省电、发热低，适合能跑的机器；
 *  - [SW] 强制软解：只用 `softwareOnly` 的 MediaCodec（Android 自带 c2.android.*），
 *    不引 ffmpeg 扩展（那会让包体涨 30MB），代价是 4K 软解可能掉帧，但**不会黑屏**。
 *
 * 过滤后没有可用 codec 时，播放页会退回完整列表——宁可硬解也别放不出画面。
 */
object Decode {
    const val AUTO = 0
    const val HW = 1
    const val SW = 2

    fun mode(context: Context): Int = Store.decodeMode(context)

    fun label(mode: Int): String = when (mode) {
        HW -> "优先硬解"
        SW -> "强制软解"
        else -> "自动（硬解失败回退软解）"
    }
}
