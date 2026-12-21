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
 * 3.0 统一玻璃语言：把 2.x 散落各处的 5 组玻璃参数收敛成两个语义预设。
 *
 * 用户选择「大幅弱化玻璃」——折射/色散/边缘高光都压低，只留轻微磨砂质感，
 * 主体观感交给封面流光背景。未开启液态玻璃或 state 缺失时回退到半透明纯色。
 */
object GlassStyle {
    val BarShape: Shape = RoundedCornerShape(22.dp)
    val CardShape: Shape = RoundedCornerShape(24.dp)

    /** 悬浮条：迷你播放条、播放页动作条 */
    @Composable
    fun Modifier.glassBar(
        shape: Shape = BarShape,
        tint: Color = Color.White,
        fallback: Color = MaterialTheme.colorScheme.surface,
    ): Modifier = glassPreset(
        shape = shape, frost = 6.dp, refraction = 0.12f, curve = 0.35f,
        edge = 0.06f, tint = tint.copy(alpha = 0.08f), saturation = 1.15f,
        dispersion = 0.05f, fallback = fallback.copy(alpha = 0.82f),
    )

    /** 悬浮卡片：队列、详情、设置分组卡 */
    @Composable
    fun Modifier.glassCard(
        shape: Shape = CardShape,
        tint: Color = Color.White,
        fallback: Color = MaterialTheme.colorScheme.surface,
    ): Modifier = glassPreset(
        shape = shape, frost = 8.dp, refraction = 0.14f, curve = 0.38f,
        edge = 0.07f, tint = tint.copy(alpha = 0.07f), saturation = 1.2f,
        dispersion = 0.06f, fallback = fallback.copy(alpha = 0.9f),
    )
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
