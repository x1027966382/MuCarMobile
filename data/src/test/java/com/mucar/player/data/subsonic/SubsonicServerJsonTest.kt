package com.mucar.player.data.subsonic

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 服务器密码加密落盘的纯逻辑测试：SecretBox 依赖 AndroidKeyStore 跑不了 JVM 单测，
 * 这里注入假加解密验证序列化/迁移口径，真机加解密由 SecretBox 既有路径保证。
 */
class SubsonicServerJsonTest {

    // 假加解密：可逆且密文不含明文子串
    private val encrypt: (String) -> String =
        { if (it.isEmpty()) "" else "E:" + it.reversed() }
    private val decrypt: (String) -> String =
        { if (it.startsWith("E:")) it.drop(2).reversed() else "" }

    private fun server(password: String) = SubsonicServer(
        id = 7L, name = "NAS", baseUrl = "http://nas:4533",
        username = "u", password = password, enabled = true, lossless = false,
    )

    @Test fun `加密往返且落盘无明文字段`() {
        val raw = SubsonicServerJson.encode(listOf(server("pw-secret")), encrypt)!!
        assertFalse(raw.contains("pw-secret"))
        val o = JSONArray(raw).getJSONObject(0)
        assertFalse(o.has("password"))
        assertEquals("E:terces-wp", o.getString("passwordEnc"))

        val decoded = SubsonicServerJson.decode(raw, decrypt)
        assertFalse(decoded.hasLegacyPlaintext)
        assertEquals(listOf(server("pw-secret")), decoded.servers)
    }

    @Test fun `空密码往返`() {
        val raw = SubsonicServerJson.encode(listOf(server("")), encrypt)!!
        assertEquals("", JSONArray(raw).getJSONObject(0).getString("passwordEnc"))
        val decoded = SubsonicServerJson.decode(raw, decrypt)
        assertFalse(decoded.hasLegacyPlaintext)
        assertEquals("", decoded.servers[0].password)
    }

    @Test fun `旧明文可读且标记迁移回写后明文消失`() {
        val legacy = """[{"id":7,"name":"NAS","baseUrl":"http://nas:4533",""" +
            """"username":"u","password":"pw-secret","enabled":true,"lossless":false}]"""
        val decoded = SubsonicServerJson.decode(legacy, decrypt)
        assertTrue(decoded.hasLegacyPlaintext)
        assertEquals("pw-secret", decoded.servers[0].password)

        // load 触发的回写 = encode(decoded)，之后再读不再标记迁移
        val rewritten = SubsonicServerJson.encode(decoded.servers, encrypt)!!
        assertFalse(rewritten.contains("pw-secret"))
        val again = SubsonicServerJson.decode(rewritten, decrypt)
        assertFalse(again.hasLegacyPlaintext)
        assertEquals("pw-secret", again.servers[0].password)
    }

    @Test fun `密文与旧明文并存时密文优先仍标记清理`() {
        val raw = """[{"id":7,"name":"NAS","baseUrl":"http://nas:4533",""" +
            """"username":"u","password":"old-plain","passwordEnc":"E:terces-wp"}]"""
        val decoded = SubsonicServerJson.decode(raw, decrypt)
        assertTrue(decoded.hasLegacyPlaintext)
        assertEquals("pw-secret", decoded.servers[0].password)
    }

    @Test fun `备份恢复形状空密码不崩不标记迁移`() {
        val raw = """[{"id":7,"name":"NAS","baseUrl":"http://nas:4533",""" +
            """"username":"u","password":""}]"""
        val decoded = SubsonicServerJson.decode(raw, decrypt)
        assertFalse(decoded.hasLegacyPlaintext)
        assertEquals("", decoded.servers[0].password)
    }

    @Test fun `加密失败拒绝落盘`() {
        assertNull(SubsonicServerJson.encode(listOf(server("pw"))) { "" })
        // 空密码不依赖加密，照常可存
        assertTrue(
            SubsonicServerJson.encode(listOf(server(""))) { "" } != null,
        )
    }

    @Test fun `toString不露密码`() {
        assertFalse(server("pw-secret").toString().contains("pw-secret"))
    }
}
