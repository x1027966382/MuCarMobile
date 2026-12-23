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
        val lrc = (1..5).joinToString("\n") { "[00:0$it.00]第${it}行" }
        assertEquals(lrc, LrcApi.parseLyricsResponse(lrc))
        assertEquals(
            lrc,
            LrcApi.parseLyricsResponse("""{"lyrics":"${lrc.replace("\n", "\\n")}"}"""),
        )
        assertEquals(
            lrc,
            LrcApi.parseLyricsResponse("""{"lrc":"${lrc.replace("\n", "\\n")}"}"""),
        )
        assertNull(LrcApi.parseLyricsResponse(""))
        assertNull(LrcApi.parseLyricsResponse(null))
        assertNull(LrcApi.parseLyricsResponse("""{"lyrics":""}"""))
        assertNull(LrcApi.parseLyricsResponse("<html>404</html>"))
    }

    @Test
    fun `少于5行残句判无效`() {
        // 1 行残句（真机日志实况）：文本与 JSON 两种响应都不算命中
        assertNull(LrcApi.parseLyricsResponse("[00:01.00]你好"))
        assertNull(LrcApi.parseLyricsResponse("""{"lyrics":"[00:01.00]你好"}"""))
        // 4 行也不够
        val four = (1..4).joinToString("\n") { "[00:0$it.00]第${it}行" }
        assertNull(LrcApi.parseLyricsResponse(four))
        // 元数据行和空行不凑数：[ti:]/[ar:] + 4 行歌词仍是残句
        assertNull(LrcApi.parseLyricsResponse("[ti:晴天]\n[ar:周杰伦]\n\n$four"))
        // 纯文本同样按 5 行判
        assertNull(LrcApi.parseLyricsResponse("一\n二\n三\n四"))
        assertEquals("一\n二\n三\n四\n五", LrcApi.parseLyricsResponse("一\n二\n三\n四\n五"))
        // 行数计数：一行多时间戳按展开算，元数据不算
        assertEquals(1, LrcApi.lyricLineCount("[00:01.00]你好"))
        assertEquals(5, LrcApi.lyricLineCount("[ti:晴天]\n" + (1..5).joinToString("\n") {
            "[00:0$it.00]第${it}行"
        }))
    }
}
