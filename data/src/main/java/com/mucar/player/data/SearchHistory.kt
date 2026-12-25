package com.mucar.player.data

import org.json.JSONArray

/**
 * 搜索历史纯逻辑（无 Android 依赖，可单测）。
 *
 * 记录时机由 UI 决定（回车搜索 / 点开结果），这里只管列表规则：
 * - 新词置顶，同词（忽略大小写与首尾空白）去重并保留最新写法；
 * - 空白不记，单条截断到 [MAX_TERM_LENGTH]，总量上限 [MAX_ENTRIES]；
 * - 单删按词精确匹配（忽略大小写），清空即空表。
 * 持久化在 Prefs（按本地档案隔离），编解码走 JSON 字符串数组。
 */
object SearchHistoryLogic {

    const val MAX_ENTRIES = 20
    const val MAX_TERM_LENGTH = 100

    fun normalize(term: String): String =
        term.trim().take(MAX_TERM_LENGTH).trim()

    /** 记一条：返回新表（新词在前）。空白词原样返回旧表。 */
    fun add(history: List<String>, term: String): List<String> {
        val t = normalize(term)
        if (t.isEmpty()) return history
        return (listOf(t) + history.filterNot { it.equals(t, ignoreCase = true) })
            .take(MAX_ENTRIES)
    }

    /** 单删一条（忽略大小写匹配）。 */
    fun remove(history: List<String>, term: String): List<String> {
        val t = normalize(term)
        if (t.isEmpty()) return history
        return history.filterNot { it.equals(t, ignoreCase = true) }
    }

    fun encode(history: List<String>): String {
        val arr = JSONArray()
        history.map { normalize(it) }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }.take(MAX_ENTRIES)
            .forEach { arr.put(it) }
        return arr.toString()
    }

    /** 解码容错：坏 JSON / 非数组 / 混入非字符串都只丢坏项，不崩。 */
    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val v = arr.opt(i) as? String ?: continue
            val t = normalize(v)
            if (t.isNotEmpty() && out.none { it.equals(t, ignoreCase = true) }) out += t
            if (out.size >= MAX_ENTRIES) break
        }
        return out
    }
}
