package com.mucar.player.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设计 Token v1（见 设计Token.md）。手机端统一引用，禁止各页硬编码。
 */
object MToken {
    // 颜色
    val Primary = Color(0xFF4A5FC1)
    val PrimaryDark = Color(0xFFA9B6FF)
    val SecLight = Color(0xFF6F768A)
    val SecDark = Color(0xFF8D94AB)
    val BgLight = Color(0xFFF6F7FB)
    val BgDark = Color(0xFF0D0F14)
    val GlassLight = Color(0xB3FFFFFF)   // 浅色玻璃 rgba(255,255,255,.72)
    val GlassDark = Color(0x0EFFFFFF)    // 深色玻璃 rgba(255,255,255,.055)

    // 圆角
    val RadiusXS = 11.dp
    val RadiusSM = 14.dp
    val RadiusMD = 15.dp
    val RadiusLG = 20.dp
    val RadiusXL = 22.dp
    val RadiusXXL = 28.dp
    val RadiusPill = 50.dp

    // 间距
    val SpaceTight = 7.dp
    val SpaceRow = 11.dp
    val SpaceBlock = 18.dp

    // 字号（sp）
    val Caption = 11.sp
    val Caption2 = 12.sp
    val Body = 13.sp
    val Subhead = 15.sp
    val Title = 19.sp
    val Display = 23.sp

    // 触控热区
    val TouchMin = 48.dp
    val ProgressBar = 32.dp
    val PlayButton = 56.dp
    val DockIcon = 24.dp
}

fun tokenRadius(dp: androidx.compose.ui.unit.Dp) = RoundedCornerShape(dp)
