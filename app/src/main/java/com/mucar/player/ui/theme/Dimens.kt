package com.mucar.player.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 全局设计常量（借鉴 LMplayer 的 7 级语义化规格，数值按本项目车载场景微调）。
 *
 * 目的：把散落在各页面里硬编码的字号 / 圆角 / 间距收敛到一处，
 * 后续逐页改造时统一引用，避免风格越改越散。
 */
object Dimens {
    // ---- 7 级语义字号 ----
    val PageTitle = 34.sp      // 页面主标题
    val SectionTitle = 22.sp   // 分区栏目标题
    val CardHeader = 17.sp     // 卡片标题 / 弹窗标题
    val ItemTitle = 17.sp      // 列表主项 / 歌曲名
    val Body = 15.sp         // 正文 / 网格卡片标题
    val Caption = 13.sp        // 辅助副标题 / 歌手信息
    val Badge = 10.5.sp        // 角标 / 音质徽章 / 时间戳

    // ---- 圆角（iOS 26：卡片 20 / 封面 12 / 悬浮全胶囊）----
    val RadiusSmall = 10.dp
    val RadiusMedium = 16.dp
    val RadiusLarge = 20.dp
    val RadiusXL = 28.dp
    val RadiusPill = 50.dp

    // ---- 间距 ----
    val SpaceXS = 4.dp
    val SpaceS = 8.dp
    val SpaceM = 16.dp
    val SpaceL = 24.dp

    // ---- 封面尺寸 ----
    val CoverLarge = 280.dp
    val CoverMedium = 90.dp
    val CoverSmall = 48.dp
}

/** 全局统一形状：消除直角与 Material3 默认小圆角带来的割裂感 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(Dimens.RadiusSmall),
    small = RoundedCornerShape(Dimens.RadiusSmall),
    medium = RoundedCornerShape(Dimens.RadiusMedium),
    large = RoundedCornerShape(Dimens.RadiusLarge),
    extraLarge = RoundedCornerShape(Dimens.RadiusXL),
)
