package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.LrcLine
import com.mucar.player.data.LrcParser
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min

/**
 * 翻译歌词：缓存 + 网易云 tlyric + 时间戳对齐。
 *
 * ## 为什么译文是独立时间轴
 *
 * StarryPlayer 插件契约返回 `{ format, body, translation?, romanization? }`，
 * Booming Music 支持「LRC/TTML 双语」，Halcyon / NeriPlayer / YumaPlayer 都是
 * 「原文 + 译文（+ 音译）」三轨、译文作为原文下方第二行。也就是说：译文不是把两语
 * 塞进同一行，而是另一份**带时间戳的 LRC**，靠时间戳贴回原文。
 *
 * ## 三条防错译约束
 *
 * 1. **对齐率门槛**：时间戳命中不到 40% 就整份丢弃。本地 .lrc 与网易云版本不同时
 *    宁可不显示，也不能把第 3 句的译文贴到第 8 句下面。
 * 2. **纯中文歌词不联网**：日文假名 / 韩文 / 拉丁字母占比低于 8% 视为无需翻译，
 *    省一次请求，也避免中文歌反复写「无译文」的负缓存。
 * 3. **负缓存 6 小时**：查不到不反复打接口；手动「重新匹配」可强制忽略。
 */
object TranslationStore {

    private const val PREFS = "mucar_translation_verified_v2"
    private const val NEGATIVE_TTL_MS = 6 * 60 * 60 * 1000L
    /** 时间戳对齐容差：允许不同版本 LRC 有几百毫秒的记谱差 */
    private const val ALIGN_TOLERANCE_MS = 260L
    private const val MIN_ALIGN_RATIO = 0.40f

    private val gate = Mutex()

    data class Cached(
        val lrc: String?,
        val note: String,
        val checkedAt: Long,
        val ncmId: Long,
        val source: String,
    )

    data class Outcome(
        val lrc: String? = null,
        val note: String = "",
        val lineCount: Int = 0,
        val fromNetwork: Boolean = false,
        val source: String = "",
    )

    fun cached(context: Context, songId: Long): Cached? {
        val raw = sp(context).getString("t$songId", null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            Cached(
                lrc = o.optString("lrc", "").takeIf { it.isNotBlank() },
                note = o.optString("note", ""),
                checkedAt = o.optLong("ts", 0L),
                ncmId = o.optLong("ncm", 0L),
                source = o.optString("source", "网易云"),
            )
        }.getOrNull()
    }

    /** 译文缓存总字节（缓存管理统计用）。 */
    fun cacheBytes(context: Context): Long =
        sp(context).all.values.sumOf { (it as? String)?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L }

    fun clearCache(context: Context) {
        runCatching { sp(context).edit().clear().apply() }
    }

    fun invalidate(context: Context, songId: Long) {
        runCatching { sp(context).edit().remove("t$songId").apply() }
    }

