package com.mucar.player.audio

import android.media.audiofx.BassBoost
import android.media.audiofx.EnvironmentalReverb
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EffectState(
    val profile: EffectProfile = EffectPresets.find("car_harman") ?: EffectPresets.off,
    val enabled: Boolean = true,
    val available: Boolean = false,
    val reverbAvailable: Boolean = false,
    val normalizationEnabled: Boolean = false,
    /** 重低音拉满（PCM DSP，独立于上方音效开关与预设） */
    val bassMaxEnabled: Boolean = false,
    val deviceKey: String = "",
    val deviceLabel: String = "",
) {
    val presetId: String get() = profile.id
    // 旧三锚点派生值（兼容诊断/旧调用方）：由对应频段 dB 反算 0..100
    val bass: Int get() = dbToAnchor(profile.eqBandsDb.getOrElse(1) { 0f })
    val mid: Int get() = dbToAnchor(profile.eqBandsDb.getOrElse(5) { 0f })
    val treble: Int get() = dbToAnchor(profile.eqBandsDb.getOrElse(7) { 0f })
    val surround: Int get() = profile.surround
    val loudness: Int get() = profile.loudnessCompensation

    private fun dbToAnchor(db: Float): Int =
        (50f + db / 12f * 50f).toInt().coerceIn(0, 100)
}

/**
 * 把系统 AudioEffect 挂到 ExoPlayer 的 audioSessionId 上。
 *
 * 一期：10 段 EQ（映射设备实际频段）+ 独立低音/环绕/混响/响度补偿。
 * 混响优先 EnvironmentalReverb，不支持降级 PresetReverb，再不支持就少一个维度。
 * 所有调用包 runCatching，厂商缺哪个效果都不崩。
 *
 * [persist]=false 用于智能混音次级播放器：只跟随主引擎参数，不落盘、不抢设备档案。
 */
/** 音效落盘接口（:audio 不反向依赖 :data 的 Prefs，由 :app 在启动时注入实现）。 */
interface EffectStore {
    fun loadEffect(): EffectState?
    fun saveEffect(state: EffectState)
    fun loadCustomEffectProfiles(): List<EffectProfile>
    fun saveCustomEffectProfiles(profiles: List<EffectProfile>)
    fun loadDeviceEffect(key: String): EffectState?
    fun saveDeviceEffect(key: String, label: String, state: EffectState)
}

class AudioEffectEngine(private val persist: Boolean = true) {


    /**
     * 重低音拉满开关下发口：主引擎由 PlayerHolder 接到主链尾处理器，
     * 次级引擎不接（次级处理器由 CrossfadeEngine 按主状态同步）。
     */
    var bassMaxListener: ((Boolean) -> Unit)? = null

    private var sessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudness: LoudnessEnhancer? = null
    private var envReverb: EnvironmentalReverb? = null
    private var presetReverb: PresetReverb? = null

    private val _state = MutableStateFlow(EffectState())
    val state: StateFlow<EffectState> = _state.asStateFlow()

    private val _customProfiles = MutableStateFlow<List<EffectProfile>>(emptyList())
    val customProfiles: StateFlow<List<EffectProfile>> = _customProfiles.asStateFlow()

    init {
        if (persist) {
            store?.loadEffect()?.let { _state.value = it }
            _customProfiles.value = store?.loadCustomEffectProfiles() ?: emptyList()
        }
    }

    /** ExoPlayer 准备好之后 audioSessionId 才有效，每次变化都要重新挂载。 */
    fun attach(newSessionId: Int) {
        if (newSessionId <= 0) return
        if (newSessionId == sessionId && equalizer != null) return
        releaseEffects()
        sessionId = newSessionId
        equalizer = runCatching { Equalizer(EFFECT_PRIORITY, newSessionId).apply { enabled = true } }.getOrNull()
        bassBoost = runCatching { BassBoost(EFFECT_PRIORITY, newSessionId) }.getOrNull()
        virtualizer = runCatching { Virtualizer(EFFECT_PRIORITY, newSessionId) }.getOrNull()
        loudness = runCatching { LoudnessEnhancer(newSessionId) }.getOrNull()
        envReverb = runCatching { EnvironmentalReverb(EFFECT_PRIORITY, newSessionId) }.getOrNull()
        if (envReverb == null) {
            presetReverb = runCatching { PresetReverb(EFFECT_PRIORITY, newSessionId) }.getOrNull()
        }
        applyInternal(
            _state.value.copy(
                available = equalizer != null,
                reverbAvailable = envReverb != null || presetReverb != null,
            ),
            save = false,
        )
    }

    fun selectPreset(presetId: String) {
        val preset = EffectPresets.find(presetId)
            ?: _customProfiles.value.firstOrNull { it.id == presetId }
            ?: return
        applyProfile(preset, enabled = preset.id != EffectPresets.OFF)
    }

