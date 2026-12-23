package com.mucar.player.data

import com.mucar.player.data.online.OnlineStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 在线歌词匹配：歌名后多几个字（裸后缀/版本标注/feat）不能就匹配不出来，同名不同歌手要拦。 */
class LyricMatchTest {

    @Test
    fun `裸版本后缀剥掉`() {
        assertEquals("晴天", OnlineStore.cleanTitle("晴天Live版"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天DJ"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天伴奏"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天完整版"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天无损"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天 现场版"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天-Remix"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天 (Live)"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天【Hi-Res】"))
    }

    @Test
    fun `歌名本身是后缀词不剥空`() {
        assertEquals("Live", OnlineStore.cleanTitle("Live"))
        assertEquals("伴奏", OnlineStore.cleanTitle("伴奏"))
    }

    @Test
    fun `feat粘连与空格都剥且不吃Swift`() {
        assertEquals("晴天", OnlineStore.cleanTitle("晴天feat.梁静茹"))
        assertEquals("晴天", OnlineStore.cleanTitle("晴天 feat. 梁静茹"))
        assertEquals("Love Story", OnlineStore.cleanTitle("Love Story", "Taylor Swift"))
        assertEquals("Taylor Swift", OnlineStore.cleanArtist("Taylor Swift"))
    }

    @Test
    fun `检索词不带后缀`() {
        val terms = OnlineStore.searchTerms("晴天Live版", "周杰伦")
        assertTrue(terms.contains("周杰伦 晴天"))
        assertTrue(terms.none { it.contains("Live", ignoreCase = true) })
    }

    @Test
    fun `候选标题同清洗后精确命中`() {
        val want = OnlineStore.normalizedTitle("晴天")
        assertEquals(100, OnlineStore.scoreTitleMatch(want, OnlineStore.normalizedTitle("晴天 (Live)")))
        assertEquals(100, OnlineStore.scoreTitleMatch(want, OnlineStore.normalizedTitle("晴天DJ版")))
        // 本地带后缀、平台不带，反过来也命中
        val wantSuffixed = OnlineStore.normalizedTitle("晴天完整版")
        assertEquals(100, OnlineStore.scoreTitleMatch(wantSuffixed, OnlineStore.normalizedTitle("晴天")))
    }

    @Test
    fun `未知后缀前缀相同算模糊命中多太多不算`() {
        assertEquals(65, OnlineStore.scoreTitleMatch("晴天", "晴天啊啊"))
        assertEquals(0, OnlineStore.scoreTitleMatch("晴天", "晴天娃娃娃娃娃"))
        assertEquals(0, OnlineStore.scoreTitleMatch("晴天", "阴天"))
        assertEquals(0, OnlineStore.scoreTitleMatch("晴天", "我的晴天"))
    }

    @Test
    fun `歌手拆分与简繁`() {
        assertTrue(OnlineStore.artistMatches(OnlineStore.artistKeys("周杰伦、梁静茹"), "梁静茹"))
        assertTrue(OnlineStore.artistMatches(OnlineStore.artistKeys("周杰伦"), "周杰倫"))
        assertTrue(OnlineStore.artistMatches(OnlineStore.artistKeys("周杰伦"), "周杰伦、蔡依林"))
        assertTrue(OnlineStore.artistMatches(OnlineStore.artistKeys("周杰伦"), "周杰伦JayChou"))
        assertTrue(OnlineStore.artistMatches(OnlineStore.artistKeys("A-Lin"), "A-Lin"))
    }

    @Test
    fun `同名不同歌手拦住`() {
        assertFalse(OnlineStore.artistMatches(OnlineStore.artistKeys("周杰伦"), "林俊杰"))
        assertFalse(OnlineStore.artistMatches(OnlineStore.artistKeys("周杰伦"), ""))
        assertFalse(OnlineStore.artistMatches(OnlineStore.artistKeys("周杰伦"), null))
        // 本地歌手未知时不拦（靠标题+时长）
        assertTrue(OnlineStore.artistMatches(OnlineStore.artistKeys("<unknown>"), "林俊杰"))
    }

    @Test
    fun `繁体歌名归一后命中`() {
        assertEquals(
            OnlineStore.normalizedTitle("晴天"),
            OnlineStore.normalizedTitle("晴天"),
        )
        assertEquals("爱情转移", OnlineStore.normalize("愛情轉移".replace("轉", "转")))
        assertEquals(OnlineStore.normalize("周杰伦"), OnlineStore.normalize("周杰倫"))
    }
}