    /**
     * 取这首歌的翻译 LRC。缓存优先；[force] 用于播放页「匹配」按钮的手动重查。
     * 整个查询串行化（[gate]），并发进来时第二个会先重新读缓存，不会重复发请求。
     */
    suspend fun fetch(
        context: Context,
        song: Song,
        queryTitle: String? = null,
        queryArtist: String? = null,
        force: Boolean = false,
    ): Outcome = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled) return@withContext Outcome(note = "在线补全已关闭")
        if (!Prefs.onlineTranslation) return@withContext Outcome(note = "译文补全已关闭")

        return@withContext gate.withLock {
            if (!force) {
                val old = cached(context, song.id)
                if (old != null) {
                    if (!old.lrc.isNullOrBlank()) {
                        return@withLock Outcome(old.lrc, "本地缓存", count(old.lrc), source = old.source)
                    }
                    if (System.currentTimeMillis() - old.checkedAt < NEGATIVE_TTL_MS) {
                        return@withLock Outcome(note = old.note.ifBlank { "近期已查过，暂无译文" })
                    }
                }
            }

            val hit = NeteaseStore.search(song, queryTitle, queryArtist).hit
            val netease = hit?.let { NeteaseStore.lyric(it.id)?.translation }
                ?.takeIf { count(it) > 0 }
            val qq = if (netease == null) {
                QqStore.search(song, queryTitle, queryArtist).hit?.let { qh ->
                    QqStore.lyric(qh.id, qh.mid)?.translation
                }?.takeIf { count(it) > 0 }
            } else null
            val t = netease ?: qq
                ?: return@withLock negative(context, song.id, "网易云与 QQ 都没有这首歌的翻译歌词")
            val source = if (netease != null) "网易云" else "QQ音乐"
            val n = count(t)
            val note = "翻译歌词 $n 行($source)"
            save(context, song.id, t, note, hit?.id ?: 0L, source)
            Outcome(t, note, n, true, source)
        }
    }

    /**
     * 把独立译文 LRC 贴回主歌词。返回「新行列表 + 命中行数」；命中率太低时返回原列表 + 0。
     */
    fun attach(lines: List<LrcLine>, translationLrc: String): Pair<List<LrcLine>, Int> {
        val t = LrcParser.parse(translationLrc)
            ?.filter { it.text.isNotBlank() }
            ?: return lines to 0
        if (t.isEmpty() || lines.isEmpty()) return lines to 0

        // 每句译文只能用一次：否则 260ms 容差会把同一行译文贴到相邻两句原文上
        val used = BooleanArray(t.size)
        var hits = 0
        val out = lines.map { line ->
            var pick = -1
            for (i in t.indices) {
                if (!used[i] && t[i].timeMs == line.timeMs) { pick = i; break }
            }
            if (pick < 0) {
                var bestDiff = ALIGN_TOLERANCE_MS
                for (i in t.indices) {
                    if (used[i]) continue
                    val diff = abs(t[i].timeMs - line.timeMs)
                    if (diff <= bestDiff) { bestDiff = diff; pick = i }
                }
            }
            val text = if (pick >= 0) {
                t[pick].text.takeIf { it.isNotBlank() && it != line.text }
            } else null
            if (text == null || !line.translation.isNullOrBlank()) line else {
                used[pick] = true
                hits++
                line.copy(translation = text)
            }
        }
        val ratio = hits.toFloat() / min(lines.size, t.size).coerceAtLeast(1)
        return if (ratio < MIN_ALIGN_RATIO) lines to 0 else out to hits
    }

    /** 纯中文歌词不用联网找译文；日文/韩文/英文等才需要 */
    fun needsTranslation(lines: List<LrcLine>): Boolean {
        val sample = lines.take(40).joinToString("") { it.text }
        if (sample.isBlank()) return false
        var foreign = 0
        for (c in sample) {
            val kana = c in '\u3040'..'\u30ff' || c in '\u31f0'..'\u31ff'
            val hangul = c in '\uac00'..'\ud7af'
            val latin = c in 'A'..'Z' || c in 'a'..'z'
            if (kana || hangul || latin) foreign++
        }
        return foreign.toFloat() / sample.length >= 0.08f
    }

    private fun count(lrc: String): Int =
        LrcParser.parse(lrc)?.count { it.text.isNotBlank() } ?: 0

    private fun negative(context: Context, songId: Long, note: String): Outcome {
        save(context, songId, null, note, 0L)
        return Outcome(note = note, fromNetwork = true)
    }

    private fun save(context: Context, songId: Long, lrc: String?, note: String, ncmId: Long, source: String = "") {
        runCatching {
            val o = JSONObject().apply {
                put("lrc", lrc)
                put("note", note)
                put("ts", System.currentTimeMillis())
                put("ncm", ncmId)
                put("source", source)
            }
            sp(context).edit().putString("t$songId", o.toString()).apply()
        }
    }

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
