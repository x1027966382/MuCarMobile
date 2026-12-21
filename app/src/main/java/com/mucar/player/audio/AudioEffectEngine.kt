package com.mucar.player.audio

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import com.mucar.player.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.log10

data class EffectState(
    val presetId: String = "car_standard",
    val enabled: Boolean = true,
    val bass: Int = 62,
    val mid: Int = 52,
    val treble: Int = 58,
    val surround: Int = 30,
    val loudness: Int = 25,
    val available: Boolean = false,
)

/**
 * 把系统 AudioEffect 挂到 ExoPlayer 的 audioSessionId 上。
 *
 * 注意：不同机型对四个效果的支持程度不一样（尤其 Virtualizer，很多厂商根本没实现），
 * 所有调用都包在 runCatching 里，缺哪个就少一个维度，不会崩。
 */
class AudioEffectEngine {

    private var sessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudness: LoudnessEnhancer? = null

    private val _state = MutableStateFlow(EffectState())
    val state: StateFlow<EffectState> = _state.asStateFlow()

    init {
        // 恢复上次的音效设置（Prefs 在 Application.onCreate 里初始化）
        Prefs.loadEffect()?.let { _state.value = it }
    }

    /** ExoPlayer 准备好之后 audioSessionId 才有效，每次变化都要重新挂载。 */
    fun attach(newSessionId: Int) {
        if (newSessionId <= 0) return
        if (newSessionId == sessionId && equalizer != null) return

        release()

        sessionId = newSessionId
        equalizer = runCatching {
            Equalizer(0, newSessionId).apply { enabled = true }
        }.getOrNull()
        bassBoost = runCatching { BassBoost(0, newSessionId) }.getOrNull()
        virtualizer = runCatching { Virtualizer(0, newSessionId) }.getOrNull()
        loudness = runCatching { LoudnessEnhancer(newSessionId) }.getOrNull()

        applyInternal(_state.value.copy(available = equalizer != null))
    }

    fun selectPreset(presetId: String) {
        val preset = CarPresets.find(presetId) ?: return
        applyInternal(
            _state.value.copy(
                presetId = preset.id,
                enabled = preset.id != CarPresets.OFF,
                bass = preset.bass,
                mid = preset.mid,
                treble = preset.treble,
                surround = preset.surround,
                loudness = preset.loudness,
            )
        )
    }

    fun setCustom(
        bass: Int? = null,
        mid: Int? = null,
        treble: Int? = null,
        surround: Int? = null,
        loudness: Int? = null,
    ) {
        val cur = _state.value
        applyInternal(
            cur.copy(
                presetId = CarPresets.CUSTOM,
                enabled = true,
                bass = bass ?: cur.bass,
                mid = mid ?: cur.mid,
                treble = treble ?: cur.treble,
                surround = surround ?: cur.surround,
                loudness = loudness ?: cur.loudness,
            )
        )
    }

    fun setEnabled(enabled: Boolean) {
        applyInternal(_state.value.copy(enabled = enabled))
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { loudness?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudness = null
        sessionId = 0
    }

    private fun applyInternal(state: EffectState) {
        _state.value = state
        Prefs.saveEffect(state)
        val on = state.enabled && state.presetId != CarPresets.OFF

        val eq = equalizer
        if (eq != null) {
            runCatching {
                val range = eq.bandLevelRange
                val lo = range[0].toInt()
                val hi = range[1].toInt()
                val bassDb = (state.bass - 50) / 50f * 12f
                val midDb = (state.mid - 50) / 50f * 12f
                val trebleDb = (state.treble - 50) / 50f * 12f
                val bands = eq.numberOfBands.toInt()
                for (i in 0 until bands) {
                    val freqHz = eq.getCenterFreq(i.toShort()) / 1000f
                    val db = if (on) gainAt(freqHz, bassDb, midDb, trebleDb) else 0f
                    val level = (db * 100).toInt().coerceIn(lo, hi)
                    eq.setBandLevel(i.toShort(), level.toShort())
                }
                eq.enabled = on
            }
        }

        runCatching {
            bassBoost?.let { bb ->
                if (on && bb.strengthSupported) {
                    bb.setStrength((state.bass / 100f * 1000f).toInt().toShort())
                }
                bb.enabled = on
            }
        }

        runCatching {
            virtualizer?.let { v ->
                if (v.strengthSupported) {
                    v.setStrength((state.surround / 100f * 1000f).toInt().toShort())
                }
                v.enabled = on && state.surround > 0
            }
        }

        runCatching {
            loudness?.let { le ->
                le.setTargetGain((state.loudness / 100f * 1500f).toInt())
                le.enabled = on && state.loudness > 0
            }
        }
    }

    /** 三个锚点：100Hz 看低音，1kHz 看中音，8kHz 看高音，中间按对数频率线性过渡。 */
    private fun gainAt(freqHz: Float, bassDb: Float, midDb: Float, trebleDb: Float): Float {
        val f = freqHz.coerceAtLeast(1f)
        return when {
            f <= 100f -> bassDb
            f < 1000f -> lerp(bassDb, midDb, ratio(f, 100f, 1000f))
            f < 8000f -> lerp(midDb, trebleDb, ratio(f, 1000f, 8000f))
            else -> trebleDb
        }
    }

    private fun ratio(f: Float, from: Float, to: Float): Float {
        val a = log10(f.toDouble())
        val b = log10(from.toDouble())
        val c = log10(to.toDouble())
        return ((a - b) / (c - b)).toFloat().coerceIn(0f, 1f)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
