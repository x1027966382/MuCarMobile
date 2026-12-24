package com.mucar.player.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * 自建歌单（歌单名 → 歌曲ID 有序列表），加播放次数与最近播放记录。
 * 全部存 SharedPreferences，量小不需要数据库。
 */
data class Playlist(
    val name: String,
    val songIds: List<Long>,
)

data class PlaylistImportResult(val songIds: List<Long>, val matched: Int, val missing: Int)

/** 仅解析清单文本；相对路径只在库内后缀唯一时命中，不打开清单里的路径。 */
fun parseLocalPlaylist(input: InputStream, songs: List<Song>): PlaylistImportResult {
    val paths = songs.mapNotNull { song ->
        song.path.takeIf { it.startsWith("/") }?.let { path ->
            File(path).toPath().normalize().toString() to song.id
        }
    }
    // 1T 曲库可能有上万首歌；绝对路径用索引，避免每条清单都全表扫描。
    val absoluteIndex = paths.groupBy({ it.first }, { it.second })
    val ids = LinkedHashSet<Long>()
    var matched = 0
    var missing = 0
    input.bufferedReader(Charsets.UTF_8).useLines { lines ->
        lines.forEach { raw ->
            val line = raw.removePrefix("\uFEFF").trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach // 包括 #EXTINF
            val filePath = when {
                line.startsWith("file:", ignoreCase = true) -> {
                    val uri = Uri.parse(line)
                    if (uri.scheme != "file" || !uri.authority.isNullOrEmpty()) null else uri.path
                }
                Regex("^[A-Za-z][A-Za-z0-9+.-]*:.*").matches(line) -> null
                else -> line.replace('\\', '/')
            }
            val normalized = filePath?.takeIf { '\u0000' !in it }?.let { path ->
                val parts = path.split('/')
                if (parts.any { it == ".." }) null
                else File(path).toPath().normalize().toString()
            }?.takeIf { it.isNotBlank() && it != "." }
            val matches: List<Long> = if (normalized == null) emptyList() else if (normalized.startsWith("/")) {
                absoluteIndex[normalized].orEmpty()
            } else {
                paths.filter { it.first.endsWith("/$normalized") }.map { it.second }
            }
            if (matches.size == 1) {
                matched++
                ids.add(matches.single())
            } else missing++
        }
    }
    return PlaylistImportResult(ids.toList(), matched, missing)
}

object PlaylistStore {

    private lateinit var sp: android.content.SharedPreferences
    private val mutex = Mutex()

    fun init(context: Context) {
        if (!this::sp.isInitialized) {
            sp = context.applicationContext
                .getSharedPreferences("mucar_playlists", Context.MODE_PRIVATE)
        }
    }

    private val ready: Boolean get() = this::sp.isInitialized

    // ---------- 歌单 ----------

    suspend fun loadPlaylists(): List<Playlist> = mutex.withLock {
        if (!ready) return@withLock emptyList()
        runCatching {
            val arr = JSONArray(sp.getString("playlists", "[]") ?: "[]")
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val ids = o.optJSONArray("ids") ?: return@mapNotNull null
                Playlist(
                    name = o.getString("name"),
                    songIds = (0 until ids.length()).mapNotNull { ids.optLong(it, -1L) }.filter { it != 0L && it != -1L },
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun savePlaylists(playlists: List<Playlist>) = mutex.withLock {
        if (!ready) return@withLock
        val arr = JSONArray()
        playlists.forEach { p ->
            val ids = JSONArray()
            p.songIds.forEach { ids.put(it) }
            arr.put(JSONObject().put("name", p.name).put("ids", ids))
        }
        sp.edit().putString("playlists", arr.toString()).apply()
    }

    // ---------- 播放次数 ----------

    private fun loadCountsLocked(): MutableMap<Long, Int> {
        val raw = sp.getString("playCounts", null) ?: return HashMap()
        return runCatching {
            val o = JSONObject(raw)
            val m = HashMap<Long, Int>()
            o.keys().forEach { k -> k.toLongOrNull()?.let { m[it] = o.optInt(k) } }
            m
        }.getOrDefault(HashMap())
    }

    fun loadCounts(): Map<Long, Int> {
        if (!ready) return emptyMap()
        return loadCountsLocked()
    }

    fun bumpCount(id: Long): Map<Long, Int> {
        if (!ready) return emptyMap()
        val m = loadCountsLocked()
        m[id] = (m[id] ?: 0) + 1
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k.toString(), v) }
        sp.edit().putString("playCounts", o.toString()).apply()
        return m
    }

    // ---------- 最近播放（新听过的在前，最多 50 条） ----------

    private fun loadRecentLocked(): MutableList<Long> {
        val raw = sp.getString("recent", null) ?: return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optLong(it, -1L) }.filter { it != 0L && it != -1L }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    fun loadRecent(): List<Long> {
        if (!ready) return emptyList()
        return loadRecentLocked()
    }

    fun pushRecent(id: Long): List<Long> {
        if (!ready) return emptyList()
        val list = loadRecentLocked()
        list.remove(id)
        list.add(0, id)
        while (list.size > 50) list.removeAt(list.lastIndex)
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        sp.edit().putString("recent", arr.toString()).apply()
        return list
    }

    fun removeRecent(id: Long): List<Long> {
        if (!ready) return emptyList()
        val list = loadRecentLocked()
        list.remove(id)
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        sp.edit().putString("recent", arr.toString()).apply()
        return list
    }

    fun clearRecent(): List<Long> {
        if (ready) sp.edit().remove("recent").apply()
        return emptyList()
    }

    // ---------- 播放历史（带时刻，最多 200 条，历史页用） ----------

    fun loadHistory(): List<PlayHistoryEntry> {
        if (!ready) return emptyList()
        val raw = sp.getString("playHistory", null)
        if (raw != null) return PlayHistoryLogic.decode(raw)
        // 首次升级：用旧最近播放做种子（无时刻），并落盘避免每次重迁
        val seeded = PlayHistoryLogic.seedFromRecent(loadRecentLocked())
        if (seeded.isNotEmpty()) {
            sp.edit().putString("playHistory", PlayHistoryLogic.encode(seeded)).apply()
        }
        return seeded
    }

    private fun saveHistory(history: List<PlayHistoryEntry>): List<PlayHistoryEntry> {
        if (ready) {
            sp.edit().putString("playHistory", PlayHistoryLogic.encode(history)).apply()
        }
        return history
    }

    fun pushHistory(id: Long, playedAtMs: Long): List<PlayHistoryEntry> {
        if (!ready) return emptyList()
        return saveHistory(PlayHistoryLogic.push(loadHistory(), id, playedAtMs))
    }

    fun removeHistory(id: Long): List<PlayHistoryEntry> {
        if (!ready) return emptyList()
        return saveHistory(PlayHistoryLogic.remove(loadHistory(), id))
    }

    fun clearHistory(): List<PlayHistoryEntry> {
        if (ready) sp.edit().remove("playHistory").apply()
        return emptyList()
    }
}