    fun applyProfile(profile: EffectProfile, enabled: Boolean = true) {
        applyInternal(
            _state.value.copy(profile = profile.normalized(), enabled = enabled)
        )
    }

    /** 拖动 EQ 某一段 / 调滑杆后进入自定义（保留当前曲线，只改一项）。 */
    fun setEqBand(index: Int, db: Float) {
        if (index !in 0 until EffectProfile.BAND_COUNT) return
        val cur = _state.value.profile
        val eq = cur.eqBandsDb.toMutableList()
        eq[index] = db.coerceIn(-EffectProfile.MAX_DB, EffectProfile.MAX_DB)
        applyProfile(cur.copy(id = EffectPresets.CUSTOM, name = "自定义",
            category = EffectCategory.CUSTOM, eqBandsDb = eq))
    }

    fun setCustom(
        bassBoost: Int? = null,
        surround: Int? = null,
        reverb: Int? = null,
        loudnessCompensation: Int? = null,
    ) {
        val cur = _state.value.profile
        applyProfile(
            cur.copy(
                id = EffectPresets.CUSTOM, name = "自定义",
                category = EffectCategory.CUSTOM,
                bassBoost = bassBoost ?: cur.bassBoost,
                surround = surround ?: cur.surround,
                reverb = reverb ?: cur.reverb,
                loudnessCompensation = loudnessCompensation ?: cur.loudnessCompensation,
            )
        )
    }

    /** 旧三锚点入口兼容（次级同步已改走 applyProfile，这里保留给旧调用方）。 */
    fun setLegacyCustom(bass: Int, mid: Int, treble: Int, surround: Int, loudness: Int) {
        applyProfile(
            EffectPresets.fromLegacy(EffectPresets.CUSTOM, bass, mid, treble, surround, loudness)
        )
    }

    fun setEnabled(enabled: Boolean) {
        applyInternal(_state.value.copy(enabled = enabled))
    }

    fun setNormalizationEnabled(enabled: Boolean) {
        applyInternal(_state.value.copy(normalizationEnabled = enabled))
    }

    fun setBassMaxEnabled(enabled: Boolean) {
        applyInternal(_state.value.copy(bassMaxEnabled = enabled))
    }

    // ---------- 自定义预设 ----------

    fun saveCustomProfile(name: String): EffectProfile? {
        if (!persist) return null
        val clean = name.trim().take(EffectProfile.MAX_NAME_LEN)
        if (clean.isBlank()) return null
        val cur = _state.value.profile
        val existing = _customProfiles.value.firstOrNull { it.name == clean }
        val profile = cur.copy(
            id = existing?.id ?: "custom_${System.currentTimeMillis()}",
            name = clean, desc = "自定义音效", category = EffectCategory.CUSTOM,
        ).normalized()
        val next = (_customProfiles.value.filterNot { it.id == profile.id } + profile)
            .takeLast(EffectProfileJson.MAX_CUSTOM)
        _customProfiles.value = next
        store?.saveCustomEffectProfiles(next)
        applyProfile(profile)
        return profile
    }

    fun deleteCustomProfile(id: String) {
        if (!persist) return
        val next = _customProfiles.value.filterNot { it.id == id }
        _customProfiles.value = next
        store?.saveCustomEffectProfiles(next)
    }

    /**
     * 导入音效插件（.mueffect.json 单个/合集）或旧版 JSON（单个/数组）。
     * 同名同作者视为更新（保留原 id，不堆重复）；返回导入条数，导入后应用第一条。
     */
    fun importProfiles(json: String): Int {
        if (!persist) return 0
        val pluginList = EffectPlugin.decode(json)
        val list = pluginList.ifEmpty {
            val single = EffectProfileJson.decode(json)
            if (single != null) listOf(single) else EffectProfileJson.decodeList(json)
        }
        if (list.isEmpty()) return 0
        var next = _customProfiles.value
        val stamped = list.mapIndexed { i, p ->
            val existing = next.firstOrNull {
                it.name == p.name && it.author == p.author
            }
            val profile = p.copy(
                id = existing?.id ?: "custom_${System.currentTimeMillis()}_$i",
                category = EffectCategory.CUSTOM,
            ).normalized()
            next = next.filterNot { it.id == profile.id } + profile
            profile
        }
        next = next.takeLast(EffectProfileJson.MAX_CUSTOM)
        _customProfiles.value = next
        store?.saveCustomEffectProfiles(next)
        applyProfile(stamped.first())
        return stamped.size
    }

    /** 导出当前音效为 .mueffect.json 插件格式。 */
    fun exportCurrentJson(): String = EffectPlugin.encode(_state.value.profile)

