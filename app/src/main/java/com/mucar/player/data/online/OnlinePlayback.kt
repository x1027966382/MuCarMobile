package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song

/**
 * 在线直链 HTTP 头登记表。插件 getMediaSource 可能返回
 * {url, headers:{Referer,User-Agent}}，部分直链缺 Referer/UA 会 403。
 * 播放前按 url 登记，PlayerHolder 的 ResolvingDataSource 加载时
 * 按 uri 取出注入请求头。播放结束即清理，避免残留。
 */
object OnlineHeaders {
    private val map = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()

    fun put(url: String, headers: Map<String, String>) {
        if (url.isBlank() || headers.isEmpty()) return
        map[url] = headers
    }

    fun get(url: String): Map<String, String> = map[url] ?: emptyMap()

    fun clear(url: String) { map.remove(url) }
}

/**
 * 本地歌曲在线播放：MusicFree 插件按优先级自搜（search + getMediaSource）
 * 解析直链，第一个成功胜出。直链会过期，属临时播放，不写入队列快照、
 * 不做「恢复上次播放」。失败落账与竞速路径同一套自动关闭分类/阈值。
 */
object OnlinePlayback {

    private const val TAG = "在线播放"

    /** 取在线播放直链；失败返回 null */
    suspend fun resolveUrl(context: Context, song: Song): String? {
        if (!Prefs.pluginEnabled) return null
        val plugins = PluginStore.usablePlugins()
            .filter { "musicUrl" in it.actions }
        if (plugins.isEmpty()) return null

        val failures = mutableListOf<ScriptAutoDisable.Failure>()
        fun settle(winner: PluginStore.Meta?, winnerSource: String?) {
            ScriptAutoDisableStore.settle(
                failures = failures,
                hasWinner = winner != null,
                songKey = "${song.title}|${song.artist}",
                winnerPluginId = winner?.id,
                winnerSource = winnerSource,
            )
        }

        for (meta in plugins) {
            val key = meta.sources.firstOrNull() ?: continue
            if (key in meta.disabledPlatforms) continue
            val r = MusicFreeHost.getMediaSource(
                meta, "", song.title, song.artist,
                quality = Prefs.playQuality, priority = true,
                durationMs = song.durationMs, album = song.album,
            )
            val url = extractUrl(r.text)
            if (url != null) {
                OnlineHeaders.put(url, extractHeaders(r.text))
                AppLog.i(TAG, "命中 ${song.title} -> ${meta.name} ${url.substringBefore('?')}")
                settle(meta, key)
                return url
            }
            failures += ScriptAutoDisable.Failure(
                meta.id, meta.name, key,
                ScriptAutoDisable.classify(r.note.ifBlank { "无直链" }),
            )
        }
        settle(null, null)
        return null
    }

    /** 从插件返回里提取 HTTP 请求头（部分直链需 Referer/UA 才能播） */
    fun extractHeaders(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val t = raw.trim()
        if (!t.startsWith("{")) return emptyMap()
        return runCatching {
            val o = org.json.JSONObject(t)
            val h = o.optJSONObject("headers") ?: return emptyMap()
            val out = LinkedHashMap<String, String>()
            h.keys().forEach { k -> out[k] = h.optString(k) }
            out
        }.getOrDefault(emptyMap())
    }

    /** 从插件返回里提取可播放直链；可能返回 {url:...} JSON 或纯字符串 */
    fun extractUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim()
        if (t.length < 10) return null
        if (t.startsWith("{") && t.contains("\"url\"")) {
            return runCatching {
                val o = org.json.JSONObject(t)
                o.optString("url").takeIf { it.isNotBlank() }
            }.getOrNull()
        }
        return t.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }
}
