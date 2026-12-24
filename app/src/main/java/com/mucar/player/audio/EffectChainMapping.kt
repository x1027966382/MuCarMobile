package com.mucar.player.audio

/**
 * 插件参数 → 系统 AudioEffect 实际写入值的纯映射（可单测）。
 * AudioEffectEngine.applyInternal 只负责把这里算出的值写进
 * Equalizer/BassBoost/Virtualizer/LoudnessEnhancer/EnvironmentalReverb，
 * 保证 .mueffect.json 每个参数都真进音频链、不是表面展示。
 */
object EffectChainMapping {

    /** EQ 每设备频段毫贝尔（含预增益）；关闭时全 0。 */
    fun eqBandLevels(
        profile: EffectProfile, on: Boolean,
        centerFreqsHz: List<Float>, loMilliBel: Int, hiMilliBel: Int,
    ): List<Int> = if (on) {
        EqMapping.mapToDeviceBands(profile, centerFreqsHz, loMilliBel, hiMilliBel)
    } else List(centerFreqsHz.size) { 0 }

    /** BassBoost strength 0..1000。 */
    fun bassStrength(profile: EffectProfile): Short =
        (profile.bassBoost.coerceIn(0, 100) / 100f * 1000f).toInt().toShort()

    /** Virtualizer strength 0..1000。 */
    fun surroundStrength(profile: EffectProfile): Short =
        (profile.surround.coerceIn(0, 100) / 100f * 1000f).toInt().toShort()

    /** LoudnessEnhancer targetGain 毫贝尔 0..1500。 */
    fun loudnessGainMilliBel(profile: EffectProfile): Int =
        (profile.loudnessCompensation.coerceIn(0, 100) / 100f * 1500f).toInt()

    data class ReverbParams(
        val roomLevelMilliBel: Short,
        val decayTimeMs: Int,
        val reverbLevelMilliBel: Short,
        val diffusionPermille: Short,
        val densityPermille: Short,
    )

    /** EnvironmentalReverb 参数：强度 0..100 线性映射房间/衰减/湿声。 */
    fun reverbParams(strength: Int): ReverbParams {
        val s = strength.coerceIn(0, 100)
        return ReverbParams(
            roomLevelMilliBel = (-2000 + s * 20).toShort(),
            decayTimeMs = 800 + s * 27,
            reverbLevelMilliBel = (-2400 + s * 18).toShort(),
            diffusionPermille = 700,
            densityPermille = 700,
        )
    }

    /** PresetReverb 降级档位（0=小房间 1=中 2=大 3=大厅，与 Android 常量同序）。 */
    fun presetReverbTier(strength: Int): Int = when {
        strength < 25 -> 0
        strength < 50 -> 1
        strength < 75 -> 2
        else -> 3
    }
}
