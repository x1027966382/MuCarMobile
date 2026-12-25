package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.4.15 日志集中脱敏：密钥/账号密码类不出现在日志。 */
class LogRedactorTest {

    @Test
    fun urlQuerySecretsRedacted() {
        val out = LogRedactor.redact(
            "插件请求 https://api.example.cn/music?key=abc123&quality=320k&token=xyz789 -> HTTP 200",
        )
        assertTrue(out.contains("key=***"))
        assertTrue(out.contains("token=***"))
        assertTrue(out.contains("quality=320k"))
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("xyz789"))
    }

    @Test
    fun multiParamAndCaseInsensitive() {
        val out = LogRedactor.redact("API_KEY=AAA&Access_Token=BBB&sign=CCC&id=12345")
        assertEquals("API_KEY=***&Access_Token=***&sign=***&id=12345", out)
    }

    @Test
    fun jsonAndHeaderForms() {
        assertEquals(
            """{"token":"***","name":"晴天"}""",
            LogRedactor.redact("""{"token":"secretvalue","name":"晴天"}"""),
        )
        assertEquals(
            "Authorization: ***",
            LogRedactor.redact("Authorization: Bearer abc.def.ghi"),
        )
        assertEquals(
            "Cookie: ***",
            LogRedactor.redact("Cookie: sessionid=abc; uid=42"),
        )
        assertTrue(LogRedactor.redact("password: hunter2 登录失败").contains("password: ***"))
        assertTrue(LogRedactor.redact("密码：hunter2").contains("密码：***"))
    }

    @Test
    fun subsonicAndUserinfoAndJwt() {
        val out = LogRedactor.redact(
            "https://nas.local/rest/ping?u=zero&t=deadbeef&s=salt123&v=1.16",
        )
        assertFalse(out.contains("zero"))
        assertFalse(out.contains("deadbeef"))
        assertFalse(out.contains("salt123"))
        assertTrue(out.contains("v=1.16"))
        assertEquals(
            "https://***@nas.local/music",
            LogRedactor.redact("https://zero:hunter2@nas.local/music"),
        )
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signaturepart"
        assertFalse(LogRedactor.redact("凭证 $jwt 过期").contains(jwt))
    }

    @Test
    fun normalTextNotHarmed() {
        // 歌名/歌手/路径/普通 key 单词不应被改
        val lines = listOf(
            "竞速命中 晴天 -> 安妮独家插件[kw] 838ms",
            "播放 /storage/emulated/0/Music/周杰伦 - 晴天.flac",
            "the key to my heart - 某歌手",
            "monkey=banana 不是敏感键",
            "音质 320k 时长 269s 采样率 44100Hz",
            "搜索词=\"心墙|郭静\" 未命中",
        )
        for (line in lines) assertEquals(line, LogRedactor.redact(line))
    }

    @Test
    fun chineseContextMixed() {
        val out = LogRedactor.redact("插件测试失败：密钥=abc123 已失效，歌曲《不得不爱》")
        assertTrue(out.contains("密钥=***"))
        assertTrue(out.contains("《不得不爱》"))
        assertFalse(out.contains("abc123"))
    }
}
