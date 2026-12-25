package com.mucar.player.data

import com.mucar.player.data.online.PlaylistImportLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 各平台收藏歌单分享文本：抽链接 + 识别平台 + 插件优先分。 */
class PlaylistImportLinkTest {

    @Test
    fun qqShareText() {
        val r = PlaylistImportLink.recognize(
            "我喜欢的音乐 https://y.qq.com/n/ryqq/playlist/123456 快来听",
        )
        assertEquals("https://y.qq.com/n/ryqq/playlist/123456", r?.url)
        assertEquals("QQ音乐", r?.platformLabel)
    }

    @Test
    fun neteaseShortLinkWithPunctuation() {
        val r = PlaylistImportLink.recognize("分享歌单：https://163cn.tv/abc123。")
        assertEquals("https://163cn.tv/abc123", r?.url)
        assertEquals("网易云音乐", r?.platformLabel)
    }

    @Test
    fun kugouKuwoBilibiliQishui() {
        assertEquals(
            "酷狗音乐",
            PlaylistImportLink.recognize("https://www.kugou.com/yy/special/single/1.html")?.platformLabel,
        )
        assertEquals(
            "酷我音乐",
            PlaylistImportLink.recognize("https://www.kuwo.cn/playlist_detail/1")?.platformLabel,
        )
        assertEquals(
            "哔哩哔哩",
            PlaylistImportLink.recognize("https://b23.tv/xyz")?.platformLabel,
        )
        assertEquals(
            "汽水音乐",
            PlaylistImportLink.recognize("汽水音乐分享 https://qishui.douyin.com/s/1")?.platformLabel,
        )
    }

    @Test
    fun unknownAndNoUrl() {
        assertEquals(
            "未知平台",
            PlaylistImportLink.recognize("https://example.com/list/1")?.platformLabel,
        )
        assertNull(PlaylistImportLink.recognize("没有链接的分享文案"))
        assertNull(PlaylistImportLink.extractUrl(""))
    }

    @Test
    fun pluginScorePrefersPlatform() {
        val keywords = PlaylistImportLink.recognize("https://y.qq.com/n/ryqq/playlist/1")!!.pluginKeywords
        val qq = PlaylistImportLink.pluginScore("元力QQ", listOf("mf:qq"), keywords)
        val other = PlaylistImportLink.pluginScore("netease", listOf("mf:netease"), keywords)
        assertTrue(qq > other)
        assertEquals(0, other)
    }
}
