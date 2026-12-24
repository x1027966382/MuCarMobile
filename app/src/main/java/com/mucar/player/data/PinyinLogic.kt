package com.mucar.player.data

import java.text.Normalizer

/**
 * 列表拼音过滤纯逻辑（无 Android 依赖，可单测）。
 *
 * 转写（汉字→带调拼音）由 Android ICU 在 [PinyinSearch] 里做，
 * 这里只处理转写结果：去声调、拆音节、全拼与首字母匹配。
 * 例：「周杰伦」转写 "zhōu jié lún" → 全拼 zhoujielun、首字母 zjl，
 * 输入 zhou / zjl / zhoujie 都能命中。
 */
object PinyinLogic {

    /** 查询归一：小写、去空格/撇号/连字符（"zhou jie" 与 "zhoujie" 等价）。 */
    fun normalizeQuery(query: String): String =
        query.lowercase().filter { it.isLetterOrDigit() }

    /** 是否值得走拼音匹配：归一后非空且全是拉丁字母/数字（汉字查询走直查）。 */
    fun isPinyinQuery(query: String): Boolean {
        val q = normalizeQuery(query)
        return q.isNotEmpty() && q.all { it in 'a'..'z' || it in '0'..'9' }
    }

    fun containsCjk(text: String): Boolean = text.any {
        it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf'
    }

    /** 转写结果拆音节：去声调标记、小写、按非字母数字切分。 */
    fun syllables(transliterated: String): List<String> {
        val stripped = Normalizer.normalize(transliterated, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
        return stripped.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    }

    /** 全拼串与首字母串，如 ("zhoujielun", "zjl")。 */
    fun keysOf(transliterated: String): Pair<String, String> {
        val syl = syllables(transliterated)
        return syl.joinToString("") to syl.joinToString("") { it.first().toString() }
    }

    /**
     * 单字段匹配：先直查（忽略大小写包含），拼音查询再比全拼/首字母。
     * [transliterated] 为该字段的 ICU 转写结果；无汉字时可传原文。
     */
    fun matches(text: String, query: String, transliterated: String): Boolean {
        if (query.isBlank()) return true
        if (text.contains(query.trim(), ignoreCase = true)) return true
        if (!isPinyinQuery(query)) return false
        val q = normalizeQuery(query)
        val (full, initials) = keysOf(transliterated)
        return full.contains(q) || initials.contains(q)
    }
}
