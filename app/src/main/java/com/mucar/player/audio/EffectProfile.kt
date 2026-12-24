package com.mucar.player.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

/**
 * 统一音效模型（纯逻辑，无 Android 依赖，可单测）。
 *
 * 10 段 EQ（31Hz–16kHz）+ 独立低音增强/环绕/混响/响度补偿。
 * 预设分三组：官方、豪华座舱（听感模拟，非品牌授权）、自定义。
 * JSON 导入导出自带极简编解码：只解析本格式字段，绝不执行其中任何代码。
 */
enum class EffectCategory { OFFICIAL, LUXURY, CUSTOM }

data class EffectProfile(
    val id: String,
    val name: String,
    val desc: String = "",
    val category: EffectCategory = EffectCategory.CUSTOM,
    val eqBandsDb: List<Float> = List(BAND_COUNT) { 0f },
    val bassBoost: Int = 0,          // 0..100 独立 BassBoost
    val surround: Int = 0,           // 0..100 Virtualizer
    val reverb: Int = 0,             // 0..100 混响综合强度
    val loudnessCompensation: Int = 0, // 0..100 固定响度补偿
    val author: String = "",           // 音效插件作者（.mueffect.json）
    val effectVersion: String = "",    // 音效插件版本，如 1.0.0
    val preGainDbOverride: Float? = null, // 插件指定预增益（只衰减，-12..0 dB）
) {
    /** 防削顶预增益：插件指定优先，否则按最大提升自动衰减（只衰减不放大）。 */
    val preGainDb: Float
        get() {
            preGainDbOverride?.let { return it.coerceIn(-MAX_DB, 0f) }
            val maxBoost = eqBandsDb.maxOrNull() ?: 0f
            val bassExtra = bassBoost / 100f * 3f
            return -(maxOf(0f, maxBoost) * 0.7f + bassExtra * 0.5f)
        }

    fun normalized(): EffectProfile = copy(
        name = name.take(MAX_NAME_LEN).ifBlank { "自定义音效" },
        author = author.take(32),
        effectVersion = effectVersion.take(16),
        preGainDbOverride = preGainDbOverride
            ?.takeIf { it.isFinite() }?.coerceIn(-MAX_DB, 0f),
        eqBandsDb = List(BAND_COUNT) { i ->
            (eqBandsDb.getOrNull(i) ?: 0f).coerceIn(-MAX_DB, MAX_DB)
        },
        bassBoost = bassBoost.coerceIn(0, 100),
        surround = surround.coerceIn(0, 100),
        reverb = reverb.coerceIn(0, 100),
        loudnessCompensation = loudnessCompensation.coerceIn(0, 100),
    )

    /** 稳定签名：次级播放器同步去重用，参数变了才重挂。 */
    fun signature(): String = buildString {
        append(id); append('|')
        eqBandsDb.forEach { append("%.1f,".format(it)) }
        append("|$bassBoost|$surround|$reverb|$loudnessCompensation|${"%.1f".format(preGainDb)}")
    }

    companion object {
        const val BAND_COUNT = 10
        const val MAX_DB = 12f
        const val MAX_NAME_LEN = 24
        val BAND_FREQS_HZ = listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    }
}

object EffectPresets {
    const val OFF = "off"
    const val CUSTOM = "custom"

    private fun p(
        id: String, name: String, desc: String, cat: EffectCategory,
        eq: List<Float>, bass: Int, surround: Int, reverb: Int, loud: Int = 20,
    ) = EffectProfile(id, name, desc, cat, eq, bass, surround, reverb, loud).normalized()

    val off = p(OFF, "关闭", "旁路全部音效，原声输出", EffectCategory.OFFICIAL,
        List(10) { 0f }, 0, 0, 0, 0)

