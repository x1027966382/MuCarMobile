package com.mucar.player.data.online

import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * MusicFree 音源缓存（对齐官方 SourceCache 语义）：
 * 键 = 插件 + 歌曲 id + 音质；过期由插件返回 maxAge（秒）决定，
 * 缺省 10 分钟，0 不缓存，负数/Infinity 长期（本地封顶 7 天防死链
 * 永驻），旧 cacheControl：cache 长期 / no-store、no-cache 不缓存。
 * 只存内存：带 Authorization/Cookie 的直链不落盘（官方同规则）。
 * 自搜兜底（不精确匹配）不入缓存，调用方负责只传精确 item。
 */
object MediaSourceCache {

    const val DEFAULT_MAX_AGE_SEC = 600L
    const val LONG_MAX_AGE_SEC = 7L * 24 * 3600

    private data class Entry(val text: String, val expiresAtMs: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    fun key(pluginId: String, itemId: String, quality: String): String =
        "$pluginId|$itemId|${DownloadQuality.normalize(quality)}"

    /** 从 item JSON 取歌曲 id；无 id 用标题+歌手兜底键。 */
    fun itemIdOf(itemJson: String, title: String, artist: String): String {
        val id = runCatching { JSONObject(itemJson).opt("id")?.toString() }
            .getOrNull()?.takeIf { it.isNotBlank() && it != "null" }
        return id ?: "t:$title|$artist"
    }

    /**
     * 解析 maxAge/cacheControl 为缓存秒数（纯函数）：
     * 返回 0 = 不缓存。maxAge 可能是数字或字符串（"Infinity"）。
     */
    fun maxAgeSec(resultJson: String): Long {
        val o = runCatching { JSONObject(resultJson) }.getOrNull()
            ?: return DEFAULT_MAX_AGE_SEC
        if (o.has("maxAge") && !o.isNull("maxAge")) {
            val raw = o.opt("maxAge")
            val sec = when (raw) {
                is Number -> raw.toDouble()
                is String -> when {
                    raw.equals("Infinity", true) || raw == "+Infinity" ->
                        Double.POSITIVE_INFINITY
                    else -> raw.toDoubleOrNull() ?: return DEFAULT_MAX_AGE_SEC
                }
                else -> return DEFAULT_MAX_AGE_SEC
            }
            return when {
                sec == 0.0 -> 0L
                sec < 0 || sec.isInfinite() -> LONG_MAX_AGE_SEC
                else -> sec.toLong().coerceAtMost(LONG_MAX_AGE_SEC)
            }
        }
        return when (o.optString("cacheControl").lowercase()) {
            "cache" -> LONG_MAX_AGE_SEC
            "no-store", "no-cache" -> 0L
            else -> DEFAULT_MAX_AGE_SEC
        }
    }

    fun get(
        pluginId: String,
        itemId: String,
        quality: String,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        val k = key(pluginId, itemId, quality)
        val e = cache[k] ?: return null
        if (nowMs >= e.expiresAtMs) {
            cache.remove(k, e)
            return null
        }
        return e.text
    }

    /** 存入；maxAgeSec<=0 不存。返回是否已缓存。 */
    fun put(
        pluginId: String,
        itemId: String,
        quality: String,
        text: String,
        maxAgeSec: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (maxAgeSec <= 0L) return false
        cache[key(pluginId, itemId, quality)] =
            Entry(text, nowMs + maxAgeSec * 1000L)
        return true
    }

    fun invalidate(pluginId: String, itemId: String, quality: String) {
        cache.remove(key(pluginId, itemId, quality))
    }

    /** 插件更新/删除时清掉该插件全部源缓存。 */
    fun invalidatePlugin(pluginId: String) {
        cache.keys.removeIf { it.startsWith("$pluginId|") }
    }

    fun clear() = cache.clear()

    internal fun size(): Int = cache.size
}
