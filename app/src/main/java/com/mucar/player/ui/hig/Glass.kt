package com.mucar.player.ui.hig

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mucar.player.ui.glass.LocalLiquidState
import io.github.fletchmckee.liquid.liquid

/**
 * iOS 26 Liquid Glass 借鉴：玻璃只给真正悬浮的元素（标签栏、迷你播放条、
 * 搜索圆钮、播放页圆钮），且要明显——高模糊、边缘折射高光、饱和透色；
 * 普通卡片/列表一律实色，靠排版分层。无 Apple 素材，纯风格借鉴。
 */
object GlassStyle {
    val BarShape: Shape = RoundedCornerShape(50.dp) // 全胶囊
    val CardShape: Shape = RoundedCornerShape(18.dp)

    /** 悬浮条：底部 Dock、播放页底部图标行 */
    @Composable
    fun Modifier.glassBar(
        shape: Shape = BarShape,
        tint: Color = Color.White,
        fallback: Color = MaterialTheme.colorScheme.surface,
    ): Modifier = glassPreset(
        shape = shape, frost = 16.dp, refraction = 0.24f, curve = 0.45f,
        edge = 0.20f, tint = tint.copy(alpha = 0.10f), saturation = 1.35f,
        dispersion = 0.08f, fallback = fallback.copy(alpha = 0.72f),
    )

    /** 悬浮玻璃圆钮：搜索、播放页星标/更多/底部图标 */
    @Composable
    fun Modifier.glassCircle(
        tint: Color = Color.White,
        fallback: Color = MaterialTheme.colorScheme.surface,
    ): Modifier = glassBar(shape = androidx.compose.foundation.shape.CircleShape, tint = tint, fallback = fallback)

    /** 普通卡片：实色，不做玻璃（保留 API 名，调用方无需改） */
    @Composable
    fun Modifier.glassCard(
        shape: Shape = CardShape,
        tint: Color = Color.White,
        fallback: Color = MaterialTheme.colorScheme.surface,
    ): Modifier = this.background(fallback, shape)
}

@Composable
private fun Modifier.glassPreset(
    shape: Shape,
    frost: Dp,
    refraction: Float,
    curve: Float,
    edge: Float,
    tint: Color,
    saturation: Float,
    dispersion: Float,
    fallback: Color,
): Modifier {
    val state = LocalLiquidState.current
    if (state == null) return this.background(fallback, shape)
    return this.liquid(state) {
        this.shape = shape
        this.frost = frost
        this.refraction = refraction
        this.curve = curve
        this.edge = edge
        this.tint = tint
        this.saturation = saturation
        this.dispersion = dispersion
    }
}
