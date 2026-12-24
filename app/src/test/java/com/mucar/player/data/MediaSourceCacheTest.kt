package com.mucar.player.data

import com.mucar.player.data.online.MediaSourceCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class MediaSourceCacheTest {

    @Before
    fun clear() = MediaSourceCache.clear()

    @Test
    fun maxAgeParsing() {
        assertEquals(600L, MediaSourceCache.maxAgeSec("""{"url":"u"}"""))
        assertEquals(120L, MediaSourceCache.maxAgeSec("""{"url":"u","maxAge":120}"""))
        assertEquals(0L, MediaSourceCache.maxAgeSec("""{"url":"u","maxAge":0}"""))
        assertEquals(
            MediaSourceCache.LONG_MAX_AGE_SEC,
            MediaSourceCache.maxAgeSec("""{"url":"u","maxAge":-1}"""),
        )
        assertEquals(
            MediaSourceCache.LONG_MAX_AGE_SEC,
            MediaSourceCache.maxAgeSec("""{"url":"u","maxAge":"Infinity"}"""),
        )
        assertEquals(
            MediaSourceCache.LONG_MAX_AGE_SEC,
            MediaSourceCache.maxAgeSec("""{"url":"u","cacheControl":"cache"}"""),
        )
        assertEquals(
            0L,
            MediaSourceCache.maxAgeSec("""{"url":"u","cacheControl":"no-store"}"""),
        )
    }

    @Test
    fun putGetExpireInvalidate() {
        val now = 1_000_000L
        MediaSourceCache.put("p1", "s1", "320k", "text", 60, now)
        assertEquals("text", MediaSourceCache.get("p1", "s1", "320k", now + 1_000))
        assertNull(MediaSourceCache.get("p1", "s1", "flac", now + 1_000))
        assertNull(MediaSourceCache.get("p1", "s1", "320k", now + 61_000))
        MediaSourceCache.put("p1", "s1", "320k", "text", 60, now)
        MediaSourceCache.invalidatePlugin("p1")
        assertNull(MediaSourceCache.get("p1", "s1", "320k", now + 1_000))
        // maxAge=0 不缓存
        MediaSourceCache.put("p1", "s2", "320k", "text", 0, now)
        assertNull(MediaSourceCache.get("p1", "s2", "320k", now))
    }

    @Test
    fun itemIdOf() {
        assertEquals("123", MediaSourceCache.itemIdOf("""{"id":123}""", "t", "a"))
        assertEquals("t:t|a", MediaSourceCache.itemIdOf("""{}""", "t", "a"))
    }
}
