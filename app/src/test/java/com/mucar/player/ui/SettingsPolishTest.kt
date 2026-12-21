package com.mucar.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置页打磨纯逻辑：最近使用、当前值、分区默认值判定、
 * 版本比较/GitHub Release 解析、更新日志、下载批量选择。
 */
class SettingsPolishTest {

    private val valid = SettingsSearch.entries.map { it.anchor }.toSet()

    // ---------- 最近使用 ----------

    @Test
    fun recentPushMovesToFrontDedupesAndCaps() {
        var recent = emptyList<String>()
        recent = SettingsRecent.push(recent, "playback.autoMix", valid)
        recent = SettingsRecent.push(recent, "network.cache", valid)
        recent = SettingsRecent.push(recent, "playback.autoMix", valid)
        assertEquals(listOf("playback.autoMix", "network.cache"), recent)

        listOf(
            "appearance.glass", "lyrics.floating", "online.enabled",
            "about.update", "reset.playback", "network.downloads",
        ).forEach { recent = SettingsRecent.push(recent, it, valid) }
        assertEquals(SettingsRecent.MAX, recent.size)
        assertEquals("network.downloads", recent.first())
        assertFalse("playback.autoMix" in recent)
    }

    @Test
    fun recentIgnoresUnknownAnchorAndParsesSafely() {
        assertEquals(
            listOf("network.cache"),
            SettingsRecent.push(listOf("network.cache"), "不存在的.anchor", valid),
        )
        assertEquals(
            listOf("network.cache", "playback.autoMix"),
            SettingsRecent.parse("network.cache,不存在的.anchor,playback.autoMix,network.cache", valid),
        )
        assertTrue(SettingsRecent.parse(null, valid).isEmpty())
        assertTrue(SettingsRecent.parse("", valid).isEmpty())
        assertEquals(
            "a,b",
            SettingsRecent.serialize(listOf("a", "b")),
        )
    }

    // ---------- 当前值 ----------

    @Test
    fun currentValuesShowAutomixStrengthAndEffectPreset() {
        val state = SettingsState(
            transitionMode = 2, crossfadeSeconds = 8,
            autoMix = true, autoMixStrength = 2,
            effectPresetName = "超重低音", effectEnabled = true,
            sleepTimerDefault = 30, playbackSpeedDefault = 1.5f,
            lyricsColor = 4, subsonicPageSize = 0,
        )
        assertEquals("强劲", SettingsValues.valueFor(
            "playback.autoMixStrength", state, true, false, "1.4.6"))
        assertEquals("混音衔接 · 强劲 · 8s", SettingsValues.playbackSummary(state))
        assertEquals("超重低音", SettingsValues.valueFor(
            "playback.effectPreset", state, true, false, "1.4.6"))
        assertEquals("30 分钟", SettingsValues.valueFor(
            "playback.sleepDefault", state, true, false, "1.4.6"))
        assertEquals("1.5x", SettingsValues.valueFor(
            "playback.speedDefault", state, true, false, "1.4.6"))
        assertEquals("蓝", SettingsValues.valueFor(
            "appearance.lyricsColor", state, true, false, "1.4.6"))
        assertEquals("自动", SettingsValues.valueFor(
            "network.pageSize", state, true, false, "1.4.6"))
        assertEquals("v1.4.6", SettingsValues.valueFor(
            "about.update", state, true, false, "1.4.6"))
        // 动作型入口没有当前值
        assertNull(SettingsValues.valueFor(
            "diagnostics.log", state, true, false, "1.4.6"))
    }

    @Test
    fun currentValuesReflectOffStates() {
        val state = SettingsState(
            transitionMode = 0, autoMix = false,
            effectPresetName = "音乐厅", effectEnabled = false,
            onlineEnabled = false,
        )
        assertEquals("直接切换", SettingsValues.playbackSummary(state))
        assertEquals("智能混音已关", SettingsValues.valueFor(
            "playback.autoMixStrength", state, false, false, "1.4.6"))
        assertEquals("已关闭 · 音乐厅", SettingsValues.effectPresetLabel(state))
        assertEquals("纯黑 · 取色开 · 玻璃关",
            SettingsValues.appearanceSummary(state, glassEnabled = false))
        assertEquals("在线补全关 · JS 音源开",
            SettingsValues.librarySummary(state, jsEnabled = true))
        assertEquals("未添加服务器", SettingsValues.networkSummary(state))
    }

    // ---------- 分区默认值 ----------

    @Test
    fun defaultStateIsAtDefaultsForEverySection() {
        val state = SettingsState()
        SettingsResetSection.entries.forEach { section ->
            assertTrue(
                section.title,
                SettingsDefaults.isAtDefaults(section, state, glassEnabled = true),
            )
        }
        // 玻璃关掉后外观不再是默认
        assertFalse(SettingsDefaults.isAtDefaults(
            SettingsResetSection.Appearance, state, glassEnabled = false))
    }

    @Test
    fun changedValueBreaksOnlyItsSection() {
        val state = SettingsState(autoMixStrength = 2, crossfadeSeconds = 8)
        assertFalse(SettingsDefaults.isAtDefaults(
            SettingsResetSection.Playback, state, glassEnabled = true))
        assertTrue(SettingsDefaults.isAtDefaults(
            SettingsResetSection.Lyrics, state, glassEnabled = true))
        assertTrue(SettingsDefaults.isAtDefaults(
            SettingsResetSection.Library, state, glassEnabled = true))

        val network = SettingsState(subsonicPageSize = 100)
        assertFalse(SettingsDefaults.isAtDefaults(
            SettingsResetSection.Network, network, glassEnabled = true))
    }

