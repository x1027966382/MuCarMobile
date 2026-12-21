package com.mucar.player.audio

/**
 * 智能混音强度三档（纯逻辑，可单测）。
 *
 * 每档同时映射三件事，选档时由 ViewModel 一次写入：
 * - crossfadeSeconds：交叉时长（高级滑杆之后仍可单独改时长，曲线/门槛保留本档）；
 * - outExponent / inExponent：交叉曲线指数。淡出指数越大上一首退得越快，
 *   淡入指数越小下一首顶得越果断（等功率 sin/cos 的幂次修正）；
 * - minConfidence：节拍置信门槛。轻柔档门槛最高——对拍把握不大就回退普通交叉，
 *   不硬凑；强劲档门槛最低，尽量对拍切入。
 *
 * 标准档曲线介于旧普通交叉（1.6/1.0）与旧强曲线（2.4/0.65）之间。
 */
object AutoMixStrength {

    const val GENTLE = 0
    const val STANDARD = 1
    const val STRONG = 2

    data class Params(
        val level: Int,
        val label: String,
        val crossfadeSeconds: Int,
        val outExponent: Float,
        val inExponent: Float,
        val minConfidence: Float,
    )

    fun params(level: Int): Params = when (level.coerceIn(GENTLE, STRONG)) {
        GENTLE -> Params(GENTLE, "轻柔", crossfadeSeconds = 4, outExponent = 1.2f, inExponent = 1.0f, minConfidence = 0.30f)
        STRONG -> Params(STRONG, "强劲", crossfadeSeconds = 8, outExponent = 2.6f, inExponent = 0.6f, minConfidence = 0.15f)
        else -> Params(STANDARD, "标准", crossfadeSeconds = 6, outExponent = 1.8f, inExponent = 0.85f, minConfidence = 0.22f)
    }

    fun label(level: Int): String = params(level).label

    /** 当前交叉时长是否已被高级滑杆改离本档默认值（UI 提示「时长已手动调整」）。 */
    fun isDurationCustomized(level: Int, crossfadeSeconds: Int): Boolean =
        crossfadeSeconds != params(level).crossfadeSeconds
}
