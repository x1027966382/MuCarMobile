package com.mucar.player.data

/**
 * 听歌统计口径（纯逻辑，可单测）：
 * - 播放次数：同一首歌一次播放实例内实际出声满 30 秒才计 1 次
 *   （短歌取时长一半、下限 5 秒）；秒切/解析失败/只缓冲不计数，
 *   单曲循环重播是新实例、重新计数。
 * - 听歌时长：实际出声的真实时间（墙钟），倍速不放大、暂停/缓冲不计。
 */
object PlayStatsLogic {

    const val COUNT_THRESHOLD_MS = 30_000L

    fun thresholdMs(durationMs: Long): Long =
        if (durationMs <= 0L) COUNT_THRESHOLD_MS
        else minOf(COUNT_THRESHOLD_MS, maxOf(5_000L, durationMs / 2))

    fun shouldCount(playedMs: Long, durationMs: Long, completed: Boolean): Boolean =
        playedMs >= thresholdMs(durationMs) ||
            (completed && durationMs in 1..COUNT_THRESHOLD_MS && playedMs >= durationMs * 9 / 10)
}
