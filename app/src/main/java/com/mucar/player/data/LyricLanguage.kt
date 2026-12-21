package com.mucar.player.data

/**
 * 歌词语种检测（供翻译链路共用）。
 *
 * 修复了两个历史 bug：
 * 1. 中文歌词里混了少量英文（歌名、英文词）时，老逻辑只统计外来字符占比 ≥8% 就判为外语，
 *    于是触发翻译、目标又是中文，结果出现「原文 + 译文」两行。这里改为先判断主语种，
 *    CJK 占主导时直接判为中文、不翻译。
 * 2. 老逻辑只识别日/韩/英三种，其它语种一律报「不支持」。这里扩展到 ML Kit 支持的主要语种。
 *
 * 注：拉丁系语种（法/德/西/葡/意等）用字符区间无法区分，统一按英语处理——
 * ML Kit 英语模型最稳，且实际遇到的拉丁歌词以英语为主，是务实取舍。
 */
object LyricLanguage {

    /** 按样本检测主语种，返回 ML Kit 语言码；中文或无法识别返回 null */
    fun detect(sample: String): String? {
        if (sample.isBlank()) return null
        var cjk = 0; var kana = 0; var hangul = 0; var latin = 0
        var cyrillic = 0; var arabic = 0; var devanagari = 0
        var greek = 0; var thai = 0; var hebrew = 0; var bengali = 0
        for (c in sample) {
            when {
                c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' -> cjk++
                c in '\u3040'..'\u30ff' || c in '\u31f0'..'\u31ff' -> kana++
                c in '\uac00'..'\ud7af' -> hangul++
                c in 'A'..'Z' || c in 'a'..'z' -> latin++
                c in '\u0400'..'\u04ff' -> cyrillic++
                c in '\u0600'..'\u06ff' -> arabic++
                c in '\u0900'..'\u097f' -> devanagari++
                c in '\u0370'..'\u03ff' -> greek++
                c in '\u0e00'..'\u0e7f' -> thai++
                c in '\u0590'..'\u05ff' -> hebrew++
                c in '\u0980'..'\u09ff' -> bengali++
            }
        }
        val total = sample.length.coerceAtLeast(1)
        // 各语种占比，取最高者且达到门槛才认定
        val candidates = listOf(
            "ja" to kana.toFloat() / total,
            "ko" to hangul.toFloat() / total,
            "en" to latin.toFloat() / total,
            "ru" to cyrillic.toFloat() / total,
            "ar" to arabic.toFloat() / total,
            "hi" to devanagari.toFloat() / total,
            "el" to greek.toFloat() / total,
            "th" to thai.toFloat() / total,
            "he" to hebrew.toFloat() / total,
            "bn" to bengali.toFloat() / total,
        )
        val (code, ratio) = candidates.maxByOrNull { it.second } ?: return null
        // 主语种必须是明确的外来语种；CJK 占主导（含中日韩汉字）时判为中文，不翻译。
        // 这里只看「候选语种最高占比是否达到门槛」，CJK 本身不入候选，故不会被误判。
        if (ratio < 0.12f) return null
        // 拉丁占比最高、但 CJK 也不少（中英混杂且英文占优）——仍按英语翻译；
        // 但若 CJK 占比高于英语占比，判为中文不翻译，避免中英混排误翻。
        if (code == "en" && cjk.toFloat() / total > latin.toFloat() / total) return null
        return code
    }

    /** 该歌词是否需要翻译：主语种不是中文 / 无法识别时才需要 */
    fun needsTranslation(lines: List<LrcLine>): Boolean {
        val sample = lines.take(40).joinToString("") { it.text }
        if (sample.isBlank()) return false
        return detect(sample) != null
    }

    /** ML Kit 语言码 -> 展示名 */
    fun label(code: String): String = when (code) {
        "ja" -> "日语"
        "ko" -> "韩语"
        "en" -> "英语"
        "ru" -> "俄语"
        "ar" -> "阿拉伯语"
        "hi" -> "印地语"
        "el" -> "希腊语"
        "th" -> "泰语"
        "he" -> "希伯来语"
        "bn" -> "孟加拉语"
        else -> code
    }

    /** ML Kit 语言码 -> TranslateLanguage 常量（供翻译器使用） */
    fun mlKitLanguage(code: String): String = when (code) {
        "ja" -> com.google.mlkit.nl.translate.TranslateLanguage.JAPANESE
        "ko" -> com.google.mlkit.nl.translate.TranslateLanguage.KOREAN
        "en" -> com.google.mlkit.nl.translate.TranslateLanguage.ENGLISH
        "ru" -> com.google.mlkit.nl.translate.TranslateLanguage.RUSSIAN
        "ar" -> com.google.mlkit.nl.translate.TranslateLanguage.ARABIC
        "hi" -> com.google.mlkit.nl.translate.TranslateLanguage.HINDI
        "el" -> com.google.mlkit.nl.translate.TranslateLanguage.GREEK
        "th" -> com.google.mlkit.nl.translate.TranslateLanguage.THAI
        "he" -> com.google.mlkit.nl.translate.TranslateLanguage.HEBREW
        "bn" -> com.google.mlkit.nl.translate.TranslateLanguage.BENGALI
        else -> com.google.mlkit.nl.translate.TranslateLanguage.ENGLISH
    }
}
