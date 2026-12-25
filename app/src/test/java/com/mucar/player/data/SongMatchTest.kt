package com.mucar.player.data

import com.mucar.player.data.online.SongMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 在线自搜严格匹配（1.4.36）：候选列表取自 2026-12-25 用用户订阅
 * hebijunge QQ 插件真实 search 返回。旧逻辑同名取第一条：
 * 「葡萄成熟时」第一条是 Live 专辑版、「晴天」混着演唱会版与
 * 116 秒残版——播出来就是货不对板。
 */
class SongMatchTest {

    private data class C(val title: String, val artist: String, val album: String, val durSec: Long)

    private fun pick(want: String, artist: String, durSec: Long, cs: List<C>): C? =
        SongMatch.pickBest(
            cs, want, artist, durSec * 1000,
            titleOf = { it.title }, artistOf = { it.artist },
            durationOf = { it.durSec * 1000 }, albumOf = { it.album },
        )

    @Test
    fun `葡萄成熟时跳过Live版和翻唱选录音室版`() {
        val cs = listOf(
            C("葡萄成熟时", "陈奕迅", "Get A Life (Live)", 284),
            C("葡萄成熟时", "陈奕迅", "U 87", 277),
            C("葡萄成熟时", "陈奕迅", "Eason Chan Duo Concert 2010", 401),
            C("葡萄成熟时", "杨千嬅, 刘惜君", "声生不息 第9期", 276),
            C("富士山下", "陈奕迅", "What's Going On...?", 259),
        )
        assertEquals("U 87", pick("葡萄成熟时", "陈奕迅", 277, cs)?.album)
    }

    @Test
    fun `晴天跳过演唱会版和残版`() {
        val cs = listOf(
            C("晴天", "周杰伦", "周杰伦地表最强世界巡回演唱会", 249),
            C("晴天", "周杰伦", "周杰伦 2004 无与伦比 演唱会 Live CD", 299),
            C("晴天", "周杰伦", "", 116),
            C("晴天", "周杰伦", "叶惠美", 269),
        )
        assertEquals("叶惠美", pick("晴天", "周杰伦", 269, cs)?.album)
    }

    @Test
    fun `同名翻唱歌手不符拒绝`() {
        val cs = listOf(
            C("梦魇", "游琳琳", "孑孓如也", 211),
            C("梦魇", "文儿", "文儿音乐电台", 204),
        )
        assertNull(pick("梦魇", "风小筝", 212, cs))
    }

    @Test
    fun `无同名时不再取第一条`() {
        val cs = listOf(C("发如雪", "周杰伦", "十一月的萧邦", 299))
        assertNull(pick("晴天", "周杰伦", 269, cs))
    }

    @Test
    fun `DJ伴奏翻唱版与录音室版互斥`() {
        assertFalse(SongMatch.score("晴天", "周杰伦", 269_000, "晴天 (DJ版)", "周杰伦", 269_000).accepted)
        assertFalse(SongMatch.score("晴天", "周杰伦", 269_000, "晴天 (伴奏)", "周杰伦", 269_000).accepted)
        assertFalse(SongMatch.score("晴天 (Live)", "周杰伦", 269_000, "晴天", "周杰伦", 269_000).accepted)
        assertTrue(SongMatch.score("晴天 (Live)", "周杰伦", 269_000, "晴天 (Live)", "周杰伦", 270_000).accepted)
    }

    @Test
    fun `候选无歌手需时长佐证`() {
        assertFalse(SongMatch.score("晴天", "周杰伦", 0, "晴天", "", 0).accepted)
        assertTrue(SongMatch.score("晴天", "周杰伦", 269_000, "晴天", "", 268_000).accepted)
    }

    @Test
    fun `目标歌手未知靠歌名时长`() {
        assertTrue(SongMatch.score("晴天", "<unknown>", 269_000, "晴天", "周杰伦", 269_000).accepted)
        assertFalse(SongMatch.score("晴天", "<unknown>", 269_000, "晴天", "周杰伦", 200_000).accepted)
    }
}