    @Test
    fun resetAnchorsExistInSearchIndex() {
        SettingsResetSection.entries.forEach { section ->
            assertTrue(section.anchor, section.anchor in valid)
        }
        // 新增入口都在搜索索引里（最近使用靠 anchor 记录）
        listOf(
            "playback.effectPreset", "network.storage", "network.downloads",
            "network.pageSize", "about.update", "about.changelog",
        ).forEach { assertTrue(it, it in valid) }
    }

    // ---------- 版本比较 / 检查更新 ----------

    @Test
    fun versionCompareIgnoresBuildSuffix() {
        assertEquals(0, VersionCompare.compare("v1.4.6-build31", "1.4.6"))
        assertEquals(1, VersionCompare.compare("v1.4.7-build32", "1.4.6"))
        assertEquals(-1, VersionCompare.compare("v1.4.5-build9", "1.4.6"))
        assertEquals(0, VersionCompare.compare("1.4", "1.4.0"))
        assertEquals(1, VersionCompare.compare("1.10.0", "1.9.9"))
        assertNull(VersionCompare.compare("不是版本", "1.4.6"))
        assertNull(VersionCompare.compare(null, "1.4.6"))
    }

    @Test
    fun updateStatusCoversAllCases() {
        assertEquals(UpdateStatus.UPDATE_AVAILABLE,
            VersionCompare.status("1.4.6", "v1.5.0-build40"))
        assertEquals(UpdateStatus.UP_TO_DATE,
            VersionCompare.status("1.4.6", "v1.4.6-build31"))
        assertEquals(UpdateStatus.LOCAL_AHEAD,
            VersionCompare.status("1.4.6", "v1.4.4-build6"))
        assertEquals(UpdateStatus.UNKNOWN,
            VersionCompare.status("1.4.6", null))
    }

    @Test
    fun githubReleaseParserExtractsAndValidatesUrl() {
        val json = """
            {"tag_name":"v1.4.7-build32","name":"MuMusic v1.4.7-build32",
             "html_url":"https://github.com/x1027966382/MuMusic/releases/tag/v1.4.7-build32",
             "published_at":"2026-12-22T01:00:00Z","body":"第一行\n第二行 \"引号\""}
        """.trimIndent()
        val release = GithubReleaseParser.parse(json)!!
        assertEquals("v1.4.7-build32", release.tag)
        assertEquals(
            "https://github.com/x1027966382/MuMusic/releases/tag/v1.4.7-build32",
            release.htmlUrl,
        )
        assertEquals("2026-12-22T01:00:00Z", release.publishedAt)
        assertEquals("第一行\n第二行 \"引号\"", release.body)

        // 异常链接回退到本仓库 releases 页，不带用户去别处
        val evil = GithubReleaseParser.parse(
            """{"tag_name":"v9.9.9","html_url":"https://example.com/evil.apk"}""",
        )!!
        assertEquals(GithubReleaseParser.RELEASES_PAGE, evil.htmlUrl)

        assertNull(GithubReleaseParser.parse("""{"message":"Not Found"}"""))
        assertNull(GithubReleaseParser.parse(""))
    }

    // ---------- 更新日志 ----------

    @Test
    fun changelogIsNewestFirstAndNonEmpty() {
        assertTrue(Changelog.entries.isNotEmpty())
        assertEquals("1.4.6", Changelog.entries.first().version)
        Changelog.entries.forEach { entry ->
            assertTrue(entry.title.isNotBlank())
            assertTrue(entry.bullets.isNotEmpty())
            assertTrue(entry.bullets.all { it.isNotBlank() })
        }
        val versions = Changelog.entries.map { it.version }
        for (i in 0 until versions.lastIndex) {
            assertEquals(
                "${versions[i]} 应高于 ${versions[i + 1]}",
                1, VersionCompare.compare(versions[i], versions[i + 1]),
            )
        }
    }

    // ---------- 下载批量选择 ----------

    @Test
    fun downloadSelectionToggleAndSelectAll() {
        val all = listOf("/dl/a.mp3", "/dl/b.mp3", "/dl/c.mp3")
        var selected = emptySet<String>()
        selected = DownloadSelection.toggle(selected, "/dl/a.mp3")
        assertEquals(setOf("/dl/a.mp3"), selected)
        selected = DownloadSelection.toggle(selected, "/dl/a.mp3")
        assertTrue(selected.isEmpty())

        selected = DownloadSelection.toggleAll(selected, all)
        assertTrue(DownloadSelection.isAllSelected(selected, all))
        selected = DownloadSelection.toggleAll(selected, all)
        assertTrue(selected.isEmpty())
        assertFalse(DownloadSelection.isAllSelected(selected, emptyList()))

        // 删除后剔除已不存在的 path
        assertEquals(
            setOf("/dl/b.mp3"),
            DownloadSelection.retainExisting(
                setOf("/dl/a.mp3", "/dl/b.mp3"), listOf("/dl/b.mp3", "/dl/c.mp3"),
            ),
        )
    }
}
