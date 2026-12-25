package com.mucar.player.data

import android.content.Context
import com.mucar.player.data.online.MusicFreeHost
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.OnlineStore
import com.mucar.player.data.online.PluginStore
import org.json.JSONObject

/**
 * 手动歌词：用户自己搜候选、选一首关联保存，或直接编辑文本保存。
 * 关联歌词优先级最高（压过内嵌/同名 .lrc/自动补全）——用户手动选的就是要纠正自动匹配。
 * 不做译文：编辑/保存时 [lang:] 译文行直接剔除。
 */
object ManualLyricsStore {
    private const val PREFS = "mumusic_manual_lyrics"

    data class Entry(
        val lrc: String,
        val source: String,
        val matchedTitle: String,
        val matchedArtist: String,
        val updatedAt: Long,
    )

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context, songId: Long): Lyrics? {
        val entry = entry(context, songId) ?: return null
        val (lines, synced) = OnlineStore.toLyricLines(entry.lrc)
        if (lines.isEmpty()) return null
        return Lyrics(
            lines = lines, synced = synced,
            wordLevel = lines.any { it.words.isNotEmpty() },
            source = "手动关联 · ${entry.source}",
        )
    }

    fun entry(context: Context, songId: Long): Entry? {
        val raw = sp(context).getString("s$songId", null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            Entry(
                lrc = o.optString("lrc"),
                source = o.optString("source", "手动"),
                matchedTitle = o.optString("title"),
                matchedArtist = o.optString("artist"),
                updatedAt = o.optLong("updatedAt"),
            ).takeIf { it.lrc.isNotBlank() }
        }.getOrNull()
    }

    fun save(
        context: Context, songId: Long, lrc: String,
        source: String, matchedTitle: String, matchedArtist: String,
    ): Boolean {
        val normalized = ManualLyricLogic.normalizeEdited(lrc) ?: return false
        val o = JSONObject()
            .put("lrc", normalized)
            .put("source", source)
            .put("title", matchedTitle)
            .put("artist", matchedArtist)
            .put("updatedAt", System.currentTimeMillis())
        sp(context).edit().putString("s$songId", o.toString()).apply()
        AppLog.i("歌词", "手动关联保存 songId=$songId 来源=$source 行数=${ManualLyricLogic.lineCount(normalized)}")
        return true
    }

    fun clear(context: Context, songId: Long) {
        sp(context).edit().remove("s$songId").apply()
        AppLog.i("歌词", "手动关联已清除 songId=$songId")
    }
}

/** 手动搜索候选（插件搜索结果 + 四源/LrcAPI 按词查询）。 */
object ManualLyricSearch {

    data class Candidate(
        val title: String,
        val artist: String,
        val album: String,
        val sourceLabel: String,
        val result: OnlineSearch.Result? = null,
        /** 四源查询直接拿到的歌词（插件候选需再取） */
        val lrc: String? = null,
    )

    /** 插件候选搜索（需已导入 MusicFree 插件）。 */
    suspend fun searchPlugins(keyword: String): List<Candidate> =
        OnlineSearch.search(keyword).map { r ->
            Candidate(r.title, r.artist, r.album, r.sourceLabel, result = r)
        }

    /** 取插件候选的歌词（精确 item，不自搜）。 */
    suspend fun fetchPluginLyric(candidate: Candidate): String? {
        val r = candidate.result ?: return candidate.lrc
        val meta = PluginStore.all().firstOrNull { it.id == r.mfScriptId }
            ?: PluginStore.usablePlugins().firstOrNull()
            ?: return null
        if (r.mfItemJson.isBlank()) return null
        val fetched = MusicFreeHost.getLyricForItem(meta, r.mfItemJson)
        return fetched.text?.takeIf { it.isNotBlank() }
    }

    /** 四源/LrcAPI 按歌名+歌手查一条候选（无插件时也能手动关联）。 */
    suspend fun searchBuiltin(
        context: Context, song: Song, title: String, artist: String,
    ): Candidate? {
        val r = OnlineStore.lookup(
            context = context, song = song,
            wantLyrics = true, wantCover = false, wantMeta = false,
            force = true, queryTitle = title, queryArtist = artist,
        )
        val lrc = r.lyricsLrc?.takeIf { it.isNotBlank() } ?: return null
        return Candidate(
            title = r.hitTitle ?: title,
            artist = r.hitArtist ?: artist,
            album = r.album ?: "",
            sourceLabel = r.lyricSource ?: r.storefront ?: "在线补全",
            lrc = lrc,
        )
    }
}
