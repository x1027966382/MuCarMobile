package com.mucar.player.data

import com.mucar.player.data.online.LrcApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** LrcAPI 接入：地址归一化、URL 拼接、响应解析。地址为空 = 不启用。 */
class LrcApiTest {

    @Test
    fun `地址归一化`() {
        assertNull(LrcApi.normalizeBase(""))
        assertNull(LrcApi.normalizeBase(null))
        assertNull(LrcApi.normalizeBase("   "))
        assertEquals("http://192.168.1.5:28883", LrcApi.normalizeBase("192.168.1.5:28883"))
        assertEquals("http://192.168.1.5:28883", LrcApi.normalizeBase("http://192.168.1.5:28883/"))
        assertEquals(
            "https://lrc.example.com",
            LrcApi.normalizeBase("https://lrc.example.com/lyrics"),
        )
        assertEquals(
            "http://nas.local:28883",
            LrcApi.normalizeBase("http://nas.local:28883/jsonapi/"),
        )
        assertEquals(
            "http://nas.local:28883/lrc",
            LrcApi.normalizeBase("http://nas.local:28883/lrc/cover"),
        )
    }

    @Test
    fun `URL拼接编码与空参数省略`() {
        val url = LrcApi.buildUrl(
            "http://nas:28883", "lyrics", "晴天 Live", "周杰伦", "", "/music/晴天.flac",
        )
        assertTrue(url.startsWith("http://nas:28883/lyrics?title="))
        assertTrue(url.contains("artist="))
        assertTrue(!url.contains("album="))
        assertTrue(url.contains("path=%2Fmusic%2F"))
        assertTrue(!url.contains(" "))
    }

    @Test
    fun `歌词响应解析文本与JSON`() {
        assertEquals("[00:01.00]你好", LrcApi.parseLyricsResponse("[00:01.00]你好"))
        assertEquals(
            "[00:01.00]你好",
            LrcApi.parseLyricsResponse("""{"lyrics":"[00:01.00]你好"}"""),
        )
        assertEquals(
            "[00:01.00]你好",
            LrcApi.parseLyricsResponse("""{"lrc":"[00:01.00]你好"}"""),
        )
        assertNull(LrcApi.parseLyricsResponse(""))
        assertNull(LrcApi.parseLyricsResponse(null))
        assertNull(LrcApi.parseLyricsResponse("""{"lyrics":""}"""))
        assertNull(LrcApi.parseLyricsResponse("<html>404</html>"))
    }
}
