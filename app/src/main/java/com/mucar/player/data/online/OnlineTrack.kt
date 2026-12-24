package com.mucar.player.data.online

import com.mucar.player.data.Song
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/**
 * 在线曲目的持久引用（1.4.6）。
 *
 * 搜索结果不再只是一次性直链：它被编码进 Song.uri（mumusic-online://），
 * 用稳定负 id 进入与本地歌曲完全相同的队列 / 收藏 / 最近播放 / 播放计数体系。
 * 直链本身不落盘（会过期），真正播放时再由 MusicFree 插件竞速解析。
 * 编解码只用 java.*，纯逻辑可单测。
 */
data class OnlineTrackRef(
    val source: String,
    val sourceLabel: String,
    val songId: String,
    val songmid: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val coverUrl: String? = null,
    val artistId: String = "",
    val albumId: String = "",
    val alternates: List<OnlineSearch.Candidate> = emptyList(),
    val mfScriptId: String = "",
    val mfItemJson: String = "",
) {
    /** 稳定负 id：同平台同曲目永远同 id，与 MediaStore 正 id 永不冲突。 */
    val stableId: Long get() = OnlineTrack.stableId(source, songId, songmid, title, artist)

    fun toResult(): OnlineSearch.Result = OnlineSearch.Result(
        source = source,
        sourceLabel = sourceLabel,
        songId = songId,
        songmid = songmid,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        coverUrl = coverUrl,
        artistId = artistId,
        albumId = albumId,
        alternates = alternates,
        mfScriptId = mfScriptId,
        mfItemJson = mfItemJson,
    )

    fun toSong(): Song = Song(
        id = stableId,
        uri = OnlineTrack.encode(this),
        title = title,
        artist = artist,
        album = album,
        albumId = 0L,
        durationMs = durationMs,
        path = "在线 · ${sourceLabel.ifBlank { source }}",
        dateAdded = 0L,
    )

    companion object {
        fun fromResult(r: OnlineSearch.Result): OnlineTrackRef = OnlineTrackRef(
            source = r.source,
            sourceLabel = r.sourceLabel,
            songId = r.songId,
            songmid = r.songmid,
            title = r.title,
            artist = r.artist,
            album = r.album,
            durationMs = r.durationMs,
            coverUrl = r.coverUrl,
            artistId = r.artistId,
            albumId = r.albumId,
            alternates = r.alternates,
            mfScriptId = r.mfScriptId,
            mfItemJson = r.mfItemJson,
        )
    }
}

object OnlineTrack {
    const val SCHEME = "mumusic-online://v1/"

    fun isOnline(song: Song): Boolean = song.uri.startsWith(SCHEME)
    fun isOnlineUri(uri: String?): Boolean = uri?.startsWith(SCHEME) == true

    fun refOf(song: Song): OnlineTrackRef? = decode(song.uri)

