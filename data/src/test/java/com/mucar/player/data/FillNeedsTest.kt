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
    fun `详情单独不构成联网理由 只搭便车`() {
        // 本地歌词封面齐全、从未查过详情：不为年份/专辑跑四源
        val alone = FillNeeds.decide(
            autoLyrics = true, autoCover = true,
            hasLocalLyrics = true, hasLocalCover = true,
            cached = null, now = now,
        )
        assertFalse(alone.any)
        // 反正要补歌词时，详情顺带补
        val piggyback = FillNeeds.decide(
            autoLyrics = true, autoCover = true,
            hasLocalLyrics = false, hasLocalCover = true,
            cached = null, now = now,
        )
        assertTrue(piggyback.lyrics)
        assertTrue(piggyback.meta)
        // 详情查过后不再搭便车
        val done = FillNeeds.decide(
            autoLyrics = true, autoCover = true,
            hasLocalLyrics = false, hasLocalCover = true,
            cached = FillNeeds.Cached(metaChecked = true, metaCheckedAt = fresh),
            now = now,
        )
        assertEquals(false, done.meta)
    }

    @Test
    fun `缓存歌词封面齐全直接命中不联网`() {
        val n = FillNeeds.decide(
            autoLyrics = true, autoCover = true,
            hasLocalLyrics = false, hasLocalCover = false,
            cached = FillNeeds.Cached(
                hasLyrics = true, hasCoverUrl = true,
                metaChecked = false, invalidYear = true,
            ),
            now = now,
        )
        assertFalse(n.any)
    }

    @Test
    fun `本地歌词质量判定`() {
        assertTrue(FillNeeds.localLyricsGoodEnough(95, synced = true, wordLevel = false))
        assertTrue(FillNeeds.localLyricsGoodEnough(45, synced = false, wordLevel = true))
        // 纯文本无时间轴：仍算缺口，可被在线带时间轴版升级
        assertFalse(FillNeeds.localLyricsGoodEnough(95, synced = false, wordLevel = false))
        // 只有几行残句不算满足
        assertFalse(FillNeeds.localLyricsGoodEnough(3, synced = true, wordLevel = false))
        assertFalse(FillNeeds.localLyricsGoodEnough(0, synced = false, wordLevel = false))
    }
}
