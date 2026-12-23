package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongDetailRowsTest {

    private val unknownDetail = SongDetail(
        format = "", codec = "未知", bitrateKbps = 0,
        sampleRateHz = 0, bitsPerSample = 0, channels = 0, fileSizeBytes = 0L,
    )

    @Test
    fun `远程无数据行全部隐藏`() {
        val rows = SongDetailRows.rows(
            remote = true, detail = unknownDetail, player = null,
            durationMs = 200_000L, path = "subsonic://1/abc",
            year = "", genre = "", onlineYear = null, onlineGenre = null,
        )
        assertEquals(listOf("时长" to "3:20"), rows)
    }

    @Test
    fun `远程用播放器Format真实值`() {
        val rows = SongDetailRows.rows(
            remote = true, detail = unknownDetail,
            player = SongDetailRows.PlayerFormat(
                codec = SongDetailRows.codecFromMime("audio/flac"),
                sampleRateHz = 44100, channels = 2, bitrateKbps = 900,
            ),
            durationMs = 200_000L, path = "",
            year = "", genre = "", onlineYear = "2020", onlineGenre = "流行",
        ).toMap()
        assertEquals("FLAC", rows["编码格式"])
        assertEquals("44.1 kHz", rows["采样率"])
        assertEquals("立体声", rows["声道"])
        assertEquals("900 kbps", rows["码率"])
        assertFalse(rows.containsKey("文件大小"))
        assertEquals("2020", rows["年份"])
        assertEquals("流行", rows["流派"])
    }

    @Test
    fun `本地保持原样含未知行`() {
        val rows = SongDetailRows.rows(
            remote = false, detail = unknownDetail.copy(format = "MP3"),
            player = null, durationMs = 0L, path = "/music/a.mp3",
            year = "", genre = "", onlineYear = "2020", onlineGenre = null,
        ).toMap()
        assertEquals("未知(.mp3)", rows["编码格式"])
        assertEquals("未知", rows["采样率"])
        assertEquals("0 B", rows["文件大小"])
        assertEquals("/music/a.mp3", rows["文件路径"])
        // 年份本地缺失时用网络补（去重合并），流派仍未知
        assertEquals("2020", rows["年份"])
        assertEquals("未知", rows["流派"])
    }

    @Test
    fun `远程判定`() {
        assertTrue(SongDetailRows.isRemote("mumusic-online://v1/x", ""))
        assertTrue(SongDetailRows.isRemote("https://nas/song", "subsonic://1/2"))
        assertFalse(SongDetailRows.isRemote("content://media/1", "/music/a.mp3"))
    }
}