    val official: List<EffectProfile> = listOf(
        p("fx_3d", "3D丽音", "声场拉宽，细节靠前", EffectCategory.OFFICIAL,
            listOf(2f, 2f, 1f, 0f, -1f, 0f, 1f, 3f, 3f, 2f), 45, 75, 18),
        p("fx_bass", "超重低音", "低频下潜，冲击感拉满", EffectCategory.OFFICIAL,
            listOf(6f, 6f, 4f, -1f, -1f, 0f, 0f, 1f, 1f, 1f), 90, 35, 5),
        p("fx_vocal", "纯净人声", "人声清晰，减少闷感", EffectCategory.OFFICIAL,
            listOf(-2f, -2f, -2f, -1f, 2f, 2f, 4f, 4f, 2f, 1f), 15, 10, 3),
        p("fx_panorama", "5.1全景", "虚拟多声道包围感", EffectCategory.OFFICIAL,
            listOf(3f, 3f, 2f, 0f, -1f, -1f, 2f, 3f, 3f, 2f), 55, 95, 28),
        p("fx_concert", "演唱会", "现场空间与观众氛围", EffectCategory.OFFICIAL,
            listOf(3f, 3f, 2f, 1f, 1f, 0f, 2f, 2f, 3f, 2f), 60, 70, 65),
        p("fx_hall", "音乐厅", "长混响，古典交响", EffectCategory.OFFICIAL,
            listOf(1f, 1f, 1f, 0f, 0f, 0f, 1f, 1f, 2f, 2f), 30, 45, 80),
    )

    /** 豪华座舱听感模拟，非品牌授权或原厂调音。 */
    val luxury: List<EffectProfile> = listOf(
        p("car_aventador", "Aventador 风格", "V12超跑座舱：低频轰鸣，高频锐利", EffectCategory.LUXURY,
            listOf(6f, 6f, 4f, -1f, -1f, 1f, 3f, 4f, 4f, 3f), 85, 80, 8, 30),
        p("car_burmester", "柏林之声风格", "高频细腻，声场精致，低频克制", EffectCategory.LUXURY,
            listOf(3f, 3f, 2f, -1f, 0f, 1f, 1f, 3f, 4f, 3f), 48, 62, 22),
        p("car_harman", "哈曼卡顿风格", "低频饱满，节奏感强", EffectCategory.LUXURY,
            listOf(5f, 4f, 4f, 1f, 0f, 0f, 0f, 1f, 2f, 1f), 72, 55, 14),
        p("car_bose", "Bose 风格", "人声居中，包围感强，久听不刺", EffectCategory.LUXURY,
            listOf(2f, 3f, 3f, 1f, 2f, 2f, 1f, 1f, 0f, 0f), 58, 68, 10),
        p("car_bw", "宝华韦健风格", "中高频通透，乐器分离", EffectCategory.LUXURY,
            listOf(2f, 2f, 1f, -1f, 0f, 1f, 3f, 3f, 3f, 2f), 42, 58, 18),
        p("car_ml", "马克莱文森风格", "温润均衡，动态自然", EffectCategory.LUXURY,
            listOf(3f, 3f, 2f, 1f, 1f, 1f, 1f, 2f, 2f, 1f), 50, 52, 16),
    )

    val builtIn: List<EffectProfile> = listOf(off) + official + luxury

    fun find(id: String): EffectProfile? = builtIn.firstOrNull { it.id == id }

