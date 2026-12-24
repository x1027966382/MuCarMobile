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
 * 歌手 / 专辑信息查询与专辑歌曲补全。
 *
 * 歌手/专辑信息走内置四源平台公开接口（QQ/网易/酷狗/酷我，
 * 歌词封面补全同一套来源）；专辑缺失歌曲的直链由 MusicFree
 * 插件自搜解析。结果按「平台id + 类型 + 对象id」存
 * SharedPreferences；负结果不缓存。
 */
object ArtistAlbumStore {

    private const val TAG = "歌手专辑"
    private const val PREFS = "mucar_artist_album_v1"
    private const val QUERY_TIMEOUT_MS = 5_000L

    /**
     * 查询歌手信息。
     * [artistId] 平台歌手 id；[name] 歌手名（兜底匹配）。
     * 走四源平台 API，按来源优先级取第一个有效结果。
     */
    suspend fun artistInfo(context: Context, artistId: String, name: String): ArtistInfo? =
        withContext(Dispatchers.IO) {
            if (!Prefs.onlineEnabled || artistId.isBlank()) return@withContext null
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
     * 走四源平台 API，按来源优先级取第一个有效结果。
     */
    suspend fun albumInfo(context: Context, albumId: String, name: String, artist: String): AlbumInfo? =
        withContext(Dispatchers.IO) {
            if (!Prefs.onlineEnabled || albumId.isBlank()) return@withContext null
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
     * 走四源平台 API，按来源优先级取第一个有效结果。
     */
    suspend fun albumSongs(context: Context, albumId: String, name: String, artist: String): List<AlbumSong> =
        withContext(Dispatchers.IO) {
            if (!Prefs.onlineEnabled || albumId.isBlank()) return@withContext emptyList()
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

    /**
     * 补全专辑缺失歌曲：本地没有的歌曲用 MusicFree 插件自搜解析直链。
     * 返回每首缺失歌曲的解析结果（title → 直链，解析失败的不返回）。
     */
    suspend fun fillAlbumMissingSongs(
        context: Context,
        albumSongs: List<AlbumSong>,
        localTitles: Set<String>,
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (albumSongs.isEmpty() || !Prefs.pluginEnabled) return@withContext emptyMap()
        val plugins = PluginStore.usablePlugins().filter { "musicUrl" in it.actions }
        if (plugins.isEmpty()) return@withContext emptyMap()

        val normalizedLocal = localTitles.map { OnlineStore.normalize(it) }.toSet()
        val missing = albumSongs.filter {
            OnlineStore.normalize(it.title) !in normalizedLocal
        }
        if (missing.isEmpty()) return@withContext emptyMap()

        val result = mutableMapOf<String, String>()
        for (s in missing) {
            for (meta in plugins) {
                val key = meta.sources.firstOrNull() ?: continue
                if (key in meta.disabledPlatforms) continue
                val r = MusicFreeHost.getMediaSource(
                    meta, "", s.title, s.artist, DownloadQuality.DEFAULT,
                )
                val url = OnlinePlayback.extractUrl(r.text)
                if (url != null) {
                    OnlineHeaders.put(url, OnlinePlayback.extractHeaders(r.text))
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
