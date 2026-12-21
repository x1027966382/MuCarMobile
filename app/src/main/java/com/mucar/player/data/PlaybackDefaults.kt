package com.mucar.player.data

/**
 * 播放默认值纯逻辑（无 Android 依赖，可单测）：睡眠定时默认分钟数与
 * 播放倍速默认值的合法档位与钳制。设置页与 ViewModel 共用同一份档位表，
 * 避免 UI 写一套、落盘又一套。
 */
object PlaybackDefaults {

    /** 睡眠定时默认档位（分钟），0 = 不自动开启。 */
    val SLEEP_OPTIONS_MINUTES = listOf(0, 15, 30, 45, 60, 90)

    /** 播放倍速档位。 */
    val SPEED_OPTIONS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    /** 任意输入钳到最近的合法睡眠档位（脏数据/旧版本值兜底）。 */
    fun normalizeSleepMinutes(minutes: Int): Int =
        SLEEP_OPTIONS_MINUTES.minByOrNull { kotlin.math.abs(it - minutes) } ?: 0

    /** 任意输入钳到最近的合法倍速档位；非有限值回 1.0。 */
    fun normalizeSpeed(speed: Float): Float {
        if (!speed.isFinite()) return 1.0f
        return SPEED_OPTIONS.minByOrNull { kotlin.math.abs(it - speed) } ?: 1.0f
    }

    fun speedLabel(speed: Float): String {
        val v = normalizeSpeed(speed)
        return if (v == v.toLong().toFloat()) "${v.toLong()}.0x" else "${v}x"
    }
}
