package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song

/**
 * 3.4.15：把 JS 音源作为「最后兜底」接入补全流程。
 *
 * 触发条件：
 *  1) 用户在设置里开启 JS 音源
 *  2) 至少导入一个启用的脚本
 *  3) 内置四平台没补齐对应字段（歌词 / 封面）
 *
 * 设计原则：JS 音源永远不阻塞主流程。任何异常/超时都返回 null，
 * 由调用方保持原状；不做播放地址（musicUrl），只补歌词与封面。
 */
object JsSourceFiller {

    private const val TAG = "JS音源"

    /** 本次运行内已失败的 脚本id|action，不再重试（避免 lyric(local) 刷屏）。 */
    private val failedActions =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    data class Filled(
        val lyricsLrc: String? = null,
        val coverUrl: String? = null,
        val note: String = "",
    )

    /** 是否有可用的 JS 音源 */
    fun isAvailable(): Boolean {
        if (!Prefs.jsSourceEnabled) return false
        return JsSourceHost.all().any { it.enabled && it.content.isNotBlank() }
    }

    /**
     * 兜底补全。needLyrics / needCover 由调用方按当前缺口传入。
     * 多个脚本按顺序尝试，第一个拿到结果的字段胜出。
     */
    suspend fun fill(
        context: Context,
        song: Song,
        needLyrics: Boolean,
        needCover: Boolean,
    ): Filled {
        if (!isAvailable() || (!needLyrics && !needCover)) return Filled()
        val scripts = JsSourceHost.all().filter { it.enabled && it.content.isNotBlank() }
        var lyrics: String? = null
        var cover: String? = null
        val notes = mutableListOf<String>()

        for (meta in scripts) {
            if (lyrics != null && cover != null) break
            val needL = needLyrics && lyrics == null
            val needC = needCover && cover == null
            if (!needL && !needC) break

            // MusicFree 插件 getLyric 进补全（自搜匹配，失败本轮不再重试）
            if (needL && meta.protocol == MusicFreeHost.PROTOCOL &&
                "lyric" in meta.actions &&
                "${meta.id}|lyric" !in failedActions &&
                meta.sources.any { it !in meta.disabledPlatforms }
            ) {
                val r = MusicFreeHost.getLyric(meta, song.title, song.artist, song.album)
                val lrc = r.text?.takeIf { it.isNotBlank() }
                if (lrc != null) {
                    lyrics = lrc
                    notes += "歌词(${meta.name})"
                } else {
                    failedActions += "${meta.id}|lyric"
                }
                continue
            }
            if (meta.protocol == MusicFreeHost.PROTOCOL) continue
            // 1.4.15：官方协议 lyric/pic 只对 local 伪源可用，只调同时
            // 声明了 local 源与对应 action 的脚本；失败过的不再重试。
            if (needL && FillEligibility.eligible(
                    meta.sources, meta.actions, "lyric",
                    alreadyFailed = "${meta.id}|lyric" in failedActions,
                )
            ) {
                val r = JsSourceHost.fetch(
                    meta.content, "lyric", song.title, song.artist, song.album,
                )
                val lrc = r.text?.takeIf { it.isNotBlank() }
                if (lrc != null) {
                    lyrics = lrc
                    notes += "歌词(${meta.name})"
                } else {
                    failedActions += "${meta.id}|lyric"
                }
            }
            if (needC && FillEligibility.eligible(
                    meta.sources, meta.actions, "pic",
                    alreadyFailed = "${meta.id}|pic" in failedActions,
                )
            ) {
                val r = JsSourceHost.fetch(
                    meta.content, "pic", song.title, song.artist, song.album,
                )
                val url = r.text?.takeIf {
                    it.startsWith("http://", true) || it.startsWith("https://", true)
                }
                if (url != null) {
                    cover = url
                    notes += "封面(${meta.name})"
                } else {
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