    /** 旧三锚点（bass/mid/treble 0..100，50=0dB）迁移成 10 段曲线。 */
    fun fromLegacy(
        presetId: String, bass: Int, mid: Int, treble: Int, surround: Int, loudness: Int,
    ): EffectProfile {
        // 旧预设 id 直接映射到新预设，保留用户选择语义
        when (presetId) {
            "car_bass" -> return find("fx_bass")!!
            "car_surround" -> return find("fx_panorama")!!
            "car_vocal" -> return find("fx_vocal")!!
            "car_edm" -> return find("fx_3d")!!
            "car_rock" -> return find("fx_concert")!!
            OFF -> return off
        }
        val bassDb = (bass - 50) / 50f * 12f
        val midDb = (mid - 50) / 50f * 12f
        val trebleDb = (treble - 50) / 50f * 12f
        val eq = EffectProfile.BAND_FREQS_HZ.map { f -> anchorGain(f, bassDb, midDb, trebleDb) }
        val isCustom = presetId == CUSTOM
        return EffectProfile(
            id = if (isCustom) CUSTOM else "car_standard",
            name = if (isCustom) "自定义" else "自然均衡",
            desc = if (isCustom) "由旧版三段参数迁移" else "轻低音补偿，久听不累耳",
            category = if (isCustom) EffectCategory.CUSTOM else EffectCategory.OFFICIAL,
            eqBandsDb = eq,
            // 旧 bass 滑杆同时驱动 BassBoost（bass/100*1000），迁移保持等效强度
            bassBoost = bass.coerceIn(0, 100),
            surround = surround.coerceIn(0, 100),
            reverb = 0,
            loudnessCompensation = loudness.coerceIn(0, 100),
        ).normalized()
    }

    private fun anchorGain(freqHz: Float, bassDb: Float, midDb: Float, trebleDb: Float): Float {
        val f = freqHz.coerceAtLeast(1f)
        fun ratio(from: Float, to: Float): Float {
            val a = log10(f.toDouble()); val b = log10(from.toDouble()); val c = log10(to.toDouble())
            return ((a - b) / (c - b)).toFloat().coerceIn(0f, 1f)
        }
        fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
        return when {
            f <= 100f -> bassDb
            f < 1000f -> lerp(bassDb, midDb, ratio(100f, 1000f))
            f < 8000f -> lerp(midDb, trebleDb, ratio(1000f, 8000f))
            else -> trebleDb
        }
    }
}

/** 10 段曲线 → 设备实际频段：在对数频率轴插值，含防削顶预增益。 */
object EqMapping {
    fun gainAt(profile: EffectProfile, freqHz: Float): Float {
        val freqs = EffectProfile.BAND_FREQS_HZ
        val eq = profile.eqBandsDb
        val f = freqHz.coerceIn(freqs.first(), freqs.last())
        var i = 0
        while (i < freqs.lastIndex && freqs[i + 1] < f) i++
        if (i >= freqs.lastIndex) return eq.last() + profile.preGainDb
        val t = ((log10(f.toDouble()) - log10(freqs[i].toDouble())) /
            (log10(freqs[i + 1].toDouble()) - log10(freqs[i].toDouble()))).toFloat()
            .coerceIn(0f, 1f)
        return eq[i] + (eq[i + 1] - eq[i]) * t + profile.preGainDb
    }

    /** 返回每设备频段的毫贝尔值（Android Equalizer 单位），已钳制到设备范围。 */
    fun mapToDeviceBands(
        profile: EffectProfile, centerFreqsHz: List<Float>, loMilliBel: Int, hiMilliBel: Int,
    ): List<Int> = centerFreqsHz.map { f ->
        (gainAt(profile, f) * 100).toInt().coerceIn(loMilliBel, hiMilliBel)
    }
}

/** 自定义预设 JSON 编解码（格式版本 1）。解析失败返回 null，数值一律钳制。 */
object EffectProfileJson {
    const val FORMAT_VERSION = 1
    const val MAX_CUSTOM = 50

    fun encode(profile: EffectProfile): String {
        val p = profile.normalized()
        val eq = p.eqBandsDb.joinToString(",") { "%.1f".format(it) }
        val preGain = p.preGainDbOverride?.let { ""","preGainDb":${"%.1f".format(it)}""" } ?: ""
        return """{"version":$FORMAT_VERSION,"id":${quote(p.id)},"name":${quote(p.name)},"desc":${quote(p.desc)},"category":"${p.category.name}","author":${quote(p.author)},"effectVersion":${quote(p.effectVersion)},"eqBandsDb":[$eq],"bassBoost":${p.bassBoost},"surround":${p.surround},"reverb":${p.reverb},"loudnessCompensation":${p.loudnessCompensation}$preGain}"""
    }

