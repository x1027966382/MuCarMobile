package com.mucar.player.ui.glass

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 三级降级的毛玻璃容器（借鉴 LMplayer 的 AdaptiveFrostedSurface 思路，
 * 但不引入 Kyant0/AndroidLiquidGlass 库、不依赖 AGSL，minSdk 26 全程可用）。
 *
 * - Tier 1（API 31+ 且非低内存且开关开）：原生 RenderEffect 实时模糊，背景虚化、子内容清晰。
 * - Tier 2/3（API 26~30 或低内存或开关关）：双色渐变亚克力 + 0.8dp 白色微光边框，
 *   纯合成层、0 CPU 逐帧开销，保证滚动/播放页 60fps。
 */
object GlassConfig {
    private const val PREFS = "mucar_ui"
    const val KEY_ENABLED = "glass_enabled"

    fun enabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /** 是否允许真模糊：API 31+ 且非低内存机。低内存以最大堆 < 192MB 或 ActivityManager 低内存档判断。 */
    fun canBlur(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return false
        if (!enabled(context)) return false
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
        if (maxHeapMb < 192) return false
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        return am?.isLowRamDevice != true
    }
}

@Composable
private fun rememberTier(): Int {
    val context = LocalContext.current
    return remember(context) { if (GlassConfig.canBlur(context)) 1 else 2 }
}

/**
 * 自适应毛玻璃底板。
 * @param tint 底板基色，通常传 MaterialTheme.colorScheme.surface 或背景色。
 */
@Composable
fun AdaptiveGlass(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    tint: Color = MaterialTheme.colorScheme.surface,
    blurRadius: Dp = 20.dp,
    contentOpacity: Float = 0.72f,
    content: @Composable BoxScope.() -> Unit,
) {
    when (rememberTier()) {
        1 -> Box(modifier = modifier.clip(shape)) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(tint.copy(alpha = contentOpacity))
                    .blur(blurRadius)
            )
            content()
        }
        else -> Box(
            modifier = modifier
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            tint.copy(alpha = 0.88f),
                            tint.copy(alpha = 0.96f),
                        )
                    )
                )
                .border(0.8.dp, Color.White.copy(alpha = 0.16f), shape)
        ) {
            content()
        }
    }
}

/** 滚动渐显的顶部玻璃栏：列表未滚动时透明，滚动后淡入玻璃。 */
@Composable
fun ProgressiveTopGlass(
    isScrolled: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.background,
    content: @Composable BoxScope.() -> Unit,
) {
    val alpha by animateFloatAsState(
        targetValue = if (isScrolled) 1f else 0f,
        animationSpec = tween(240),
        label = "top_glass_alpha",
    )
    Box(modifier) {
        if (alpha > 0.01f) {
            if (rememberTier() == 1) {
                Box(
                    Modifier
                        .matchParentSize()
                        .blur(16.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to tint.copy(alpha = 0.9f * alpha),
                                0.75f to tint.copy(alpha = 0.72f * alpha),
                                1f to Color.Transparent,
                            )
                        )
                )
            } else {
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to tint.copy(alpha = 0.96f * alpha),
                            0.7f to tint.copy(alpha = 0.86f * alpha),
                            1f to Color.Transparent,
                        )
                    )
                )
            }
        }
        content()
    }
}

/** 底部渐进虚化衬底：位于滚动内容与悬浮迷你条之间，避免内容被生硬截断。 */
@Composable
fun ProgressiveBottomScrim(
    modifier: Modifier = Modifier,
    height: Dp = 96.dp,
    tint: Color = MaterialTheme.colorScheme.background,
) {
    Box(modifier.fillMaxWidth().height(height)) {
        if (rememberTier() == 1) {
            Box(
                Modifier.matchParentSize().blur(18.dp).background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.4f to tint.copy(alpha = 0.5f),
                        1f to tint.copy(alpha = 0.95f),
                    )
                )
            )
        } else {
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.35f to tint.copy(alpha = 0.6f),
                        1f to tint.copy(alpha = 0.98f),
                    )
                )
            )
        }
    }
}
