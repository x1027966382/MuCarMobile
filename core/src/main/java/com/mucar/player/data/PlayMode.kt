package com.mucar.player.data

/**
 * 播放循环模式的纯逻辑（与 Media3 Player.REPEAT_MODE_* 取值一致）：
 * OFF=0（顺序）、ONE=1（单曲循环）、ALL=2（列表循环）。
 *
 * 1.4.16 修复：会话恢复曾用 coerceIn(REPEAT_MODE_OFF, REPEAT_MODE_ONE)
 * 钳制保存值，ALL(2) 被压成 ONE(1)，每次重开/覆盖安装后都变成单曲循环，
 * 且恢复后落盘又把错误值写回。所有恢复路径统一走 [normalize]。
 */
object PlayMode {

    const val OFF = 0
    const val ONE = 1
    const val ALL = 2

    /** 保存值 → 合法模式。旧存档/异常值回落顺序播放，不把 ALL 误读成 ONE。 */
    fun normalize(saved: Int): Int = when (saved) {
        OFF, ONE, ALL -> saved
        else -> OFF
    }

    /** 模式按钮轮换：顺序 → 列表循环 → 单曲循环 → 顺序。 */
    fun next(current: Int): Int = when (normalize(current)) {
        OFF -> ALL
        ALL -> ONE
        else -> OFF
    }
}
