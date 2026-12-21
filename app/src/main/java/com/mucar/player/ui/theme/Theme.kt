package com.mucar.player.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mucar.player.ui.hig.CoverPalette

/**
 * 手机端主题（v1 · 设计 Token 冻结版）。
 *
 * 从车机版「强制深色」改为「浅色 + 深色」双体系，主色走 Token #4A5FC1，
 * 支持封面动态取色驱动强调色。themeMode：
 * 0 跟随系统（浅→浅色，深→深色），1 深色，2 纯黑（AMOLED 省电）。
 */
val LocalAccent = compositionLocalOf { CoverPalette.Default }

/** 当前是否深色主题；供全局氛围背景层据此切换浅/深底色，保证玻璃采样源与界面一致 */
val LocalIsDarkTheme = compositionLocalOf { true }

/** 设计 Token 主色（见 设计Token.md） */
val TokenPrimary = MToken.Accent
val TokenPrimaryDark = MToken.AccentDark
val TokenSecLight = MToken.SecLight
val TokenSecDark = MToken.SecDark
val TokenBgLight = MToken.BgLight
val TokenBgDark = MToken.BgDark

private fun schemeFor(accent: Color, glow: Color, dark: Boolean, pureBlack: Boolean) =
    if (dark) {
        darkColorScheme(
            primary = MToken.AccentDark,
            onPrimary = Color.White,
            primaryContainer = glow,
            onPrimaryContainer = Color.White,
            secondary = MToken.SecDark,
            onSecondary = Color.White,
            background = Color(0xFF000000),
            onBackground = Color(0xFFF2F3F7),
            surface = if (pureBlack) Color(0xFF0A0A0A) else MToken.GroupedDark,
            onSurface = Color(0xFFF2F3F7),
            surfaceVariant = if (pureBlack) Color(0xFF141418) else Color(0xFF2C2C2E),
            onSurfaceVariant = TokenSecDark,
            outline = MToken.SeparatorDark,
            outlineVariant = Color(0xFF2C2C2E),
            surfaceTint = Color.Transparent,
        )
    } else {
        lightColorScheme(
            primary = MToken.Accent,
            onPrimary = Color.White,
            primaryContainer = glow,
            onPrimaryContainer = Color.White,
            secondary = MToken.SecLight,
            onSecondary = Color.White,
            background = TokenBgLight,
            onBackground = MToken.LabelLight,
            surface = Color(0xFFFFFFFF),
            onSurface = MToken.LabelLight,
            surfaceVariant = MToken.GroupedLight,
            onSurfaceVariant = TokenSecLight,
            outline = MToken.SeparatorLight,
            outlineVariant = Color(0xFFE5E5EA),
            surfaceTint = Color.Transparent,
        )
    }

private val AppTypography = Typography(
    headlineLarge = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 41.sp, letterSpacing = (-0.5f).sp),
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp, letterSpacing = (-0.4f).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 19.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, lineHeight = 15.sp),
)

/**
 * @param accent 封面动态取色结果；由 AppRoot 取色后传入，驱动全局强调色。
 * @param themeMode 0 跟随系统，1 深色，2 纯黑。
 */
@Composable
fun MusicTheme(
    themeMode: Int = 2,
    dynamicColor: Boolean = false,
    accent: CoverPalette.Swatch = CoverPalette.Default,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        2 -> true
        1 -> true
        else -> systemDark
    }
    val pureBlack = themeMode == 2
    val scheme = schemeFor(accent.accent, accent.glow, dark, pureBlack)
    CompositionLocalProvider(LocalAccent provides accent, LocalIsDarkTheme provides dark) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = AppShapes,
            typography = AppTypography,
            content = content,
        )
    }
}
