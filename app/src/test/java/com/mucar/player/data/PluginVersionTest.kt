package com.mucar.player.data

import com.mucar.player.data.online.PluginInstall
import com.mucar.player.data.online.PluginStore
import com.mucar.player.data.online.PluginVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 插件版本防降级 + appVersion 要求判定 + 安装合并。 */
class PluginVersionTest {

    @Test
    fun compareVersions() {
        assertTrue(PluginVersion.compare("1.2.0", "1.10.0")!! < 0)
        assertTrue(PluginVersion.compare("v2.0", "1.9.9")!! > 0)
        assertEquals(0, PluginVersion.compare("1.0.0", "1.0"))
        assertTrue(PluginVersion.compare("1.0.0", "1.0.0-beta")!! > 0)
        assertTrue(PluginVersion.compare("1.0.0-beta.2", "1.0.0-beta.10")!! < 0)
        assertNull(PluginVersion.compare("", "1.0.0"))
        assertNull(PluginVersion.compare("abc", "1.0.0"))
        assertNull(PluginVersion.compare("1.x", "1.0.0"))
    }

    @Test
    fun satisfiesRanges() {
        assertEquals(true, PluginVersion.satisfies("1.0.0", ">0.0.0"))
        assertEquals(true, PluginVersion.satisfies("1.0.0", ">=1.0.0"))
        assertEquals(false, PluginVersion.satisfies("1.0.0", ">1.0.0"))
        assertEquals(true, PluginVersion.satisfies("1.0.0", "^1.0.0"))
        assertEquals(false, PluginVersion.satisfies("2.0.0", "^1.0.0"))
        assertEquals(true, PluginVersion.satisfies("1.2.9", "~1.2.3"))
        assertEquals(false, PluginVersion.satisfies("1.3.0", "~1.2.3"))
        assertEquals(true, PluginVersion.satisfies("1.2.5", "1.2.x"))
        assertEquals(false, PluginVersion.satisfies("1.3.0", "1.2.x"))
        assertEquals(true, PluginVersion.satisfies("1.5.0", ">=1.0.0 <2.0.0"))
        assertEquals(false, PluginVersion.satisfies("2.5.0", ">=1.0.0 <2.0.0"))
        assertEquals(true, PluginVersion.satisfies("3.0.0", "<1.0.0 || >=3.0.0"))
        assertEquals(true, PluginVersion.satisfies("1.5.0", "1.2.3 - 2.3.4"))
        assertEquals(true, PluginVersion.satisfies("1.0.0", ""))
        assertEquals(true, PluginVersion.satisfies("1.0.0", "*"))
        assertNull(PluginVersion.satisfies("1.0.0", "不是版本"))
    }

    @Test
    fun appVersionWarningOnlyWhenMismatch() {
        assertEquals("", PluginVersion.appVersionWarning("", "1.0.0"))
        assertEquals("", PluginVersion.appVersionWarning(">0.0.0", "1.0.0"))
        assertTrue(
            PluginVersion.appVersionWarning(">2.0.0", "1.0.0")
                .contains("可能不兼容"),
        )
        assertTrue(
            PluginVersion.appVersionWarning("???", "1.0.0")
                .contains("无法解析"),
        )
    }

    private fun meta(
        name: String = "甲插件",
        version: String = "2.0.0",
        content: String = "old-content",
    ) = PluginStore.Meta(
        id = "id-1", name = name, version = version, author = "a",
        description = "", content = content, enabled = false,
        sha256 = PluginStore.computeSha256(content), priority = 3,
        sources = listOf("mf:甲插件"), actions = listOf("search"),
        disabledPlatforms = listOf("mf:甲插件"),
        userVars = mapOf("key1" to "secret-value", "gone" to "x"),
        userVariables = listOf(PluginStore.UserVariable("key1")),
    )

    private fun init(
        name: String = "甲插件",
        version: String = "1.0.0",
    ) = PluginStore.InitResult(
        ok = true, name = name, version = version, author = "b",
        description = "new", sources = listOf("mf:甲插件"),
        actions = listOf("search", "musicUrl"),
        userVariables = listOf(PluginStore.UserVariable("key1")),
        srcUrl = "https://example.com/p.js",
        appVersionReq = ">0.0.0",
    )

    @Test
    fun downgradeRefusedKeepsExisting() {
        val current = listOf(meta())
        val result = PluginInstall.merge(current, "new-old-content", init())
        assertEquals(PluginInstall.Outcome.DOWNGRADE_REFUSED, result.outcome)
        assertEquals(current, result.list)
        assertTrue(result.message.contains("拒绝降级"))
        assertTrue(
            PluginInstall.downgradeNote(current, init())!!
                .contains("将拒绝降级"),
        )
    }

    @Test
    fun unknownNewVersionCannotOverwriteKnown() {
        val result = PluginInstall.merge(
            listOf(meta()), "content-x", init(version = ""),
        )
        assertEquals(PluginInstall.Outcome.DOWNGRADE_REFUSED, result.outcome)
    }

    @Test
    fun upgradePreservesUserState() {
        val result = PluginInstall.merge(
            listOf(meta()), "new-content", init(version = "2.1.0"),
        )
        assertEquals(PluginInstall.Outcome.UPDATED, result.outcome)
        val updated = result.list.single()
        assertEquals("id-1", updated.id)
        assertEquals(3, updated.priority)
        assertFalse(updated.enabled)
        assertEquals(listOf("mf:甲插件"), updated.disabledPlatforms)
        // 已填变量保留、已移除声明的变量清掉
        assertEquals(mapOf("key1" to "secret-value"), updated.userVars)
        assertEquals("2.1.0", updated.version)
        assertEquals("https://example.com/p.js", updated.srcUrl)
        assertTrue(result.message.contains("2.0.0 → 2.1.0"))
    }

    @Test
    fun sameContentUnchangedAndNewInstallAppends() {
        val current = listOf(meta())
        val same = PluginInstall.merge(current, "old-content", init())
        assertEquals(PluginInstall.Outcome.UNCHANGED, same.outcome)
        val fresh = PluginInstall.merge(
            current, "other-content", init(name = "乙插件", version = "0.1"),
        )
        assertEquals(PluginInstall.Outcome.INSTALLED, fresh.outcome)
        assertEquals(2, fresh.list.size)
        assertEquals(4, fresh.list.last().priority)
    }

    @Test
    fun equalVersionDifferentContentUpdates() {
        val result = PluginInstall.merge(
            listOf(meta()), "patched-content", init(version = "2.0.0"),
        )
        assertEquals(PluginInstall.Outcome.UPDATED, result.outcome)
        assertEquals("patched-content", result.list.single().content)
    }
}
