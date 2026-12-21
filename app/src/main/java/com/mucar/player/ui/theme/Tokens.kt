package com.mucar.player.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设计 Token v1（见 设计Token.md）。手机端统一引用，禁止各页硬编码。
 */
object MToken {
    // 颜色（iOS 27.2 Apple Music 黑白新品牌：红色退役，黑/白单色身份，
    // 仅标签栏选中态用蓝色，封面色只做氛围）
    val Accent = Color(0xFF000000)        // 单色品牌（浅色：黑）
    val AccentDark = Color(0xFFFFFFFF)    // 单色品牌（深色：白）
    val TabBlue = Color(0xFF007AFF)       // 标签栏选中蓝（浅色）
    val TabBlueDark = Color(0xFF0A84FF)   // 标签栏选中蓝（深色）
    val SwitchGreen = Color(0xFF34C759)   // iOS 开关绿（浅色）
    val SwitchGreenDark = Color(0xFF30D158)
    val Primary = Accent
    val PrimaryDark = AccentDark
    val LabelLight = Color(0xFF000000)
    val LabelDark = Color(0xFFFFFFFF)
    val SecLight = Color(0xFF8E8E93)      // 次级灰字
    val SecDark = Color(0xFF98989F)
    val BgLight = Color(0xFFFFFFFF)
    val GroupedLight = Color(0xFFF2F2F7)  // 分组背景/搜索框填充
    val BgDark = Color(0xFF000000)
    val GroupedDark = Color(0xFF1C1C1E)
    val SeparatorLight = Color(0xFFC6C6C8)
    val SeparatorDark = Color(0xFF38383A)
    val GlassLight = Color(0xD9FFFFFF)   // 浅色玻璃 rgba(255,255,255,.85)，仅悬浮元素
    val GlassDark = Color(0x14FFFFFF)    // 深色玻璃 rgba(255,255,255,.08)，仅悬浮元素

    // 圆角
    val RadiusXS = 8.dp
    val RadiusSM = 10.dp
    val RadiusMD = 14.dp
    val RadiusLG = 20.dp
    val RadiusXL = 22.dp
    val RadiusXXL = 28.dp
    val RadiusPill = 50.dp

    // 间距
    val SpaceTight = 7.dp
    val SpaceRow = 11.dp
    val SpaceBlock = 18.dp

    // 字号（sp）
    val Caption = 12.sp
    val Caption2 = 13.sp
    val Body = 15.sp
    val Subhead = 17.sp
    val Title = 22.sp
    val Display = 34.sp

    // 触控热区
    val TouchMin = 48.dp
    val ProgressBar = 32.dp
    val PlayButton = 56.dp
    val DockIcon = 24.dp
}

fun tokenRadius(dp: androidx.compose.ui.unit.Dp) = RoundedCornerShape(dp)
