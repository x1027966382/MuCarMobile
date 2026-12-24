package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song

/**
 * 3.4.17：在线播放。
 *
 * 用户自用、无风险诉求下，让 MuCar 能播放在线直链。
 *
 * 原理：本地歌曲先由内置四平台补全出各平台曲目 id（hitIds），
 * 再用 LX 自定义源脚本的 musicUrl 把这些 id 解析成在线播放直链，
 * 交给 Media3 播放。脚本的 source 与本地 hitIds 的平台键一一对应：
 *   qq→tx、ne→wy、kg→kg、kw→kw
 *
 * 诚实边界：
 * - 直链会过期，属临时播放，不写入队列快照、不做「恢复上次播放」。
 * - 需用户在设置里导入并启用 LX 音源脚本。
 * - 脚本可能内置搜索（给 songmid 就自己解析）；若没命中平台 id，
 *   也能直接给 title/artist 让脚本自行搜索，但成功率取决于脚本。
 */
/**
 * 在线直链 HTTP 头登记表。LX 脚本 musicUrl 可能返回 {url, headers:{Referer,User-Agent}}，
 * 部分直链缺 Referer/UA 会 403。播放前按 url 登记，PlayerHolder 的 ResolvingDataSource
 * 加载时按 uri 取出注入请求头。播放结束即清理，避免残留。
 */
object OnlineHeaders {
    private val map = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()

    fun put(url: String, headers: Map<String, String>) {
        if (url.isBlank() || headers.isEmpty()) return
        map[url] = headers
    }

    fun get(url: String): Map<String, String> = map[url] ?: emptyMap()

    /** 兼容带 query 的同源匹配：按去 query 的 base 也存一份，取时先精确后 base */
    fun clear(url: String) { map.remove(url) }
}

object OnlinePlayback {

    private const val TAG = "在线播放"

    /** 取在线播放直链；失败返回 null */
    suspend fun resolveUrl(context: Context, song: Song): String? {
        if (!Prefs.jsSourceEnabled) return null
        val scripts = JsSourceHost.all().filter { it.enabled && it.content.isNotBlank() && it.protocol == "lx" }
        if (scripts.isEmpty()) return null

        // 自动关闭落账收集（与竞速路径同一套分类/阈值，见 ScriptAutoDisable）
        val autoFailures = mutableListOf<ScriptAutoDisable.Failure>()
        fun settle(winner: JsSourceHost.Meta?, winnerLx: String?) {
            ScriptAutoDisableStore.settle(
                failures = autoFailures,
                hasWinner = winner != null,
                songKey = "${song.title}|${song.artist}",
                winnerScriptId = winner?.id,
                winnerLx = winnerLx,
            )
        }

        // 1) 优先用已缓存的平台 id 精确取链（命中率高）
        val cache = runCatching { OnlineStore.cached(context, song.id) }.getOrNull()
        val hitIds = cache?.hitIds ?: emptyMap()

        for (meta in scripts) {
            val declared = meta.sources
            if (declared.isEmpty()) continue
            // 对脚本声明的每个 source，看本地有没有对应平台 id
            for (sid in declared) {
                if (sid in meta.disabledPlatforms) continue
                val mid = when (sid) {
                    "tx" -> hitIds["qq"]
                    "wy" -> hitIds["ne"]
                    "kg" -> hitIds["kg"]
                    "kw" -> hitIds["kw"]
                    else -> null
                }
                if (mid.isNullOrBlank()) continue
                val r = JsSourceHost.resolveMusicUrl(
                    meta.content, sid, mid, song.title, song.artist, song.album,
                    quality = Prefs.playQuality, priority = true,
                )
                val url = extractUrl(r.text)
                if (url != null) {
                    AppLog.i(TAG, "命中 ${song.title} -> ${meta.name}[$sid] ${url.substringBefore('?')}")
                    settle(meta, sid)
                    return url
                }
                autoFailures += ScriptAutoDisable.Failure(
                    meta.id, meta.name, sid,
                    ScriptAutoDisable.classify(r.note.ifBlank { "无直链" }),
                )
            }
        }

        // 2) 兜底：把 songmid 留空，让脚本自行搜索
        for (meta in scripts) {
            val declared = meta.sources
            if (declared.isEmpty()) continue
            for (sid in declared) {
                if (sid in meta.disabledPlatforms) continue
                val r = JsSourceHost.resolveMusicUrl(
                    meta.content, sid, "", song.title, song.artist, song.album,
                    quality = Prefs.playQuality, priority = true,
                )
                val url = extractUrl(r.text)
                if (url != null) {
                    AppLog.i(TAG, "兜底命中 ${song.title} -> ${meta.name}[$sid] ${url.substringBefore('?')}")
                    settle(meta, sid)
                    return url
                }
                autoFailures += ScriptAutoDisable.Failure(
                    meta.id, meta.name, sid,
                    ScriptAutoDisable.classify(r.note.ifBlank { "无直链" }),
                )
            }
        }
        settle(null, null)
        return null
    }


    /** 从脚本 musicUrl 返回里提取 HTTP 请求头（部分直链需 Referer/UA 才能播） */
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
    /** 从脚本返回里提取可播放直链；脚本可能返回 {url:...} JSON 或纯字符串 */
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
