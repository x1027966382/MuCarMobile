package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * 3.4.18：歌手 / 专辑 信息查询与专辑歌曲补全。
 *
 * ## 能力路由（对齐 LX 协议，脚本优先）
 * - **优先走脚本**：JS 音源脚本 inited 声明了 artistInfo / albumInfo / albumSongs 等 action 时，
 *   直接调用脚本执行，脚本是第一选择。
 * - **降级平台 API**：脚本未声明该 action，或脚本调用失败时，降级到宿主直连的
 *   QQ音乐 / 网易云等平台公开接口（[SourceRegistry]），按来源优先级取第一个有效结果。
 *
 * ## 链路
 * - 歌手信息：脚本 → QQ音乐 → 网易云 → 酷狗 → 酷我
 * - 专辑信息：脚本 → QQ音乐 → 网易云 → 酷狗 → 酷我
 * - 专辑歌曲列表：脚本 → QQ音乐 → 网易云 → 酷狗 → 酷我
 *
 * ## 缓存
 * 结果按「平台id + 类型 + 对象id」存 SharedPreferences，避免重复请求。
 * 负结果不缓存（平台接口可能临时故障，下次再试）。
 */
object ArtistAlbumStore {

    private const val TAG = "歌手专辑"
    private const val PREFS = "mucar_artist_album_v1"
    private const val QUERY_TIMEOUT_MS = 5_000L

    /** 取启用的脚本；脚本声明了 [action] 的子集 */
    private fun scriptsWithAction(action: String): List<JsSourceHost.Meta> {
        if (!Prefs.jsSourceEnabled) return emptyList()
        return JsSourceHost.all().filter { it.enabled && it.content.isNotBlank() && it.protocol == "lx" && it.actions.contains(action) }
    }

