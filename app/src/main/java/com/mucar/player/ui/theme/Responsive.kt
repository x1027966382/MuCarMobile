package com.mucar.player.ui.theme

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 响应式布局基础设施（2.2.0 / 小米15 / HyperOS / Android 17）。
 *
 * 采用「等效响应式断点」：读取窗口**实际容器尺寸**（LocalWindowInfo.containerSize），
 * 而非仅依赖 [androidx.compose.material3.windowsizeclass]，好处是：
 * - 分屏、自由窗口、折叠屏下拿到的是真实可用区域，布局不会假设写死的方向或宽度；
 * - 纯 Compose foundation，无需新增实验性依赖，构建更稳。
 *
 * 断点沿用 Material 规范的 600dp / 840dp。
 */

enum class WidthClass { Compact, Medium, Expanded }

data class DeviceProfile(
    val widthDp: Int,
    val heightDp: Int,
    val widthClass: WidthClass,
    val isLandscape: Boolean,
    /** 横屏且高度很矮（如车机 / 分屏半屏），需要更紧凑的专辑流布局 */
    val isShortHeight: Boolean,
) {
    companion object {
        const val COMPACT_BREAKPOINT = 600
        const val MEDIUM_BREAKPOINT = 840
        const val SHORT_HEIGHT_BREAKPOINT = 480
    }
}

/** 供各页面读取当前窗口断点；默认竖屏紧凑，避免未提供时崩溃。 */
val LocalDeviceProfile = compositionLocalOf<DeviceProfile> {
    DeviceProfile(
        widthDp = 400,
        heightDp = 800,
        widthClass = WidthClass.Compact,
        isLandscape = false,
        isShortHeight = false,
    )
}

@Composable
fun rememberDeviceProfile(): DeviceProfile {
    val density = LocalDensity.current
    val container = LocalWindowInfo.current.containerSize
    return remember(container, density) {
        val w = with(density) { container.width.toDp() }.value.toInt()
        val h = with(density) { container.height.toDp() }.value.toInt()
        DeviceProfile(
            widthDp = w,
            heightDp = h,
            widthClass = when {
                w >= DeviceProfile.MEDIUM_BREAKPOINT -> WidthClass.Expanded
                w >= DeviceProfile.COMPACT_BREAKPOINT -> WidthClass.Medium
                else -> WidthClass.Compact
            },
            isLandscape = w > h,
            isShortHeight = h < DeviceProfile.SHORT_HEIGHT_BREAKPOINT,
        )
    }
}

/**
 * HyperOS 顶部安全区：融合状态栏与挖孔/灵动岛Insets，保证播放页、歌词区、顶栏
 * 不被摄像头挖孔或灵动岛遮挡。statusBars 与 displayCutout 取并集，取较大值。
 *
 * @param extra 额外留白（dp）。默认 0；如真机上灵动岛仍压住内容，可传 4.dp 微调。
 */
@Composable
fun Modifier.hyperOsTopSafe(extra: Dp = 0.dp): Modifier {
    val density = LocalDensity.current
    // getTop 为 @Composable，需在 composable 作用域内调用
    val statusTopPx = WindowInsets.statusBars.getTop(density)
    val cutoutTopPx = WindowInsets.displayCutout.getTop(density)
    val safeTop = with(density) { maxOf(statusTopPx, cutoutTopPx).toDp() } + extra
    return this.padding(top = safeTop)
}

/**
 * 等宽数字格式化：分钟固定补零到两位，秒两位，保证秒数跳动时字符串宽度恒定，
 * 用于灵动岛 / 超级岛的时间计数，避免岛体尺寸抖动。
 * - 0:05    -> "00:05"
 * - 12:34   -> "12:34"
 * - 1:02:03 -> "1:02:03"
 */
fun formatDurationTabular(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

/** 等宽数字字体特性：OpenType 'tnum'，让 0-9 每个字形占同一宽度。 */
const val TABULAR_NUM_FONT_FEATURE = "tnum"
