package com.mucar.player.ui.glass

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mucar.player.data.AlbumArtStore
import com.mucar.player.data.Song
import com.mucar.player.ui.theme.LocalAccent
import com.mucar.player.ui.theme.LocalIsDarkTheme
import io.github.fletchmckee.liquid.LiquidState
import io.github.fletchmckee.liquid.liquefiable
import io.github.fletchmckee.liquid.liquid
import io.github.fletchmckee.liquid.rememberLiquidState

/**
 * 3.0「流光沉浸」全局氛围层。
 *
 * 单一背景：当前封面高斯模糊铺满 + 取色光晕 + 缓慢流动的渐变遮罩。
 * 取代 2.x「播放页私有浅色磨砂 + 全局深色氛围」的双层冲突，全 App 背景连续统一。
 *
 * 玻璃已大幅弱化：本层仍是唯一 liquefiable 采样源，玻璃控件经 Glass.kt 预设
 * 对其轻微折射。liquid 节点层级铁律不变——采样源在底层，玻璃控件是兄弟节点。
 */
val LocalLiquidState = compositionLocalOf<LiquidState?> { null }

/** 提供液态玻璃状态；设置项可关闭（回退纯色）。 */
@Composable
fun ProvideLiquidGlass(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val enabled by rememberUpdatedState(GlassConfig.enabled(context))
    val state = rememberLiquidState()
    CompositionLocalProvider(LocalLiquidState provides (if (enabled) state else null)) {
        content()
    }
}

/**
 * 全局流光氛围背景。放在所有页面内容的最底层，作为唯一液化采样源。
 */
@Composable
fun AmbientBackdrop(
    song: Song?,
    modifier: Modifier = Modifier,
) {
    val state = LocalLiquidState.current
    val accent = LocalAccent.current
    val context = LocalContext.current
    var bitmap by remember(song?.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(song?.id) {
        bitmap = song?.let { AlbumArtStore.load(context, it) }
    }

    // 主题感知的底色：浅色主题用浅灰蓝作玻璃采样源，避免浅色界面配深色 Dock 的割裂
    val isDark = LocalIsDarkTheme.current
    val bgBase = if (isDark) Color(0xFF000000) else Color(0xFFFFFFFF)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBase)
            .then(if (state != null) Modifier.liquefiable(state) else Modifier),
    ) {
        Crossfade(targetState = bitmap, animationSpec = tween(800), label = "ambient") { bmp ->
            Box(modifier = Modifier.fillMaxSize()) {
                // 封面大图模糊铺底
                if (bmp != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        // Apple Music 风 v3：背景降饱和，氛围不抢主体
                        colorFilter = ColorFilter.colorMatrix(
                            ColorMatrix().apply { setToSaturation(0.55f) }
                        ),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.4f
                                scaleY = 1.4f
                                alpha = if (isDark) 0.38f else 0.16f
                                renderEffect = android.graphics.RenderEffect
                                    .createBlurEffect(72f, 72f, android.graphics.Shader.TileMode.CLAMP)
                                    .asComposeRenderEffect()
                            },
                    )
                }
                // 取色光晕 + 深色遮罩，保证前景文字对比度
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                if (isDark) listOf(
                                    accent.glow.copy(alpha = 0.30f),
                                    bgBase.copy(alpha = 0.88f),
                                    bgBase.copy(alpha = 0.96f),
                                ) else listOf(
                                    accent.glow.copy(alpha = 0.16f),
                                    bgBase.copy(alpha = 0.68f),
                                    bgBase.copy(alpha = 0.86f),
                                ),
                            ),
                        ),
                )
                // 顶部取色柔光，随呼吸缓慢移动，制造"流光"感
                val infinite = rememberInfiniteTransition(label = "glowFlow")
                val shift by infinite.animateFloat(
                    initialValue = 0f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(9000, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "glowShift",
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = (if (isDark) 0.13f else 0.08f) + shift * 0.06f }
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    accent.accent.copy(alpha = 0.26f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )
            }
        }
    }
}

/**
 * 兼容旧调用的玻璃 modifier（3.0 过渡期）。
 *
 * 参数已按「大幅弱化」收敛：低折射 / 低色散 / 低高光。
 * 后续各页面重做时会迁移到 ui.hig.GlassStyle 的语义预设。
 */
@Composable
fun Modifier.glass(
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.CircleShape,
    frost: androidx.compose.ui.unit.Dp = 8.dp,
    refraction: Float = 0.28f,
    curve: Float = 0.5f,
    edge: Float = 0.12f,
    tint: Color = Color.Unspecified,
    saturation: Float = 1.4f,
    dispersion: Float = 0.15f,
    fallbackColor: Color = Color.Unspecified,
): Modifier {
    val state = LocalLiquidState.current
    if (state == null) {
        return if (fallbackColor == Color.Unspecified) this
        else this.background(fallbackColor, shape)
    }
    return this.liquid(state) {
        this.shape = shape
        // 弱化：把传入的强参数按比例压低
        this.frost = frost
        this.refraction = refraction * 0.5f
        this.curve = curve
        this.edge = edge * 0.5f
        this.tint = if (tint == Color.Unspecified) Color.Unspecified
                    else tint.copy(alpha = minOf(1f, tint.alpha * 0.5f))
        this.saturation = saturation.coerceAtMost(1.25f)
        this.dispersion = dispersion * 0.3f
    }
}
