package com.mucar.player.data

/**
 * 歌单内排序模式纯逻辑（无 Android 依赖，可单测）。
 *
 * 只作用于自建歌单详情：播放历史按播放时刻、最常播放按次数，
 * 那两个伪歌单的顺序本身就是含义，不套这里。
 * 排序是稳定排序，同键保持添加顺序；「添加顺序」原样返回。
 * 播放队列用排序后的展示顺序（点哪首从哪首起、顺着展示顺序播）。
 */
object PlaylistSort {

    const val ADDED_ORDER = 0
    const val BY_TITLE = 1
    const val BY_ARTIST = 2
    const val BY_ALBUM = 3
    const val BY_DURATION = 4
    const val BY_RECENT_ADDED = 5

    val MODES: List<Int> = listOf(
        ADDED_ORDER, BY_TITLE, BY_ARTIST, BY_ALBUM, BY_DURATION, BY_RECENT_ADDED,
    )

    fun normalize(mode: Int): Int = if (mode in MODES) mode else ADDED_ORDER

    fun label(mode: Int): String = when (normalize(mode)) {
        BY_TITLE -> "按标题"
        BY_ARTIST -> "按歌手"
        BY_ALBUM -> "按专辑"
        BY_DURATION -> "按时长"
        BY_RECENT_ADDED -> "最近添加"
        else -> "添加顺序"
    }

    fun sort(songs: List<Song>, mode: Int): List<Song> = when (normalize(mode)) {
        BY_TITLE -> songs.sortedWith(
            compareBy({ it.title.lowercase() }, { it.artist.lowercase() }),
        )
        BY_ARTIST -> songs.sortedWith(
            compareBy({ it.artist.lowercase() }, { it.album.lowercase() },
                { it.title.lowercase() }),
        )
        BY_ALBUM -> songs.sortedWith(
            compareBy({ it.album.lowercase() }, { it.artist.lowercase() },
                { it.title.lowercase() }),
        )
        BY_DURATION -> songs.sortedBy { it.durationMs }
        BY_RECENT_ADDED -> songs.sortedByDescending { it.dateAdded }
        else -> songs
    }
}
