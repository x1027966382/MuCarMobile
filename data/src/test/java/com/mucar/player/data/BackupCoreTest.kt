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
                .toString())
            // 服务器真实存储：mucar 文件的 subsonic_servers 键，密码为密文字段
            .put("subsonic_servers", JSONArray().put(JSONObject()
                .put("id", 7L).put("name", "NAS").put("baseUrl", "http://nas:4533")
                .put("username", "u").put("passwordEnc", "cipher-pw")).toString()))
        .put("mucar_playlists", JSONObject()
            .put("playlists", JSONArray().put(JSONObject()
                .put("name", "喜欢").put("ids", JSONArray(listOf(1L, 2L)))).toString())
            .put("playCounts", JSONObject().put("1", 3).toString())
            .put("recent", JSONArray(listOf(5L)).toString()))

    @Test fun `导出剔除密钥与会话插件变量值服务器密码`() {
        val json = BackupCore.buildBackup(
            snapshot(), BackupCore.Category.entries.toSet(), "2026-12-24 12:00:00",
        )
        assertFalse(json.contains("cipher-secret"))
        assertFalse(json.contains("MY-SECRET"))
        assertFalse(json.contains("cipher-pw"))
        assertFalse(json.contains("passwordEnc"))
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

    private fun serversJson(vararg entries: JSONObject): String =
        JSONArray().apply { entries.forEach { put(it) } }.toString()

    private fun serverEntry(
        baseUrl: String, username: String, extra: JSONObject.() -> Unit = {},
    ): JSONObject = JSONObject()
        .put("id", 1L).put("name", "S").put("baseUrl", baseUrl)
        .put("username", username).apply(extra)

    private fun backupWithServers(servers: String): String = JSONObject()
        .put("_meta", JSONObject().put("version", 2).put("exportedAt", "t"))
        .put("prefs", JSONObject().put("mucar", JSONObject()
            .put("subsonic_servers", servers)))
        .toString()

    @Test fun `服务器归Servers分类且只选设置不导出`() {
        val onlySettings = BackupCore.buildBackup(
            snapshot(), setOf(BackupCore.Category.Settings), "t",
        )
        assertFalse(onlySettings.contains("http://nas:4533"))
        val onlyServers = BackupCore.buildBackup(
            snapshot(), setOf(BackupCore.Category.Servers), "t",
        )
        assertTrue(onlyServers.contains("http://nas:4533"))
        assertFalse(onlyServers.contains("cipher-pw"))
        val preview = BackupCore.preview(onlyServers)!!
        assertEquals(1, preview.categories
            .first { it.category == BackupCore.Category.Servers }.itemCount)
    }

    @Test fun `追加恢复保留当前密文且备份新服务器剥密码`() {
        val current = JSONObject().put("mucar", JSONObject().put(
            "subsonic_servers",
            serversJson(serverEntry("http://nas:4533", "u") {
                put("passwordEnc", "cipher-current")
            }),
        ))
        // 旧备份残留明文 password、新备份残留 passwordEnc，都不得导入
        val backup = backupWithServers(serversJson(
            serverEntry("http://nas:4533", "u") { put("password", "pw-old") },
            serverEntry("http://nas2:4533", "v") { put("passwordEnc", "cipher-bak") },
        ))
        val merged = BackupCore.merge(
            current, backup, setOf(BackupCore.Category.Servers),
            BackupCore.RestoreMode.Append,
        )!!
        val raw = merged.getJSONObject("mucar").getString("subsonic_servers")
        assertFalse(raw.contains("pw-old"))
        assertFalse(raw.contains("cipher-bak"))
        val arr = JSONArray(raw)
        assertEquals(2, arr.length())
        val kept = arr.getJSONObject(0)
        assertEquals("cipher-current", kept.getString("passwordEnc"))
        val added = arr.getJSONObject(1)
        assertEquals("", added.getString("password"))
        assertFalse(added.has("passwordEnc"))
    }

    @Test fun `追加恢复备份无服务器时当前密文原样保留`() {
        val current = JSONObject().put("mucar", JSONObject().put(
            "subsonic_servers",
            serversJson(serverEntry("http://nas:4533", "u") {
                put("passwordEnc", "cipher-current")
            }),
        ))
        val backup = backupWithServers("[]")
        val merged = BackupCore.merge(
            current, backup, setOf(BackupCore.Category.Servers),
            BackupCore.RestoreMode.Append,
        )!!
        val raw = merged.getJSONObject("mucar").getString("subsonic_servers")
        assertTrue(raw.contains("cipher-current"))
    }

    @Test fun `替换恢复剥密码需重填且旧备份空密码不崩`() {
        val current = JSONObject().put("mucar", JSONObject().put(
            "subsonic_servers",
            serversJson(serverEntry("http://nas:4533", "u") {
                put("passwordEnc", "cipher-current")
            }),
        ))
        val backup = backupWithServers(serversJson(
            serverEntry("http://nas:4533", "u") { put("password", "") },
        ))
        val merged = BackupCore.merge(
            current, backup, setOf(BackupCore.Category.Servers),
            BackupCore.RestoreMode.Replace,
        )!!
        val o = JSONArray(
            merged.getJSONObject("mucar").getString("subsonic_servers"),
        ).getJSONObject(0)
        assertEquals("", o.getString("password"))
        assertFalse(o.has("passwordEnc"))
    }

    @Test fun `旧备份独立文件形状折叠恢复且剥明文`() {
        val backup = JSONObject()
            .put("_meta", JSONObject().put("version", 2).put("exportedAt", "t"))
            .put("prefs", JSONObject().put("subsonic_servers", JSONObject()
                .put("servers", serversJson(
                    serverEntry("http://nas:4533", "u") {
                        put("password", "pw-secret")
                    },
                ))))
            .toString()
        val merged = BackupCore.merge(
            JSONObject(), backup, setOf(BackupCore.Category.Servers),
            BackupCore.RestoreMode.Append,
        )!!
        val raw = merged.getJSONObject("mucar").getString("subsonic_servers")
        assertFalse(raw.contains("pw-secret"))
        assertEquals(1, JSONArray(raw).length())
        assertFalse(merged.has("subsonic_servers"))
    }

    @Test fun `服务器值解析失败时剥离不带原文`() {
        val out = BackupCore.sanitizeValue(
            "mucar", "subsonic_servers", "not-json-pw-secret",
        )
        assertEquals("[]", out)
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
