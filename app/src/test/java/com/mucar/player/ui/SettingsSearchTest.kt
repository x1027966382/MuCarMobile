package com.mucar.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置搜索索引：命中、排序、多词、空查询，及锚点唯一性。 */
class SettingsSearchTest {

    @Test
    fun blankQueryReturnsEmpty() {
        assertTrue(SettingsSearch.search("").isEmpty())
        assertTrue(SettingsSearch.search("   ").isEmpty())
    }

    @Test
    fun titleHitRanksBeforeKeywordHit() {
        val results = SettingsSearch.search("混音强度")
        assertEquals("playback.autoMixStrength", results.first().anchor)
        assertEquals(SettingsPage.Playback, results.first().page)
        // 关键词命中：搜 automix 能找到智能混音与混音强度
        val byKeyword = SettingsSearch.search("automix")
        assertTrue(byKeyword.any { it.anchor == "playback.autoMix" })
        assertTrue(byKeyword.any { it.anchor == "playback.autoMixStrength" })
    }

    @Test
    fun findsCacheAndLockscreenAndNavidrome() {
        assertEquals("network.cache", SettingsSearch.search("缓存").first().anchor)
        assertTrue(SettingsSearch.search("锁屏").any { it.anchor == "lockscreen.replaceArtist" })
        assertEquals(
            SettingsPage.Network,
            SettingsSearch.search("navidrome").first().page,
        )
        // 锁屏/通知已扁平化到歌词与通知页，不再有二级子页
        assertEquals(
            SettingsPage.Lyrics,
            SettingsSearch.search("锁屏显示歌词").first().page,
        )
        assertEquals(
            SettingsPage.Lyrics,
            SettingsSearch.search("超级岛").first().page,
        )
        // 在线补全已扁平化到媒体库与在线页；插件仍是子页
        assertEquals(
            SettingsPage.Library,
            SettingsSearch.search("允许联网补全").first().page,
        )
        assertEquals(
            SettingsPage.Plugins,
            SettingsSearch.search("启用 MusicFree 插件").first().page,
        )
        // 恢复默认只有一个统一入口
        assertEquals(
            listOf("reset.all"),
            SettingsSearch.entries.map { it.anchor }.filter { it.startsWith("reset.") },
        )
    }

    @Test
    fun multiTermRequiresAllTerms() {
        val results = SettingsSearch.search("蓝牙 歌词")
        assertTrue(results.isNotEmpty())
        assertTrue(results.all { "蓝牙" in it.title + it.keywords && "歌词" in it.title + it.keywords })
        assertTrue(SettingsSearch.search("蓝牙 不存在的词xyz").isEmpty())
    }

    @Test
    fun findsPhase3Entries() {
        assertEquals("library.health", SettingsSearch.search("曲库健康").first().anchor)
        assertEquals("diagnostics.permissions", SettingsSearch.search("权限").first().anchor)
        assertEquals("appearance.weather", SettingsSearch.search("天气").first().anchor)
        assertEquals("playback.sleepDefault", SettingsSearch.search("睡眠").first().anchor)
        assertEquals("playback.speedDefault", SettingsSearch.search("倍速").first().anchor)
    }

    @Test
    fun anchorsAreUniqueAndPagesValid() {
        val anchors = SettingsSearch.entries.map { it.anchor }
        assertEquals(anchors.size, anchors.distinct().size)
        assertTrue(SettingsSearch.entries.none { it.page == SettingsPage.Root })
        assertTrue(SettingsSearch.entries.all { it.title.isNotBlank() && it.keywords.isNotBlank() })
    }
}
