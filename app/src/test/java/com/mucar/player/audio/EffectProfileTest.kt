package com.mucar.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectProfileTest {

    @Test
    fun presetsComplete() {
        assertEquals(6, EffectPresets.official.size)
        // 豪华5 + Aventador
        assertEquals(6, EffectPresets.luxury.size)
        assertNotNull(EffectPresets.find("car_aventador"))
        EffectPresets.builtIn.forEach {
            assertEquals(10, it.eqBandsDb.size)
            assertTrue(it.bassBoost in 0..100)
            assertTrue(it.surround in 0..100)
            assertTrue(it.reverb in 0..100)
        }
        val aventador = EffectPresets.find("car_aventador")!!
        // 超跑座舱：低频与环绕都拉得比普通豪华款更猛
        assertTrue(aventador.eqBandsDb[0] >= 6f)
        assertTrue(aventador.surround >= 80)
    }

    @Test
    fun eqMappingInterpolatesAndPreGain() {
        val profile = EffectPresets.find("fx_bass")!!
        // 62Hz 处应接近 +6dB 再叠防削顶预增益（负值）
        val at62 = EqMapping.gainAt(profile, 62f)
        assertTrue(at62 < 6f && at62 > 0f)
        assertTrue(profile.preGainDb < 0f)
        // 设备只有5段也能映射，钳制到设备范围
        val mapped = EqMapping.mapToDeviceBands(
            profile, listOf(60f, 230f, 910f, 3600f, 14000f), -1500, 1500)
        assertEquals(5, mapped.size)
        assertTrue(mapped.all { it in -1500..1500 })
        assertTrue(mapped[0] > mapped[2])
    }

    @Test
    fun legacyMigration() {
        // 旧预设映射
        assertEquals("fx_bass", EffectPresets.fromLegacy("car_bass", 84, 44, 56, 45, 45).id)
        assertEquals("off", EffectPresets.fromLegacy("off", 50, 50, 50, 0, 0).id)
        // 自定义三锚点转10段：低音拉满时低频段最高
        val custom = EffectPresets.fromLegacy("custom", 100, 50, 50, 30, 25)
        assertEquals(10, custom.eqBandsDb.size)
        assertTrue(custom.eqBandsDb[0] > custom.eqBandsDb[5])
        assertEquals(100, custom.bassBoost)
        assertEquals(30, custom.surround)
    }

    @Test
    fun jsonRoundTripAndValidation() {
        val p = EffectPresets.find("car_burmester")!!
        val decoded = EffectProfileJson.decode(EffectProfileJson.encode(p))!!
        assertEquals(p.name, decoded.name)
        assertEquals(p.eqBandsDb, decoded.eqBandsDb)
        assertEquals(p.bassBoost, decoded.bassBoost)
        // 导入伪装官方分类被降级为自定义
        assertEquals(EffectCategory.CUSTOM, decoded.category)
        // 列表往返
        val list = EffectProfileJson.decodeList(
            EffectProfileJson.encodeList(EffectPresets.luxury))
        assertEquals(6, list.size)
        // 非法输入
        assertNull(EffectProfileJson.decode("not json"))
        assertNull(EffectProfileJson.decode("""{"version":99}"""))
        assertNull(EffectProfileJson.decode(
            """{"version":1,"name":"x","eqBandsDb":[1,2,3]}"""))
        // 数值钳制
        val wild = EffectProfileJson.decode(
            """{"version":1,"name":"野","eqBandsDb":[99,0,0,0,0,0,0,0,0,-99],"bassBoost":500,"surround":-5}""")!!
        assertEquals(12f, wild.eqBandsDb[0], 0.01f)
        assertEquals(-12f, wild.eqBandsDb[9], 0.01f)
        assertEquals(100, wild.bassBoost)
        assertEquals(0, wild.surround)
    }

    @Test
    fun loudnessNormalizationGain() {
        // -20 LUFS 目标 -14，应 +6（钳制上限）但受峰值约束
        assertEquals(6.0, LoudnessNormalization.gainDb(-20.0, -10.0), 0.01)
        // 峰值 -2dBFS 时最多 +1
        assertEquals(1.0, LoudnessNormalization.gainDb(-20.0, -2.0), 0.01)
        // 太响的歌往下压
        assertEquals(-6.0, LoudnessNormalization.gainDb(-8.0, -0.5), 0.01)
        // 静音/无效不增益
        assertEquals(0.0, LoudnessNormalization.gainDb(-80.0, -20.0), 0.01)
        // 缓存键随文件变化
        val k1 = LoudnessNormalization.cacheKey("content://a", 100, 1)
        assertTrue(k1 != LoudnessNormalization.cacheKey("content://a", 101, 1))
        assertEquals(k1, LoudnessNormalization.cacheKey("content://a", 100, 1))
    }

    @Test
    fun qualityLabelLosslessPassthrough() {
        assertEquals("FLAC · 96kHz · 24bit · 无损 · 直通",
            AudioQualityLabel.label("flac", 96000, 24, 0, true, effectsOff = true))
        assertEquals("FLAC · 44.1kHz · 16bit · 无损",
            AudioQualityLabel.label("FLAC", 44100, 16, 0, true, effectsOff = false))
        assertEquals("MP3 · 44.1kHz · 320kbps",
            AudioQualityLabel.label("mp3", 44100, 0, 320, false, effectsOff = true))
    }
}
