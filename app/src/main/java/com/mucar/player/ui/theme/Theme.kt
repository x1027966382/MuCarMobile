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
val TokenPrimary = Color(0xFF4A5FC1)
val TokenPrimaryDark = Color(0xFFA9B6FF)
val TokenSecLight = Color(0xFF6F768A)
val TokenSecDark = Color(0xFF8D94AB)
val TokenBgLight = Color(0xFFF6F7FB)
val TokenBgDark = Color(0xFF0D0F14)

private fun schemeFor(accent: Color, glow: Color, dark: Boolean, pureBlack: Boolean) =
    if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = glow,
            onPrimaryContainer = Color.White,
            secondary = accent.copy(alpha = 0.85f),
            onSecondary = Color.White,
            background = if (pureBlack) Color(0xFF000000) else Color(0xFF141821),
            onBackground = Color(0xFFF2F3F7),
            surface = if (pureBlack) Color(0xFF0A0A0A) else Color(0xFF161A24),
            onSurface = Color(0xFFF2F3F7),
            surfaceVariant = if (pureBlack) Color(0xFF141418) else Color(0xFF222228),
            onSurfaceVariant = TokenSecDark,
            outline = Color(0xFF3A3A40),
            outlineVariant = Color(0xFF26262B),
            surfaceTint = Color.Transparent,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = glow,
            onPrimaryContainer = Color(0xFF101A33),
            secondary = accent.copy(alpha = 0.85f),
            onSecondary = Color.White,
            background = TokenBgLight,
            onBackground = Color(0xFF1A1C24),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF1A1C24),
            surfaceVariant = Color(0xFFE8EAF2),
            onSurfaceVariant = TokenSecLight,
            outline = Color(0xFFC9CDD8),
            outlineVariant = Color(0xFFDDE0EA),
            surfaceTint = Color.Transparent,
        )
    }

private val AppTypography = Typography(
    headlineLarge = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp, letterSpacing = (-0.5f).sp),
    headlineMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
    headlineSmall = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp),
    titleLarge = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 19.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp),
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