    fun encodeList(profiles: List<EffectProfile>): String =
        profiles.take(MAX_CUSTOM).joinToString(",", "[", "]") { encode(it) }

    fun decode(text: String, trustCategory: Boolean = false): EffectProfile? {
        val obj = MiniJson.parseObject(text.trim()) ?: return null
        return fromMap(obj, trustCategory)
    }

    fun decodeList(text: String): List<EffectProfile> {
        val arr = MiniJson.parseArray(text.trim()) ?: return emptyList()
        return arr.mapNotNull { (it as? Map<*, *>)?.let { m -> fromMap(m) } }.take(MAX_CUSTOM)
    }

    @Suppress("UNCHECKED_CAST")
    private fun fromMap(obj: Map<*, *>, trustCategory: Boolean = false): EffectProfile? {
        val version = (obj["version"] as? Number)?.toInt() ?: return null
        if (version != FORMAT_VERSION) return null
        val eqRaw = obj["eqBandsDb"] as? List<*> ?: return null
        if (eqRaw.size != EffectProfile.BAND_COUNT) return null
        val eq = eqRaw.map { (it as? Number)?.toFloat() ?: return null }
        if (eq.any { it.isNaN() || it.isInfinite() }) return null
        val name = (obj["name"] as? String)?.take(EffectProfile.MAX_NAME_LEN)
            ?.ifBlank { null } ?: return null
        fun intField(key: String): Int =
            ((obj[key] as? Number)?.toInt() ?: 0).coerceIn(0, 100)
        val category = runCatching {
            EffectCategory.valueOf(obj["category"] as? String ?: "CUSTOM")
        }.getOrDefault(EffectCategory.CUSTOM)
        return EffectProfile(
            id = (obj["id"] as? String)?.take(64)?.ifBlank { null } ?: "custom_imported",
            name = name,
            desc = (obj["desc"] as? String)?.take(80) ?: "",
            // 导入的一律按自定义处理，防止伪装成官方/豪华预设
            category = if (trustCategory) category else EffectCategory.CUSTOM,
            eqBandsDb = eq,
            bassBoost = intField("bassBoost"),
            surround = intField("surround"),
            reverb = intField("reverb"),
            loudnessCompensation = intField("loudnessCompensation"),
            author = (obj["author"] as? String)?.take(32) ?: "",
            effectVersion = (obj["effectVersion"] as? String)?.take(16) ?: "",
            preGainDbOverride = (obj["preGainDb"] as? Number)?.toFloat(),
        ).normalized()
    }

    private fun quote(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }
}

/** 极简 JSON 解析：只支持对象/数组/字符串/数字/布尔/null，深度与长度设上限防恶意文件。 */
internal object MiniJson {
    private const val MAX_LEN = 256 * 1024
    private const val MAX_DEPTH = 8

    fun parseObject(text: String): Map<String, Any?>? =
        Parser(text).parse() as? Map<String, Any?>

    fun parseArray(text: String): List<Any?>? =
        Parser(text).parse() as? List<Any?>

