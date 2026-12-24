package com.mucar.player.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCoreTest {

    private fun snapshot(): JSONObject = JSONObject()
        .put("mucar", JSONObject()
            .put("sortMode", 1)
            .put("lrcApiAuthEnc", "cipher-secret")
            .put("webDavBackupPasswordEnc", "cipher2")
            .put("lastSessionIds", "1,2")
            .put("default::favorites", JSONArray(listOf("10", "11")))
            .put("jsSources", JSONArray().put(JSONObject()
                .put("id", "p1").put("name", "插件A")
                .put("userVars", JSONObject().put("key", "MY-SECRET")))
                .toString()))
        .put("mucar_playlists", JSONObject()
            .put("playlists", JSONArray().put(JSONObject()
                .put("name", "喜欢").put("ids", JSONArray(listOf(1L, 2L)))).toString())
            .put("playCounts", JSONObject().put("1", 3).toString())
            .put("recent", JSONArray(listOf(5L)).toString()))
        .put("subsonic_servers", JSONObject()
            .put("servers", JSONArray().put(JSONObject()
                .put("name", "NAS").put("baseUrl", "http://nas:4533")
                .put("username", "u").put("password", "pw-secret")).toString()))

    @Test fun `导出剔除密钥与会话插件变量值服务器密码`() {
        val json = BackupCore.buildBackup(
            snapshot(), BackupCore.Category.entries.toSet(), "2026-12-24 12:00:00",
        )
        assertFalse(json.contains("cipher-secret"))
        assertFalse(json.contains("MY-SECRET"))
        assertFalse(json.contains("pw-secret"))
        assertFalse(json.contains("lastSessionIds"))
        assertTrue(json.contains("插件A"))
        assertTrue(json.contains("http://nas:4533"))
    }

    @Test fun `勾选分类只导出所选`() {
        val json = BackupCore.buildBackup(
            snapshot(), setOf(BackupCore.Category.Playlists), "t",
        )
        val prefs = JSONObject(json).getJSONObject("prefs")
        assertTrue(prefs.has("mucar_playlists"))
        assertFalse(prefs.has("mucar"))
    }

    @Test fun `预览给出分类与计数`() {
        val json = BackupCore.buildBackup(
            snapshot(), BackupCore.Category.entries.toSet(), "2026-12-24 12:00:00",
        )
        val preview = BackupCore.preview(json)
        assertNotNull(preview)
        val byCat = preview!!.categories.associateBy { it.category }
        assertEquals(1, byCat[BackupCore.Category.Playlists]?.itemCount)
        assertEquals(2, byCat[BackupCore.Category.FavoritesHistory]?.itemCount)
        assertEquals(1, byCat[BackupCore.Category.Plugins]?.itemCount)
        assertEquals("2026-12-24 12:00:00", preview.exportedAt)
        assertNull(BackupCore.preview("not json"))
        assertNull(BackupCore.preview("""{"_meta":{"version":99},"prefs":{}}"""))
    }

    @Test fun `追加合并歌单收藏计数不覆盖设置`() {
        val backup = BackupCore.buildBackup(
            snapshot(), BackupCore.Category.entries.toSet(), "t",
        )
        val current = JSONObject()
            .put("mucar", JSONObject()
                .put("sortMode", 3)
                .put("default::favorites", JSONArray(listOf("11", "12"))))
            .put("mucar_playlists", JSONObject()
                .put("playlists", JSONArray()
                    .put(JSONObject().put("name", "喜欢")
                        .put("ids", JSONArray(listOf(2L, 3L))))
                    .put(JSONObject().put("name", "本地单")
                        .put("ids", JSONArray(listOf(9L)))).toString())
                .put("playCounts", JSONObject().put("1", 9).toString())
                .put("recent", JSONArray(listOf(7L, 5L)).toString()))
        val merged = BackupCore.merge(
            current, backup, BackupCore.Category.entries.toSet(),
            BackupCore.RestoreMode.Append,
        )!!
        // 设置追加不覆盖
        assertEquals(3, merged.getJSONObject("mucar").getInt("sortMode"))
        // 收藏并集
        val fav = merged.getJSONObject("mucar")
            .getJSONArray("default::favorites")
        assertEquals(setOf("10", "11", "12"),
            (0 until fav.length()).map { fav.optString(it) }.toSet())
        // 歌单同名合并 + 本地单保留
        val pls = JSONArray(merged.getJSONObject("mucar_playlists")
            .getString("playlists"))
        assertEquals(2, pls.length())
        val like = (0 until pls.length()).map { pls.getJSONObject(it) }
            .first { it.getString("name") == "喜欢" }
        val ids = like.getJSONArray("ids")
        assertEquals(listOf(2L, 3L, 1L),
            (0 until ids.length()).map { ids.optLong(it) })
        // 播放次数取大、最近播放备份在前去重
        assertEquals(9, JSONObject(merged.getJSONObject("mucar_playlists")
            .getString("playCounts")).getInt("1"))
        val recent = JSONArray(merged.getJSONObject("mucar_playlists")
            .getString("recent"))
        assertEquals(listOf(5L, 7L),
            (0 until recent.length()).map { recent.optLong(it) })
    }

    @Test fun `替换以备份为准并标记删除键`() {
        val backup = BackupCore.buildBackup(
            snapshot(), setOf(BackupCore.Category.Settings), "t",
        )
        val current = JSONObject().put("mucar", JSONObject()
            .put("sortMode", 3).put("onlyLocal", true))
        val merged = BackupCore.merge(
            current, backup, setOf(BackupCore.Category.Settings),
            BackupCore.RestoreMode.Replace,
        )!!
        assertEquals(1, merged.getJSONObject("mucar").getInt("sortMode"))
        assertFalse(merged.getJSONObject("mucar").has("onlyLocal"))
        val managed = BackupCore.managedKeys(
            current, setOf(BackupCore.Category.Settings),
        )
        assertEquals(setOf("sortMode", "onlyLocal"), managed["mucar"])
    }

    @Test fun `WebDAV地址解析与校验`() {
        assertEquals("http://nas:5005/backup/mumusic-backup.json",
            WebDavBackup.resolveFileUrl("http://nas:5005/backup/", "mumusic-backup.json"))
        assertEquals("http://nas:5005/backup/x.json",
            WebDavBackup.resolveFileUrl("http://nas:5005/backup", "x.json"))
        assertEquals("https://nas/dav/my.json",
            WebDavBackup.resolveFileUrl("https://nas/dav/my.json", "other.json"))
        assertNull(WebDavBackup.resolveFileUrl("ftp://nas/x", "x.json"))
        assertNotNull(WebDavBackup.validate(
            WebDavBackup.Config("", "u", "p")))
        assertNull(WebDavBackup.validate(
            WebDavBackup.Config("http://nas/dav/", "u", "p")))
    }
}
