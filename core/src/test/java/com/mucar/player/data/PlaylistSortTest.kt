package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 歌单排序模式：各模式顺序、稳定同键、非法模式回退。 */
class PlaylistSortTest {

    private fun song(
        id: Long, title: String, artist: String, album: String,
        durationMs: Long, dateAdded: Long,
    ) = Song(id, "content://$id", title, artist, album, 0L, durationMs, "", dateAdded)

    private val songs = listOf(
        song(1, "Beta", "周杰伦", "叶惠美", 300_000, 100),
        song(2, "alpha", "Adele", "25", 200_000, 300),
        song(3, "Gamma", "周杰伦", "八度空间", 200_000, 200),
    )

    private fun ids(mode: Int) = PlaylistSort.sort(songs, mode).map { it.id }

    @Test
    fun addedOrderUnchangedAndInvalidFallsBack() {
        assertEquals(listOf(1L, 2L, 3L), ids(PlaylistSort.ADDED_ORDER))
        assertEquals(listOf(1L, 2L, 3L), ids(99))
        assertEquals("添加顺序", PlaylistSort.label(99))
    }

    @Test
    fun byTitleArtistAlbum() {
        assertEquals(listOf(2L, 1L, 3L), ids(PlaylistSort.BY_TITLE))
        // Adele 在前；周杰伦两首按专辑 八度空间 < 叶惠美（码点序）
        assertEquals(listOf(2L, 3L, 1L), ids(PlaylistSort.BY_ARTIST))
        assertEquals(listOf(2L, 3L, 1L), ids(PlaylistSort.BY_ALBUM))
    }

    @Test
    fun byDurationStableAndRecentAdded() {
        // 2、3 同时长保持添加顺序
        assertEquals(listOf(2L, 3L, 1L), ids(PlaylistSort.BY_DURATION))
        assertEquals(listOf(2L, 3L, 1L), ids(PlaylistSort.BY_RECENT_ADDED))
    }

    @Test
    fun labelsCoverAllModes() {
        assertEquals(
            listOf("添加顺序", "按标题", "按歌手", "按专辑", "按时长", "最近添加"),
            PlaylistSort.MODES.map { PlaylistSort.label(it) },
        )
    }
}
