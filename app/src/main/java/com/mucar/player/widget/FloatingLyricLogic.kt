package com.mucar.player.widget

/** 悬浮歌词双形态纯逻辑（可单测）：桌面卡 / 状态栏条的参数归一与颜色计算。 */
object FloatingLyricLogic {
    const val MODE_CARD = 0
    const val MODE_STATUS_BAR = 1

    const val BG_DARK = 0
    const val BG_LIGHT = 1
    const val BG_NONE = 2

    const val ALIGN_LEFT = 0
    const val ALIGN_CENTER = 1
    const val ALIGN_RIGHT = 2

    fun normalizeMode(v: Int): Int = if (v == MODE_STATUS_BAR) MODE_STATUS_BAR else MODE_CARD
    fun normalizeBg(v: Int): Int = v.coerceIn(BG_DARK, BG_NONE)
    fun normalizeAlign(v: Int): Int = v.coerceIn(ALIGN_LEFT, ALIGN_RIGHT)
    fun normalizeFontSp(v: Int): Int = v.coerceIn(11, 26)
    fun normalizeAlpha(v: Int): Int = v.coerceIn(0, 100)
    fun normalizeTopOffsetDp(v: Int): Int = v.coerceIn(0, 160)

    /** 底色 ARGB：alphaPercent 0..100；无底色恒透明。 */
    fun backgroundArgb(bg: Int, alphaPercent: Int): Int {
        if (normalizeBg(bg) == BG_NONE) return 0
        val alpha = normalizeAlpha(alphaPercent) * 255 / 100
        val rgb = if (normalizeBg(bg) == BG_LIGHT) 0xF5F5F7 else 0x14102B
        return (alpha shl 24) or rgb
    }

    /** 文字色：浅底深字、深底/无底浅字（无底靠阴影保证可读）。 */
    fun textArgb(bg: Int): Int =
        if (normalizeBg(bg) == BG_LIGHT) 0xFF1C1C1E.toInt() else 0xFFEDEAF6.toInt()

    fun subTextArgb(bg: Int): Int =
        if (normalizeBg(bg) == BG_LIGHT) 0xFF6E6E73.toInt() else 0xFF9A96AE.toInt()

    /** 卡片拖动位置钳制在屏幕内（留边距防拖丢）。 */
    fun clampPosition(x: Int, y: Int, screenW: Int, screenH: Int): Pair<Int, Int> {
        val maxX = (screenW - 80).coerceAtLeast(0)
        val maxY = (screenH - 80).coerceAtLeast(0)
        return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
    }
}