    private class Parser(private val s: String) {
        private var pos = 0
        fun parse(): Any? {
            if (s.length > MAX_LEN) return null
            val v = value(0) ?: return null
            skipWs()
            return if (pos == s.length) v else null
        }
        private fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
        private fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) return null
            skipWs()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }
        private fun literal(word: String, v: Any?): Any? {
            if (!s.startsWith(word, pos)) return null
            pos += word.length
            return v ?: NULL_SENTINEL
        }
        private fun obj(depth: Int): Map<String, Any?>? {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < s.length && s[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                val key = string() ?: return null
                skipWs()
                if (pos >= s.length || s[pos] != ':') return null
                pos++
                val v = value(depth + 1)
                if (v == null && !lastWasNull()) return null
                map[key] = if (v === NULL_SENTINEL) null else v
                skipWs()
                if (pos >= s.length) return null
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> return null
                }
            }
        }
        private fun arr(depth: Int): List<Any?>? {
            pos++ // [
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < s.length && s[pos] == ']') { pos++; return list }
            while (true) {
                val v = value(depth + 1)
                if (v == null && !lastWasNull()) return null
                list.add(if (v === NULL_SENTINEL) null else v)
                if (list.size > 500) return null
                skipWs()
                if (pos >= s.length) return null
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> return null
                }
            }
        }
        private var nullEnd = -1
        private fun lastWasNull(): Boolean = nullEnd == pos
        private fun string(): String? {
            if (pos >= s.length || s[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) return null
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\')
                            '/' -> sb.append('/'); 'n' -> sb.append('\n')
                            'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                            'u' -> {
                                if (pos + 4 > s.length) return null
                                val hex = s.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar()); pos += 4
                            }
                            else -> return null
                        }
                    }
                    else -> sb.append(c)
                }
                if (sb.length > 4096) return null
            }
            return null
        }
        private fun number(): Any? {
            val start = pos
            if (pos < s.length && s[pos] == '-') pos++
            var digits = false
            while (pos < s.length && (s[pos].isDigit() || s[pos] in ".eE+-")) {
                if (s[pos].isDigit()) digits = true
                pos++
            }
            if (!digits) return null
            val v = s.substring(start, pos).toDoubleOrNull() ?: return null
            if (v.isNaN() || v.isInfinite()) return null
            return v
        }
        companion object { val NULL_SENTINEL = Any() }
    }
}

/** 响度归一化增益计算（纯逻辑）：目标 LUFS、峰值余量、增益钳制。 */
object LoudnessNormalization {
    const val TARGET_LUFS = -14.0
    const val MIN_GAIN_DB = -12.0
    const val MAX_GAIN_DB = 6.0
    const val PEAK_HEADROOM_DB = 1.0

    fun gainDb(integratedLufs: Double, truePeakDbfs: Double, targetLufs: Double = TARGET_LUFS): Double {
        if (integratedLufs.isNaN() || integratedLufs <= -70.0) return 0.0
        var gain = targetLufs - integratedLufs
        gain = gain.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        // 峰值约束：增益后峰值不得超过 -1dBFS
        val peakLimit = -PEAK_HEADROOM_DB - truePeakDbfs
        if (gain > peakLimit) gain = peakLimit
        return gain.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
    }

    fun gainLinear(integratedLufs: Double, truePeakDbfs: Double): Float =
        10.0.pow(gainDb(integratedLufs, truePeakDbfs) / 20.0).toFloat()

    /** 缓存键：URI + 大小 + 修改时间，文件变了自动失效。 */
    fun cacheKey(uri: String, sizeBytes: Long, modifiedMs: Long): String {
        var h = 1125899906842597L
        for (c in uri) h = h * 31 + c.code
        h = h * 31 + sizeBytes
        h = h * 31 + modifiedMs
        return "lufs_" + abs(h).toString(16)
    }
}

/** 播放页音质标签（纯逻辑）：格式/采样率/位深，音效全关的无损标注直通。 */
object AudioQualityLabel {
    fun label(
        format: String,
        sampleRateHz: Int,
        bitsPerSample: Int,
        bitrateKbps: Int,
        isLossless: Boolean,
        effectsOff: Boolean,
    ): String {
        val parts = mutableListOf<String>()
        val fmt = format.trim().uppercase()
        if (fmt.isNotBlank() && fmt != "?") parts += fmt
        if (sampleRateHz > 0) {
            val khz = sampleRateHz / 1000.0
            parts += if (khz % 1.0 == 0.0) "${khz.toInt()}kHz"
            else "%.1fkHz".format(khz)
        }
        if (bitsPerSample > 0) parts += "${bitsPerSample}bit"
        else if (!isLossless && bitrateKbps > 0) parts += "${bitrateKbps}kbps"
        if (isLossless) parts += "无损"
        if (isLossless && effectsOff) parts += "直通"
        return parts.joinToString(" · ")
    }
}
