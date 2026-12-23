package com.mucar.player.data

import com.mucar.player.data.online.FillNeeds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FillNeedsTest {

    private val now = 100_000_000L
    private val fresh = now - 60_000L
    private val stale = now - FillNeeds.NEGATIVE_TTL_MS - 1

    @Test
    fun `本地歌词封面齐全且详情已缓存时不联网`() {
        val n = FillNeeds.decide(
            autoLyrics = true, autoCover = true,
            hasLocalLyrics = true, hasLocalCover = true,
            cached = FillNeeds.Cached(
                hasLyrics = false, hasCoverUrl = true, metaChecked = true,
                lyricsCheckedAt = fresh, metaCheckedAt = fresh,
            ),
            now = now,
        )
        assertFalse(n.any)
    }

    @Test
    fun `本地无歌词且缓存无歌词时需要补歌词`() {
        val n = FillNeeds.decide(
            autoLyrics = true, autoCover = false,
            hasLocalLyrics = false, hasLocalCover = true,
            cached = null, now = now,
        )
        assertTrue(n.lyrics)
    }

    @Test
    fun `歌词负缓存期内不重试但不挡封面`() {
        val n = FillNeeds.decide(
            autoLyrics = true, autoCover = true,
            hasLocalLyrics = false, hasLocalCover = false,
            cached = FillNeeds.Cached(
                hasLyrics = false, hasCoverUrl = false, metaChecked = false,
                lyricsCheckedAt = fresh, metaCheckedAt = 0L,
            ),
            now = now,
        )
        assertFalse(n.lyrics)
        assertTrue(n.cover)
    }

    @Test
    fun `负缓存过期后重试`() {
        val n = FillNeeds.decide(
            autoLyrics = true, autoCover = true,
            hasLocalLyrics = false, hasLocalCover = false,
            cached = FillNeeds.Cached(
                hasLyrics = false, hasCoverUrl = false, metaChecked = true,
                lyricsCheckedAt = stale, metaCheckedAt = stale,
            ),
            now = now,
        )
        assertTrue(n.lyrics)
        assertTrue(n.cover)
    }

    @Test
    fun `老缓存已查过无封面不再自动重搜`() {
        val n = FillNeeds.decide(
            autoLyrics = false, autoCover = true,
            hasLocalLyrics = true, hasLocalCover = false,
            cached = FillNeeds.Cached(
                hasCoverUrl = false, metaChecked = true, metaCheckedAt = 0L,
            ),
            now = now,
        )
        assertFalse(n.cover)
    }

    @Test
    fun `失效封面域名允许重查一次`() {
        val n = FillNeeds.decide(
            autoLyrics = false, autoCover = true,
            hasLocalLyrics = true, hasLocalCover = false,
            cached = FillNeeds.Cached(
                hasCoverUrl = true, hasStaleCoverUrl = true,
                metaChecked = true, metaCheckedAt = 0L,
            ),
            now = now,
        )
        assertTrue(n.cover)
    }

    @Test
    fun `自动开关关时无缺口`() {
        val n = FillNeeds.decide(
            autoLyrics = false, autoCover = false, wantMeta = false,
            hasLocalLyrics = false, hasLocalCover = false,
            cached = null, now = now,
        )
        assertFalse(n.any)
    }

    @Test
    fun `详情从未查过算缺口 查过不算`() {
        val first = FillNeeds.decide(
            autoLyrics = false, autoCover = false,
            hasLocalLyrics = true, hasLocalCover = true,
            cached = null, now = now,
        )
        assertTrue(first.meta)
        val done = FillNeeds.decide(
            autoLyrics = false, autoCover = false,
            hasLocalLyrics = true, hasLocalCover = true,
            cached = FillNeeds.Cached(metaChecked = true, metaCheckedAt = fresh),
            now = now,
        )
        assertEquals(false, done.meta)
    }
}
