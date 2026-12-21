package com.mucar.player.player

import com.mucar.player.data.Lyrics

/**
 * 跨组件共享的「当前歌词源」。
 *
 * 锁屏 / 通知栏歌词由 SystemLyrics 写入 MediaSession 元数据，
 * 驱动循环在 PlaybackService（前台服务常驻），ViewModel 只负责把
 * 歌词源 + 所属歌曲 id + 偏移镜像进来。songId 用于防串歌：
 * 切歌后旧歌词还没清掉时，服务不会把上一首的词喂给新歌。
 */
object LyricHolder {
    @Volatile
    var lyrics: Lyrics? = null

    /** 当前歌词属于哪首歌（Song.id，含在线负 id）；Long.MIN_VALUE = 无 */
    @Volatile
    var songId: Long = Long.MIN_VALUE

    @Volatile
    var offsetMs: Long = 0L

    data class State(
        val lineIndex: Int,
        val line: String,
        val nextLine: String?,
        /** 逐字进度 0..1；无逐字时间轴时按行内时间比例估算 */
        val progress: Float,
        /** 已唱字数（逐字歌词）；无逐字时为 -1 */
        val sungChars: Int,
        val totalChars: Int,
        val wordLevel: Boolean,
    )

    fun lineAt(positionMs: Long): String? = stateAt(positionMs)?.line

    fun stateAt(positionMs: Long): State? {
        val l = lyrics ?: return null
        if (!l.synced || l.lines.isEmpty()) return null
        val pos = positionMs + offsetMs
        val idx = l.lines.indexOfLast { it.timeMs <= pos }
        if (idx < 0) return null
        val line = l.lines[idx]
        if (line.text.isBlank()) return null
        val next = l.lines.getOrNull(idx + 1)
        val lineEnd = next?.timeMs ?: (line.timeMs + 5_000L)
        val progress: Float
        val sungChars: Int
        if (line.words.isNotEmpty()) {
            var sung = 0
            var partial = 0f
            for (word in line.words) {
                when {
                    pos >= word.endMs -> sung += word.text.length
                    pos > word.startMs -> {
                        val span = (word.endMs - word.startMs).coerceAtLeast(1L)
                        partial = (pos - word.startMs).toFloat() / span
                        sung += (word.text.length * partial).toInt()
                    }
                }
            }
            sungChars = sung.coerceIn(0, line.text.length)
            progress = if (line.text.isEmpty()) 0f
                else (sungChars.toFloat() / line.text.length).coerceIn(0f, 1f)
        } else {
            sungChars = -1
            val span = (lineEnd - line.timeMs).coerceAtLeast(1L)
            progress = ((pos - line.timeMs).toFloat() / span).coerceIn(0f, 1f)
        }
        return State(
            lineIndex = idx,
            line = line.text,
            nextLine = next?.text?.takeIf { it.isNotBlank() },
            progress = progress,
            sungChars = sungChars,
            totalChars = line.text.length,
            wordLevel = line.words.isNotEmpty(),
        )
    }

    fun clear() {
        lyrics = null
        songId = Long.MIN_VALUE
        offsetMs = 0L
    }
}
