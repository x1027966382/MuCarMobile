package com.mucar.player.audio

/**
 * MuMusic 音效插件格式（.mueffect.json，纯数据、绝不执行代码）。
 *
 * 单个插件：
 * {
 *   "format": "mumusic-effect", "formatVersion": 1,
 *   "name": "Aventador 风格", "author": "MuMusic", "version": "1.0.0",
 *   "description": "…",
 *   "eq": [6,6,4,-1,-1,1,3,4,4,3],   // 10 段 dB，31Hz–16kHz，钳制 ±12
 *   "bass": 85, "surround": 80, "reverb": 8, "loudness": 30,  // 0..100
 *   "preGainDb": -5.5                  // 可选，只衰减 -12..0，缺省自动计算
 * }
 * 合集包：{"format":"mumusic-effect-bundle","formatVersion":1,"effects":[ … ]}
 * 也兼容裸数组 [插件, …]。字段别名 eqBandsDb/bassBoost/loudnessCompensation/desc 同样接受。
 */
object EffectPlugin {
    const val FORMAT = "mumusic-effect"
    const val BUNDLE_FORMAT = "mumusic-effect-bundle"
    const val FORMAT_VERSION = 1
    const val FILE_SUFFIX = ".mueffect.json"
    const val MAX_FILE_BYTES = 256 * 1024

    /** 解析插件文本（单个/合集/裸数组），非法返回空列表。 */
    fun decode(text: String): List<EffectProfile> {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_FILE_BYTES) return emptyList()
        MiniJson.parseArray(trimmed)?.let { arr ->
            return arr.mapNotNull { (it as? Map<*, *>)?.let(::fromMap) }
                .take(EffectProfileJson.MAX_CUSTOM)
        }
        val obj = MiniJson.parseObject(trimmed) ?: return emptyList()
        if (obj["format"] == BUNDLE_FORMAT) {
            val arr = obj["effects"] as? List<*> ?: return emptyList()
            return arr.mapNotNull { (it as? Map<*, *>)?.let(::fromMap) }
                .take(EffectProfileJson.MAX_CUSTOM)
        }
        return listOfNotNull(fromMap(obj))
    }

    /** 当前音效导出为插件格式（带作者/版本，方便分享）。 */
    fun encode(profile: EffectProfile): String {
        val p = profile.normalized()
        val eq = p.eqBandsDb.joinToString(", ") { trimNum(it) }
        return buildString {
            appendLine("{")
            appendLine("""  "format": "$FORMAT",""")
            appendLine("""  "formatVersion": $FORMAT_VERSION,""")
            appendLine("""  "name": ${quote(p.name)},""")
            appendLine("""  "author": ${quote(p.author.ifBlank { "MuMusic" })},""")
            appendLine("""  "version": ${quote(p.effectVersion.ifBlank { "1.0.0" })},""")
            appendLine("""  "description": ${quote(p.desc)},""")
            appendLine("""  "eq": [$eq],""")
            appendLine("""  "bass": ${p.bassBoost},""")
            appendLine("""  "surround": ${p.surround},""")
            appendLine("""  "reverb": ${p.reverb},""")
            appendLine("""  "loudness": ${p.loudnessCompensation},""")
            appendLine("""  "preGainDb": ${trimNum(p.preGainDb)}""")
            append("}")
        }
    }

    private fun fromMap(obj: Map<*, *>): EffectProfile? {
        // 有 format 字段就必须是本格式；无 format 的交给旧格式解析，不在这里抢
        val format = obj["format"] as? String ?: return null
        if (format != FORMAT) return null
        val fv = (obj["formatVersion"] as? Number)?.toInt() ?: FORMAT_VERSION
        if (fv > FORMAT_VERSION) return null
        val name = (obj["name"] as? String)?.trim()?.take(EffectProfile.MAX_NAME_LEN)
            ?.ifBlank { null } ?: return null
        val eqRaw = (obj["eq"] ?: obj["eqBandsDb"]) as? List<*> ?: return null
        if (eqRaw.size != EffectProfile.BAND_COUNT) return null
        val eq = eqRaw.map { (it as? Number)?.toFloat()?.takeIf { v -> v.isFinite() } ?: return null }
        fun intField(vararg keys: String): Int {
            for (k in keys) (obj[k] as? Number)?.let { return it.toInt().coerceIn(0, 100) }
            return 0
        }
        return EffectProfile(
            id = "plugin_pending",
            name = name,
            desc = ((obj["description"] ?: obj["desc"]) as? String)?.take(80) ?: "",
            category = EffectCategory.CUSTOM,
            eqBandsDb = eq,
            bassBoost = intField("bass", "bassBoost"),
            surround = intField("surround"),
            reverb = intField("reverb"),
            loudnessCompensation = intField("loudness", "loudnessCompensation"),
            author = (obj["author"] as? String)?.trim()?.take(32) ?: "",
            effectVersion = (obj["version"] as? String)?.trim()?.take(16) ?: "",
            preGainDbOverride = (obj["preGainDb"] as? Number)?.toFloat()
                ?.takeIf { it.isFinite() },
        ).normalized()
    }

    private fun trimNum(v: Float): String =
        if (v == v.toInt().toFloat()) v.toInt().toString() else "%.1f".format(v)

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
