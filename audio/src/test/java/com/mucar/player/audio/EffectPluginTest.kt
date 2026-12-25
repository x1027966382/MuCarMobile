package com.mucar.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectPluginTest {

    private val aventador = """
        {"format":"mumusic-effect","formatVersion":1,"name":"Aventador 风格",
         "author":"MuMusic","version":"1.0.0","description":"超跑座舱",
         "eq":[7,7,5,-2,-2,1,3,5,5,4],"bass":90,"surround":85,
         "reverb":8,"loudness":30,"preGainDb":-6.0}
    """.trimIndent()

    @Test
    fun decodeSinglePlugin() {
        val list = EffectPlugin.decode(aventador)
        assertEquals(1, list.size)
        val p = list[0]
        assertEquals("Aventador 风格", p.name)
        assertEquals("MuMusic", p.author)
        assertEquals("1.0.0", p.effectVersion)
        assertEquals(7f, p.eqBandsDb[0], 0.01f)
        assertEquals(90, p.bassBoost)
        assertEquals(85, p.surround)
        assertEquals(8, p.reverb)
        assertEquals(30, p.loudnessCompensation)
        assertEquals(-6f, p.preGainDb, 0.01f)
        assertEquals(EffectCategory.CUSTOM, p.category)
    }

    @Test
    fun decodeBundleAndAliasesAndRejects() {
        val bundle = """{"format":"mumusic-effect-bundle","formatVersion":1,"effects":[
            $aventador,
            {"format":"mumusic-effect","name":"别名","eqBandsDb":[0,0,0,0,0,0,0,0,0,0],
             "bassBoost":10,"loudnessCompensation":5,"desc":"x"}]}"""
        assertEquals(2, EffectPlugin.decode(bundle).size)
        assertEquals(2, EffectPlugin.decode("[$aventador,$aventador]").size)
        // 非本格式 / 版本太高 / EQ 段数不对 / 无名 一律拒绝
        assertTrue(EffectPlugin.decode("""{"name":"x"}""").isEmpty())
        assertTrue(EffectPlugin.decode(
            aventador.replace("\"formatVersion\":1", "\"formatVersion\":99")).isEmpty())
        assertTrue(EffectPlugin.decode(
            """{"format":"mumusic-effect","name":"x","eq":[1,2,3]}""").isEmpty())
        assertTrue(EffectPlugin.decode("not json").isEmpty())
        // 数值钳制：EQ ±12、强度 0..100、预增益只衰减
        val wild = EffectPlugin.decode(
            """{"format":"mumusic-effect","name":"野","eq":[99,0,0,0,0,0,0,0,0,-99],
               "bass":500,"surround":-5,"preGainDb":6}""")[0]
        assertEquals(12f, wild.eqBandsDb[0], 0.01f)
        assertEquals(100, wild.bassBoost)
        assertEquals(0, wild.surround)
        assertEquals(0f, wild.preGainDb, 0.01f)
    }

    @Test
    fun encodeRoundTrip() {
        val p = EffectPlugin.decode(aventador)[0]
        val again = EffectPlugin.decode(EffectPlugin.encode(p))[0]
        assertEquals(p.name, again.name)
        assertEquals(p.author, again.author)
        assertEquals(p.eqBandsDb, again.eqBandsDb)
        assertEquals(p.bassBoost, again.bassBoost)
        assertEquals(p.preGainDb, again.preGainDb, 0.01f)
        // 持久化往返保留作者/版本/预增益
        val stored = EffectProfileJson.decode(EffectProfileJson.encode(p))!!
        assertEquals("MuMusic", stored.author)
        assertEquals(-6f, stored.preGainDb, 0.01f)
    }

    /** 每个插件参数都必须改变写进系统效果器的值——不是表面展示。 */
    @Test
    fun everyParameterReachesAudioChain() {
        val base = EffectPlugin.decode(aventador)[0]
        val freqs = listOf(60f, 230f, 910f, 3600f, 14000f)
        // EQ：改低频段 → 设备频段电平变化；关闭 → 全 0
        val eqOn = EffectChainMapping.eqBandLevels(base, true, freqs, -1500, 1500)
        val eqFlat = EffectChainMapping.eqBandLevels(
            base.copy(eqBandsDb = List(10) { 0f }, preGainDbOverride = 0f),
            true, freqs, -1500, 1500)
        assertTrue(eqOn[0] > eqFlat[0]) // 预增益后低频仍高于平直
        assertTrue(eqOn[0] - eqOn[2] > 500) // 低频比中频高 5dB+，曲线形状可听
        assertTrue(EffectChainMapping.eqBandLevels(base, false, freqs, -1500, 1500)
            .all { it == 0 })
        // 预增益：-6dB 整体压低每一频段约 600 毫贝尔
        val noPre = EffectChainMapping.eqBandLevels(
            base.copy(preGainDbOverride = 0f), true, freqs, -1500, 1500)
        assertTrue(noPre.zip(eqOn).all { (a, b) -> a - b in 500..700 })
        // 低音/环绕/响度：0..100 → 系统强度单调映射到满量程
        assertEquals(900.toShort(), EffectChainMapping.bassStrength(base))
        assertEquals(850.toShort(), EffectChainMapping.surroundStrength(base))
        assertEquals(450, EffectChainMapping.loudnessGainMilliBel(base))
        assertEquals(0.toShort(),
            EffectChainMapping.bassStrength(base.copy(bassBoost = 0)))
        // 混响：强度改变房间电平/衰减/湿声；降级档位随强度走
        val dry = EffectChainMapping.reverbParams(8)
        val wet = EffectChainMapping.reverbParams(85)
        assertTrue(wet.roomLevelMilliBel > dry.roomLevelMilliBel)
        assertTrue(wet.decayTimeMs > dry.decayTimeMs + 1500)
        assertTrue(wet.reverbLevelMilliBel > dry.reverbLevelMilliBel)
        assertEquals(0, EffectChainMapping.presetReverbTier(8))
        assertEquals(3, EffectChainMapping.presetReverbTier(85))
        // 签名随参数变，次级播放器混音同步不会漏更新
        assertTrue(base.signature() != base.copy(bassBoost = 10).signature())
        assertTrue(base.signature() != base.copy(preGainDbOverride = -1f).signature())
    }
}