    /**
     * 查询歌手信息。
     * [artistId] 平台歌手 id；[name] 歌手名（兜底匹配）。
     * 优先走脚本声明的 artistInfo action，脚本不支持才降级平台 API。
     */
    suspend fun artistInfo(context: Context, artistId: String, name: String): ArtistInfo? =
        withContext(Dispatchers.IO) {
            if (!Prefs.onlineEnabled || artistId.isBlank()) return@withContext null
            // 1) 优先走脚本
            for (meta in scriptsWithAction("artistInfo")) {
                val r = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
                    callScriptArtistInfo(meta, artistId, name)
                } ?: continue
                if (r != null) {
                    AppLog.i(TAG, "歌手信息命中脚本 ${meta.name}: ${r.name}")
                    cachePut(context, "artist", "script", artistId, r)
                    return@withContext r
                }
            }
            // 2) 降级平台 API
            runCatching {
                for (src in SourceRegistry.all) {
                    if (SourceRegistry.isCooling(src.id)) continue
                    val r = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
                        src.artistInfo(artistId, name)
                    } ?: continue
                    if (r != null) {
                        AppLog.i(TAG, "歌手信息命中 ${src.label}: ${r.name}")
                        cachePut(context, "artist", src.id, artistId, r)
                        return@withContext r
                    }
                }
                AppLog.w(TAG, "歌手信息未命中: $artistId / $name")
                null
            }.getOrNull()
        }

    /**
     * 查询专辑信息。
     * [albumId] 平台专辑 id；[name] 专辑名；[artist] 专辑歌手。
     * 优先走脚本声明的 albumInfo action，脚本不支持才降级平台 API。
     */
    suspend fun albumInfo(context: Context, albumId: String, name: String, artist: String): AlbumInfo? =
        withContext(Dispatchers.IO) {
            if (!Prefs.onlineEnabled || albumId.isBlank()) return@withContext null
            // 1) 优先走脚本
            for (meta in scriptsWithAction("albumInfo")) {
                val r = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
                    callScriptAlbumInfo(meta, albumId, name, artist)
                } ?: continue
                if (r != null) {
                    AppLog.i(TAG, "专辑信息命中脚本 ${meta.name}: ${r.name}")
                    cachePut(context, "album", "script", albumId, r)
                    return@withContext r
                }
            }
            // 2) 降级平台 API
            runCatching {
                for (src in SourceRegistry.all) {
                    if (SourceRegistry.isCooling(src.id)) continue
                    val r = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
                        src.albumInfo(albumId, name, artist)
                    } ?: continue
                    if (r != null) {
                        AppLog.i(TAG, "专辑信息命中 ${src.label}: ${r.name}")
                        cachePut(context, "album", src.id, albumId, r)
                        return@withContext r
                    }
                }
                AppLog.w(TAG, "专辑信息未命中: $albumId / $name")
                null
            }.getOrNull()
        }

    /**
     * 查询专辑歌曲列表，用于补全专辑缺失歌曲。
     * [albumId] 平台专辑 id；[name] 专辑名；[artist] 专辑歌手。
     * 优先走脚本声明的 albumSongs action，脚本不支持才降级平台 API。
     */
    suspend fun albumSongs(context: Context, albumId: String, name: String, artist: String): List<AlbumSong> =
        withContext(Dispatchers.IO) {
            if (!Prefs.onlineEnabled || albumId.isBlank()) return@withContext emptyList()
            // 1) 优先走脚本
            for (meta in scriptsWithAction("albumSongs")) {
                val r = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
                    callScriptAlbumSongs(meta, albumId, name, artist)
                } ?: continue
                if (r.isNotEmpty()) {
                    AppLog.i(TAG, "专辑歌曲命中脚本 ${meta.name}: ${r.size} 首")
                    cachePut(context, "albumSongs", "script", albumId, r)
                    return@withContext r
                }
            }
            // 2) 降级平台 API
            runCatching {
                for (src in SourceRegistry.all) {
                    if (SourceRegistry.isCooling(src.id)) continue
                    val r = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
                        src.albumSongs(albumId, name, artist)
                    } ?: continue
                    if (r.isNotEmpty()) {
                        AppLog.i(TAG, "专辑歌曲命中 ${src.label}: ${r.size} 首")
                        cachePut(context, "albumSongs", src.id, albumId, r)
                        return@withContext r
                    }
                }
                AppLog.w(TAG, "专辑歌曲未命中: $albumId / $name")
                emptyList<AlbumSong>()
            }.getOrDefault(emptyList<AlbumSong>())
        }

    // ---------------- 脚本调用解析 ----------------

    /** 调用脚本的 artistInfo action，把脚本返回的 JSON 解析成 ArtistInfo */
    private suspend fun callScriptArtistInfo(
        meta: JsSourceHost.Meta, artistId: String, name: String,
    ): ArtistInfo? = runCatching {
        val r = JsSourceHost.callScriptAction(
            meta.content, meta.sources.firstOrNull() ?: "", "artistInfo",
            mapOf("artistId" to artistId, "name" to name),
        )
        if (r.text.isNullOrBlank()) return null
        val o = JSONObject(r.text)
        ArtistInfo(
            source = "script",
            artistId = artistId,
            name = o.optString("name").ifBlank { name },
            picUrl = o.optStringOrNull("picUrl"),
            description = o.optStringOrNull("description"),
            songCount = o.optInt("songCount", 0),
            albumCount = o.optInt("albumCount", 0),
        )
    }.getOrNull()

    /** 调用脚本的 albumInfo action，把脚本返回的 JSON 解析成 AlbumInfo */
    private suspend fun callScriptAlbumInfo(
        meta: JsSourceHost.Meta, albumId: String, name: String, artist: String,
    ): AlbumInfo? = runCatching {
        val r = JsSourceHost.callScriptAction(
            meta.content, meta.sources.firstOrNull() ?: "", "albumInfo",
            mapOf("albumId" to albumId, "name" to name, "artist" to artist),
        )
        if (r.text.isNullOrBlank()) return null
        val o = JSONObject(r.text)
        AlbumInfo(
            source = "script",
            albumId = albumId,
            name = o.optString("name").ifBlank { name },
            artist = o.optString("artist").ifBlank { artist },
            picUrl = o.optStringOrNull("picUrl"),
            publishTime = o.optLong("publishTime", 0L),
            description = o.optStringOrNull("description"),
            songCount = o.optInt("songCount", 0),
        )
    }.getOrNull()

    /** 调用脚本的 albumSongs action，把脚本返回的 JSON 解析成 AlbumSong 列表 */
    private suspend fun callScriptAlbumSongs(
        meta: JsSourceHost.Meta, albumId: String, name: String, artist: String,
    ): List<AlbumSong> = runCatching {
        val r = JsSourceHost.callScriptAction(
            meta.content, meta.sources.firstOrNull() ?: "", "albumSongs",
            mapOf("albumId" to albumId, "name" to name, "artist" to artist),
        )
        if (r.text.isNullOrBlank()) return emptyList()
        val arr = JSONObject(r.text).optJSONArray("songs") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            AlbumSong(
                songId = o.optLong("songId"),
                songmid = o.optString("songmid"),
                title = o.optString("title").ifBlank { name },
                artist = o.optString("artist").ifBlank { artist },
                album = o.optString("album").ifBlank { name },
                durationMs = o.optLong("durationMs", 0L),
                picUrl = o.optStringOrNull("picUrl"),
            )
        }
    }.getOrDefault(emptyList())

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").takeIf { it.isNotBlank() }
    }

    /**
     * 补全专辑缺失歌曲：用专辑歌曲列表里本地没有的歌曲，调用 JS 音源脚本解析播放直链。
     *
     * [albumSongs] 专辑歌曲列表；[localTitles] 本地已有的歌曲标题集合（用于判断缺失）。
     * 返回每首缺失歌曲的解析结果（title → 直链，解析失败的不返回）。
     */
    suspend fun fillAlbumMissingSongs(
        context: Context,
        albumSongs: List<AlbumSong>,
        localTitles: Set<String>,
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (albumSongs.isEmpty() || !Prefs.jsSourceEnabled) return@withContext emptyMap()
        val scripts = JsSourceHost.all().filter { it.enabled && it.content.isNotBlank() && it.protocol == "lx" }
        if (scripts.isEmpty()) return@withContext emptyMap()

        val missing = albumSongs.filter { song ->
            OnlineStore.normalize(song.title) !in localTitles.map { OnlineStore.normalize(it) }
        }
        if (missing.isEmpty()) return@withContext emptyMap()

        val result = mutableMapOf<String, String>()
        for (s in missing) {
            for (meta in scripts) {
                val declared = meta.sources
                if (declared.isEmpty()) continue
                val mid = when {
                    s.songId > 0L && declared.contains("tx") -> s.songId.toString()
                    s.songmid.isNotBlank() && declared.contains("tx") -> s.songmid
                    s.songId > 0L && declared.contains("wy") -> s.songId.toString()
                    s.songmid.isNotBlank() && declared.contains("wy") -> s.songmid
                    else -> ""
                }
                val r = JsSourceHost.resolveMusicUrl(
                    meta.content, declared.first(), mid, s.title, s.artist, s.album,
                )
                val url = OnlinePlayback.extractUrl(r.text)
                if (url != null) {
                    result[s.title] = url
                    AppLog.i(TAG, "专辑补全命中 ${s.title} -> ${meta.name}")
                    break
                }
            }
        }
        result
    }

    // ---------------- 缓存 ----------------

    private fun cachePut(context: Context, type: String, sourceId: String, id: String, data: Any) {
        runCatching {
            val key = "$type|$sourceId|$id"
            val o = JSONObject().apply {
                when (data) {
                    is ArtistInfo -> {
                        put("name", data.name)
                        put("pic", data.picUrl)
                        put("desc", data.description)
                        put("songCount", data.songCount)
                        put("albumCount", data.albumCount)
                    }
                    is AlbumInfo -> {
                        put("name", data.name)
                        put("artist", data.artist)
                        put("pic", data.picUrl)
                        put("publishTime", data.publishTime)
                        put("desc", data.description)
                        put("songCount", data.songCount)
                    }
                    is List<*> -> {
                        put("size", (data as List<*>).size)
                        put("songs", org.json.JSONArray().apply {
                            (data as List<AlbumSong>).forEach { s ->
                                put(org.json.JSONObject().apply {
                                    put("songId", s.songId)
                                    put("songmid", s.songmid)
                                    put("title", s.title)
                                    put("artist", s.artist)
                                    put("album", s.album)
                                    put("durationMs", s.durationMs)
                                    put("picUrl", s.picUrl)
                                })
                            }
                        })
                    }
                }
            }
            sp(context).edit().putString(key, o.toString()).apply()
        }
    }

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
