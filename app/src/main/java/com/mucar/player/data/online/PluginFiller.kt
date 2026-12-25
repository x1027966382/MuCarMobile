package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song

/**
 * MusicFree 插件作为「最后兜底」接入补全流程。
 *
 * 触发条件：用户开启插件、至少导入一个启用的 MusicFree 插件、
 * 内置四源 + LrcAPI 没补齐对应字段（歌词 / 封面）。
 * 歌词走插件 getLyric（自搜匹配），封面走插件 search 命中 artwork。
 * 插件补全永不阻塞主流程：异常/超时返回空，由调用方保持原状。
 */
object PluginFiller {

    private const val TAG = "插件补全"

    /** 本次运行内已失败的 插件id|action，不再重试（避免刷屏）。 */
    private val failedActions =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    data class Filled(
        val lyricsLrc: String? = null,
        val coverUrl: String? = null,
        val note: String = "",
    )

    /** 是否有可用的 MusicFree 插件 */
    fun isAvailable(): Boolean =
        Prefs.pluginEnabled && PluginStore.usablePlugins().isNotEmpty()

    /**
     * 兜底补全。needLyrics / needCover 由调用方按当前缺口传入。
     * 多个插件按优先级顺序尝试，第一个拿到结果的字段胜出。
     */
    suspend fun fill(
        context: Context,
        song: Song,
        needLyrics: Boolean,
        needCover: Boolean,
    ): Filled {
        if (!isAvailable() || (!needLyrics && !needCover)) return Filled()
        var lyrics: String? = null
        var cover: String? = null
        val notes = mutableListOf<String>()

        for (meta in PluginStore.usablePlugins()) {
            if (lyrics != null && cover != null) break
            val needL = needLyrics && lyrics == null
            val needC = needCover && cover == null
            if (!needL && !needC) break
            if (meta.sources.none { it !in meta.disabledPlatforms }) continue

            if (needL && "lyric" in meta.actions &&
                "${meta.id}|lyric" !in failedActions
            ) {
                val r = MusicFreeHost.getLyric(meta, song.title, song.artist, song.album)
                val lrc = r.text?.takeIf { it.isNotBlank() }
                if (lrc != null) {
                    lyrics = lrc
                    notes += "歌词(${meta.name})"
                } else if ("引擎繁忙" !in r.note) {
                    // 繁忙是本机排队挤占，不是插件不行，不永久标记
                    failedActions += "${meta.id}|lyric"
                }
            }
            if (needC && "search" in meta.actions &&
                "${meta.id}|pic" !in failedActions
            ) {
                val (hits, searchNote) = runCatching {
                    MusicFreeHost.searchWithNote(
                        meta, "${song.title} ${song.artist}".trim(),
                    )
                }.getOrDefault(emptyList<MusicFreeHost.Hit>() to "")
                val best = SongMatch.pickBest(
                    hits, song.title, song.artist, song.durationMs,
                    wantAlbum = song.album,
                    titleOf = { it.title }, artistOf = { it.artist },
                    durationOf = { it.durationMs }, albumOf = { it.album },
                )
                val url = best?.coverUrl?.takeIf { it.startsWith("http") }
                if (url != null) {
                    cover = url
                    notes += "封面(${meta.name})"
                } else if ("引擎繁忙" !in searchNote) {
                    failedActions += "${meta.id}|pic"
                }
            }
        }

        if (notes.isNotEmpty()) {
            AppLog.i(TAG, "兜底补全: ${song.title} -> ${notes.joinToString("、")}")
        }
        return Filled(lyrics, cover, notes.joinToString("、"))
    }
}