    fun release() {
        releaseEffects()
        sessionId = 0
    }

    private fun releaseEffects() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { loudness?.release() }
        runCatching { envReverb?.release() }
        runCatching { presetReverb?.release() }
        equalizer = null; bassBoost = null; virtualizer = null
        loudness = null; envReverb = null; presetReverb = null
    }

    /**
     * 输出设备切换：保存旧设备档案，加载新设备档案（首次继承当前设置）。
     * 混音交接中途的切换由调用方延迟，引擎本身只做即时应用。
     */
    fun onDeviceChanged(key: String, label: String) {
        if (!persist || key.isBlank()) return
        val cur = _state.value
        if (cur.deviceKey == key) {
            if (cur.deviceLabel != label) {
                _state.value = cur.copy(deviceLabel = label)
            }
            return
        }
        if (cur.deviceKey.isNotBlank()) {
            store?.saveDeviceEffect(cur.deviceKey, cur.deviceLabel, cur)
        }
        val stored = store?.loadDeviceEffect(key)
        val next = if (stored != null) {
            stored.copy(
                available = cur.available,
                reverbAvailable = cur.reverbAvailable,
                deviceKey = key, deviceLabel = label,
            )
        } else {
            cur.copy(deviceKey = key, deviceLabel = label)
        }
        applyInternal(next)
    }

    fun applyInternal(state: EffectState, save: Boolean = true) {
        _state.value = state
        if (persist && save) {
            store?.saveEffect(state)
            if (state.deviceKey.isNotBlank()) {
                store?.saveDeviceEffect(state.deviceKey, state.deviceLabel, state)
            }
        }
        val profile = state.profile
        val on = state.enabled && profile.id != EffectPresets.OFF
        bassMaxListener?.invoke(state.bassMaxEnabled)

        equalizer?.let { eq ->
            runCatching {
                val range = eq.bandLevelRange
                val bands = eq.numberOfBands.toInt()
                val freqs = (0 until bands).map { eq.getCenterFreq(it.toShort()) / 1000f }
                val levels = EffectChainMapping.eqBandLevels(
                    profile, on, freqs, range[0].toInt(), range[1].toInt())
                levels.forEachIndexed { i, level -> eq.setBandLevel(i.toShort(), level.toShort()) }
                eq.enabled = on
            }
        }

        runCatching {
            bassBoost?.let { bb ->
                if (bb.strengthSupported) {
                    bb.setStrength(EffectChainMapping.bassStrength(profile))
                }
                bb.enabled = on && profile.bassBoost > 0
            }
        }

        runCatching {
            virtualizer?.let { v ->
                if (v.strengthSupported) {
                    v.setStrength(EffectChainMapping.surroundStrength(profile))
                }
                v.enabled = on && profile.surround > 0
            }
        }

        runCatching {
            loudness?.let { le ->
                le.setTargetGain(EffectChainMapping.loudnessGainMilliBel(profile))
                le.enabled = on && profile.loudnessCompensation > 0
            }
        }

        applyReverb(on, profile.reverb)
    }

    companion object {
        /**
         * AudioEffect 优先级拉高：同一会话上与系统均衡器/其它 App 的同类效果
         * 冲突时，高优先级者掌控参数，手机设置里的音效压不过来。
         * （厂商输出混音层的全局音效不在会话内，任何 App 都关不掉；
         * 重低音本体走 PCM DSP 在链尾塑形，不依赖这一层。）
         */
        const val EFFECT_PRIORITY = 1000

        /** MusicApp.onCreate 注入（Prefs 适配）；未注入时音效不落盘、不恢复。 */
        @Volatile var store: EffectStore? = null
    }

    private fun applyReverb(on: Boolean, strength: Int) {
        val active = on && strength > 0
        envReverb?.let { er ->
            runCatching {
                if (active) {
                    val rp = EffectChainMapping.reverbParams(strength)
                    er.roomLevel = rp.roomLevelMilliBel
                    er.decayTime = rp.decayTimeMs
                    er.reverbLevel = rp.reverbLevelMilliBel
                    er.diffusion = rp.diffusionPermille
                    er.density = rp.densityPermille
                }
                er.enabled = active
            }
            return
        }
        presetReverb?.let { pr ->
            runCatching {
                if (active) {
                    pr.preset = when (EffectChainMapping.presetReverbTier(strength)) {
                        0 -> PresetReverb.PRESET_SMALLROOM
                        1 -> PresetReverb.PRESET_MEDIUMROOM
                        2 -> PresetReverb.PRESET_LARGEROOM
                        else -> PresetReverb.PRESET_LARGEHALL
                    }
                }
                pr.enabled = active
            }
        }
    }
}