    /** FNV-1a 64 → 负 id。避开 -1/0 等哨兵值。 */
    fun stableId(source: String, songId: String, songmid: String, title: String, artist: String): Long {
        val platformId = songId.ifBlank { songmid }
        val key = if (platformId.isNotBlank()) "$source|$platformId"
            else "$source|${title.trim().lowercase()}|${artist.trim().lowercase()}"
        var hash = -3750763034362895579L // FNV offset basis
        for (b in key.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xff)
            hash *= 1099511628211L // FNV prime
        }
        // 独立区段 -(4e12..5e12)，与 Subsonic 负 id 区段 [-4e9,-2e9] 不重叠
        val magnitude = (hash and Long.MAX_VALUE) % 1_000_000_000_000L
        return -(4_000_000_000_001L + magnitude)
    }

    fun encode(ref: OnlineTrackRef): String {
        val fields = listOf(
            ref.source, ref.sourceLabel, ref.songId, ref.songmid,
            ref.title, ref.artist, ref.album, ref.durationMs.toString(),
            ref.coverUrl.orEmpty(), ref.artistId, ref.albumId,
            ref.alternates.joinToString(";") { c ->
                listOf(
                    c.source, c.songId, c.songmid, c.durationMs.toString(),
                    c.mfScriptId, c.mfItemJson, c.label,
                ).joinToString(",") { enc(it) }
            },
            ref.mfScriptId, ref.mfItemJson,
        )
        val payload = fields.joinToString("\n") { enc(it) }
        val b64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toByteArray(Charsets.UTF_8))
        return SCHEME + b64
    }

    fun decode(uri: String?): OnlineTrackRef? {
        if (uri.isNullOrBlank() || !uri.startsWith(SCHEME)) return null
        return runCatching {
            val raw = Base64.getUrlDecoder().decode(uri.removePrefix(SCHEME))
            val fields = String(raw, Charsets.UTF_8).split("\n").map { dec(it) }
            if (fields.size < 11) return null
            val alternates = fields.getOrNull(11).orEmpty()
                .split(";")
                .filter { it.isNotBlank() }
                .mapNotNull { part ->
                    val c = part.split(",").map { dec(it) }
                    if (c.size < 4) null else OnlineSearch.Candidate(
                        source = c[0], songId = c[1], songmid = c[2],
                        durationMs = c[3].toLongOrNull() ?: 0L,
                        mfScriptId = c.getOrElse(4) { "" },
                        mfItemJson = c.getOrElse(5) { "" },
                        label = c.getOrElse(6) { "" },
                    )
                }
            OnlineTrackRef(
                source = fields[0],
                sourceLabel = fields[1],
                songId = fields[2],
                songmid = fields[3],
                title = fields[4],
                artist = fields[5],
                album = fields[6],
                durationMs = fields[7].toLongOrNull() ?: 0L,
                coverUrl = fields[8].ifBlank { null },
                artistId = fields[9],
                albumId = fields[10],
                alternates = alternates,
                mfScriptId = fields.getOrElse(12) { "" },
                mfItemJson = fields.getOrElse(13) { "" },
            )
        }.getOrNull()
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String): String = URLDecoder.decode(s, "UTF-8")
}

/**
 * 在线曲目目录：收藏/最近播放只存 id，重启后靠这里把负 id 还原成 Song。
 * 存 Prefs 原始字符串（id\turi 每行一条），上限 500 条，最新在前。
 */
object OnlineTrackStore {
    private const val KEY = "onlineTrackCatalogV1"
    private const val MAX = 500
    @Volatile private var memory: List<Song>? = null
    @Volatile private var memoryKey: String? = null

    private fun scopedKey(): String =
        com.mucar.player.data.AccountStore.scopedKey(KEY)

    fun remember(song: Song) {
        if (!OnlineTrack.isOnline(song)) return
        val current = load().filterNot { it.id == song.id }
        save((listOf(song) + current).take(MAX))
    }

    fun rememberAll(songs: List<Song>) {
        val online = songs.filter { OnlineTrack.isOnline(it) }
        if (online.isEmpty()) return
        val ids = online.map { it.id }.toSet()
        save((online + load().filterNot { it.id in ids }).take(MAX))
    }

    fun load(): List<Song> {
        val key = scopedKey()
        memory?.takeIf { memoryKey == key }?.let { return it }
        val loaded = parse(com.mucar.player.data.Prefs.rawString(key))
        memory = loaded
        memoryKey = key
        return loaded
    }

    fun byId(id: Long): Song? = load().firstOrNull { it.id == id }

    fun resolve(ids: List<Long>): List<Song> {
        if (ids.none { it < 0 }) return emptyList()
        val byId = load().associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    internal fun parse(raw: String?): List<Song> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val uri = line.substring(tab + 1)
            OnlineTrack.decode(uri)?.toSong()
        }.distinctBy { it.id }.toList()
    }

    internal fun serialize(songs: List<Song>): String =
        songs.filter { OnlineTrack.isOnline(it) }
            .joinToString("\n") { "${it.id}\t${it.uri}" }

    private fun save(songs: List<Song>) {
        // 收藏/最近/会话引用的在线曲 pin 住不淘汰，避免重启后变孤儿
        val pinned = runCatching {
            com.mucar.player.data.Prefs.favoriteIds() +
                com.mucar.player.data.PlaylistStore.loadRecent().toSet() +
                (com.mucar.player.data.Prefs.loadSession()?.ids?.toSet() ?: emptySet())
        }.getOrDefault(emptySet())
        val kept = if (songs.size <= MAX) songs else {
            val head = songs.take(MAX)
            head + songs.drop(MAX).filter { it.id in pinned }
        }
        memory = kept
        memoryKey = scopedKey()
        com.mucar.player.data.Prefs.setRawString(scopedKey(), serialize(kept))
    }
}
