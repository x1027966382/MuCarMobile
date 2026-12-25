package com.mucar.player.data

import java.util.concurrent.ConcurrentHashMap

/**
 * 拼音过滤的 Android 侧：用系统 ICU Transliterator（Han-Latin）把汉字
 * 转成带调拼音，再交给 [PinyinLogic] 做全拼/首字母匹配。
 * 不引入 pinyin4j/TinyPinyin 等第三方库（体积与维护），系统 ICU 足够。
 *
 * - 只转写含汉字的字段，结果按原文缓存（曲库几千首也只转一次）；
 * - ICU 不可用/转写失败时回退原文，拼音不命中但直查照常，不崩；
 * - Transliterator 非线程安全，转写加锁（过滤在主线程 remember 里跑，
 *   锁只防其它线程偶发调用）。
 */
object PinyinSearch {

    private val cache = ConcurrentHashMap<String, String>()
    private const val CACHE_LIMIT = 30_000

    @Volatile
    private var transliterator: android.icu.text.Transliterator? = null
    @Volatile
    private var transliteratorFailed = false

    private fun transliterate(text: String): String {
        if (!PinyinLogic.containsCjk(text)) return text
        cache[text]?.let { return it }
        val result = runCatching {
            val t = transliterator ?: synchronized(this) {
                transliterator ?: android.icu.text.Transliterator
                    .getInstance("Han-Latin").also { transliterator = it }
            }
            synchronized(t) { t.transliterate(text) }
        }.getOrElse {
            transliteratorFailed = true
            text
        }
        if (cache.size >= CACHE_LIMIT) cache.clear()
        cache[text] = result
        return result
    }

    /** 单字段是否命中查询（直查或拼音）。 */
    fun matches(text: String, query: String): Boolean {
        if (query.isBlank()) return true
        if (text.contains(query.trim(), ignoreCase = true)) return true
        if (!PinyinLogic.isPinyinQuery(query)) return false
        return PinyinLogic.matches(text, query, transliterate(text))
    }

    /** 歌曲标题/歌手/专辑任一命中（直查或拼音）。 */
    fun matchesSong(song: Song, query: String): Boolean =
        matches(song.title, query) || matches(song.artist, query) ||
            matches(song.album, query)
}
