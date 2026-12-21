package com.mucar.player.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * 歌词数据模型。
 * words 非空表示这一行带逐字时间轴（A2 增强 LRC：<mm:ss.xx>字），
 * 可做卡拉OK式逐字填色；为空则只有行级时间。
 */
data class LyricWord(val text: String, val startMs: Long, val endMs: Long)

data class LrcLine(
    val timeMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    /**
     * 译文（原文下方的第二行小字）。
     * 两个来源：本地双语 LRC（同时间戳两行 / `[lang:xx]` 标记），
     * 或联网拿到的一份独立带时间戳的译文 LRC 贴回来的。
     */
    val translation: String? = null,
)

data class Lyrics(
    val lines: List<LrcLine>,
    val synced: Boolean,
    val wordLevel: Boolean = false,
    /** 来源说明，UI 上显示「歌词来自 xxx」 */
    val source: String = "",
    /** 译文来源说明（如「网易云」/「本地双语 LRC」），自检用 */
    val translationSource: String? = null,
) {
    val hasTranslation: Boolean get() = lines.any { !it.translation.isNullOrBlank() }
}

/**
 * LRC 解析：
 * - 行级：[mm:ss.xx]歌词，支持一行多个时间戳
 * - 逐字：A2 扩展，[00:12.00]<00:12.00>你<00:12.50>好<00:13.00>
 * - 全局偏移：[offset:+500]，正值表示歌词整体提前 500ms（LRC 规范）
 * - 双语：同一时间戳连着两行（第二行是译文），或 `[lang:zh]` 标记的译文行
 *   （Booming Music / Nora 等播放器通行的本地双语写法）
 */
object LrcParser {

    private val lineTagRegex = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]")
    private val wordTagRegex = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>")
    private val offsetTagRegex = Regex("\\[offset:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
    private val langTagRegex = Regex("\\[lang:\\s*([\\w-]+)\\s*]", RegexOption.IGNORE_CASE)
    /** 制作信息行（网易云 LRC 开头常见），不参与双语合并，否则「作词/作曲」会互相当译文 */
    private val creditTagRegex = Regex(
        """^\s*(作词|作曲|编曲|制作人|监制|演唱|词|曲|Lyricist|Composer|Arranger)\s*[:：]""",
        RegexOption.IGNORE_CASE,
    )
    /**
     * 歌词净化：去掉水印行 / 纯时间戳行 / 滚动字幕噪声。
     * 这些行没有演唱意义，出现在锁屏会明显违和，故整行剔除。
     */
    private val watermarkRegex = Regex(
        """^.*(QQ音乐|酷狗音乐|酷我音乐|网易云音乐|酷我|版权归|www\.|http://|https://|t\.qq|music\.qq).*$""",
        RegexOption.IGNORE_CASE,
    )
    /**
     * 滚动字幕噪声判断：整行只含标点 / 符号 / 空白（如 ↑↑↑、···、----），
     * 没有字母、数字、汉字、日韩假名，才视为噪声剔除。
     * 用逐字符判断而非正则，避免误删纯韩文 / 日文等非 CJK 歌词行。
     */
    private fun isNoiseLine(t: String): Boolean {
        if (t.isBlank()) return false
        return t.all { ch ->
            !(ch.isLetterOrDigit() || ch.code > 0x3000)
        }
    }

    private fun tagToMs(m: MatchResult): Long {
        val minutes = m.groupValues[1].toLong()
        val seconds = m.groupValues[2].toLong()
        val frac = m.groupValues[3]
        val ms = when (frac.length) {
            0 -> 0L
            1 -> frac.toLong() * 100L
            2 -> frac.toLong() * 10L
            else -> frac.take(3).toLong()
        }
        return minutes * 60000L + seconds * 1000L + ms
    }

    fun parse(raw: String): List<LrcLine>? {
        data class RawLine(
            val timeMs: Long,
            val text: String,
            val words: List<LyricWord>,
            val isTranslation: Boolean = false,
            val translation: String? = null,
        )

        // 文件级 offset（很多中文 LRC 靠它整体对齐，之前被忽略会导致整体错位）
        val globalOffset = offsetTagRegex.find(raw)
            ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L

        val out = ArrayList<RawLine>()
        var sawLineTag = false

        raw.lineSequence().forEach { src ->
            val lineMatches = lineTagRegex.findAll(src).toList()
            if (lineMatches.isEmpty()) return@forEach
            sawLineTag = true
            val tagged = lineTagRegex.replace(src, "")
            // `[lang:xx]` 是译文行的显式标记（Nora / StarryPlayer 生态的写法）
            val langMatch = langTagRegex.find(tagged)
            val body = if (langMatch != null) langTagRegex.replace(tagged, "") else tagged
            val wm = wordTagRegex.findAll(body).toList()
            val plainText = wordTagRegex.replace(body, "").trim()
            if (plainText.isEmpty() && wm.isEmpty()) return@forEach

            val words = ArrayList<LyricWord>()
            if (wm.isNotEmpty()) {
                for (i in wm.indices) {
                    val start = tagToMs(wm[i])
                    val segStartIdx = wm[i].range.last + 1
                    val segEndIdx = if (i + 1 < wm.size) wm[i + 1].range.first else body.length
                    val text = if (segEndIdx > segStartIdx) body.substring(segStartIdx, segEndIdx) else ""
                    val cleaned = text.trim()
                    if (cleaned.isEmpty()) continue
                    val end = if (i + 1 < wm.size) tagToMs(wm[i + 1]) else start + 8000L
                    words += LyricWord(cleaned, start, end)
                }
            }

            val text = if (words.isEmpty()) plainText else words.joinToString("") { it.text }
            // 歌词净化：水印行 / 纯符号滚动字幕 / 只含链接的行整行剔除
            val cleanedText = text.takeIf { t ->
                t.isNotBlank() && !watermarkRegex.containsMatchIn(t) && !isNoiseLine(t)
            }
            if (cleanedText != null) {
                for (m in lineMatches) {
                    out += RawLine(tagToMs(m), cleanedText, words, langMatch != null)
                }
            }
        }

        if (!sawLineTag || out.isEmpty()) return null
        // [offset:] 正值 = 整体提前：时间戳减去 offset
        val shift = globalOffset
        val sorted = out.map { it.copy(timeMs = (it.timeMs - shift).coerceAtLeast(0L)) }
            .sortedBy { it.timeMs }

        // 本地双语 LRC：同一时间戳（±30ms）的第二行，或带 [lang:xx] 的那行，当作上一行的译文。
        // 逐字歌词行不参与合并，避免把 A2 增强时间轴拆坏。
        val merged = ArrayList<RawLine>(sorted.size)
        for (line in sorted) {
            val prev = merged.lastOrNull()
            val near = prev != null && kotlin.math.abs(line.timeMs - prev.timeMs) <= 30L
            val canMerge = prev != null && !prev.isTranslation && prev.translation == null &&
                prev.words.isEmpty() && line.words.isEmpty() &&
                (line.isTranslation || near) && line.text.isNotBlank() && line.text != prev.text &&
                !creditTagRegex.containsMatchIn(prev.text) &&
                !creditTagRegex.containsMatchIn(line.text)
            if (canMerge) {
                merged[merged.lastIndex] = prev.copy(translation = line.text)
            } else {
                merged += line
            }
        }

        // 最后一个逐字的结束时间：用下一行起点封顶，避免拖尾
        return merged.mapIndexed { i, line ->
            if (line.words.isEmpty()) {
                LrcLine(line.timeMs, line.text, translation = line.translation)
            } else {
                val nextStart = merged.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 10000L)
                val ws = line.words.map { w ->
                    val shiftedStart = (w.startMs - shift).coerceAtLeast(0L)
                    val shiftedEnd = (w.endMs - shift).coerceAtLeast(shiftedStart + 1)
                    val cap = minOf(shiftedEnd, nextStart)
                    LyricWord(w.text, shiftedStart, cap)
                }
                LrcLine(line.timeMs, line.text, ws, line.translation)
            }
        }
    }
}

/**
 * 歌词来源（按优先级）：
 * 1. 音频同目录下与歌名同名的 .lrc —— 直接读文件（需要「所有文件访问」权限）
 * 2. 同一份 .lrc 走 MediaStore.Files 打开（部分机型/目录可行，不需要额外权限）
 * 3. 音频内嵌歌词标签（MP3 的 USLT、FLAC 的 LYRICS 注释、M4A 的 ©lyr）
 *
 * Android 13+ 只给了 READ_MEDIA_AUDIO，直接 File 读写同目录 .lrc 会被安全策略拦掉，
 * 这是之前「放了歌词却不显示」的根因。
 */
object LyricsProvider {

    private const val MAX_TEXT_BYTES = 4 * 1024 * 1024

    suspend fun load(context: Context, song: Song): Lyrics? = withContext(Dispatchers.IO) {
        // 1 + 2：同名 .lrc
        runCatching { fromLrcFile(context, song) }.getOrNull()?.let { return@withContext it }
        // 3：内嵌标签
        runCatching { EmbeddedLyrics.load(context, song) }.getOrNull()?.let { return@withContext it }
        // 4：在线（QQ音乐 / 网易云）。只在前三级都落空时才发请求，且结果会缓存，第二次直接命中
        if (runCatching { Prefs.onlineEnabled && Prefs.onlineAutoLyrics }.getOrDefault(false)) {
            runCatching { fromOnline(context, song) }.getOrNull()?.let { return@withContext it }
        }
        null
    }

    /**
     * 只走前三级本地来源，完全不联网。
     *
     * 3.2.0 起 MainViewModel 用它把「读本地歌词」与「一次在线补全」拆开：
     * 以前歌词和封面各调一次 OnlineStore.lookup，两个国内源会被重复搜索；
     * 现在先读本地，再按缺口发一次 lookup，歌词/封面/详情/命中曲目 id 一起拿回来。
     */
    suspend fun loadLocal(context: Context, song: Song): Lyrics? = withContext(Dispatchers.IO) {
        runCatching { fromLrcFile(context, song) }.getOrNull()?.let { return@withContext it }
        runCatching { EmbeddedLyrics.load(context, song) }.getOrNull()?.let { return@withContext it }
        null
    }

    /**
     * 在线歌词。先看缓存（已经查过的歌断网也能用），没有再查 QQ音乐 / 网易云。
     * 命中后写进 OnlineStore 的缓存，下次直接从第 1 步走本地。
     */
    private suspend fun fromOnline(context: Context, song: Song): Lyrics? {
        val cachedLrc = com.mucar.player.data.online.OnlineStore.cached(context, song.id)
            ?.lyricsLrc?.takeIf { it.isNotBlank() }
        val lrc = cachedLrc ?: run {
            val r = com.mucar.player.data.online.OnlineStore.lookup(
                context = context,
                song = song,
                wantLyrics = true,
                wantCover = false,
                wantMeta = false,
            )
            r.lyricsLrc?.takeIf { it.isNotBlank() } ?: return null
        }
        val (lines, synced) = com.mucar.player.data.online.OnlineStore.toLyricLines(lrc)
        if (lines.isEmpty()) return null
        return Lyrics(lines = lines, synced = synced, source = "网络 · QQ音乐/网易云")
    }

    private fun fromLrcFile(context: Context, song: Song): Lyrics? {
        if (song.path.isBlank()) return null
        val base = song.path.substringBeforeLast('/').let { dir ->
            val name = song.path.substringAfterLast('/').substringBeforeLast('.')
            "$dir/$name"
        }
        val names = buildList {
            add("${song.path.substringBeforeLast('.')}.lrc")
            add("$base.LRC")
            add("$base.lrc")
            add("${song.path.substringBeforeLast('/')}/${song.title}.lrc")
        }.distinct()

        // 1）直接读文件（有 MANAGE_EXTERNAL_STORAGE 时最可靠）
        for (path in names) {
            val text = runCatching {
                val f = File(path)
                if (f.isFile && f.length() in 1..MAX_TEXT_BYTES.toLong()) {
                    decodeText(f.readBytes())
                } else null
            }.getOrNull()
            if (!text.isNullOrBlank()) parseOrNull(text, "同目录歌词文件")?.let { return it }
        }

        // 2）MediaStore.Files：按文件名查，拿到 FD 再读
        val wantNames = names.mapNotNull { it.substringAfterLast('/').lowercase().ifBlank { null } }
            .distinct()
        for (name in wantNames) {
            val text = runCatching { readViaMediaStore(context, name) }.getOrNull()
            if (!text.isNullOrBlank()) parseOrNull(text, "系统媒体库歌词")?.let { return it }
        }
        return null
    }

    private fun readViaMediaStore(context: Context, displayName: String): String? {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(MediaStore.Files.FileColumns._ID)
        val selection = "${MediaStore.Files.FileColumns.DISPLAY_NAME} = ?"
        context.contentResolver.query(collection, projection, selection, arrayOf(displayName), null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    val id = c.getLong(0)
                    val uri: Uri = ContentUris.withAppendedId(collection, id)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(MAX_TEXT_BYTES)
                        var read = 0
                        while (read < buf.size) {
                            val n = input.read(buf, read, buf.size - read)
                            if (n <= 0) break
                            read += n
                        }
                        return decodeText(buf.copyOf(read))
                    }
                }
            }
        return null
    }

    private fun parseOrNull(text: String, source: String): Lyrics? {
        val parsed = LrcParser.parse(text) ?: return null
        return Lyrics(
            lines = parsed,
            synced = true,
            wordLevel = parsed.any { it.words.isNotEmpty() },
            source = source,
        )
    }

    /** LRC 文本编码：UTF-8（含 BOM）→ GB18030（中文老文件常见）→ Latin-1 兜底 */
    fun decodeText(bytes: ByteArray): String {
        var b = bytes
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) {
            b = b.copyOfRange(3, b.size)
        }
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b))
                .toString()
        }.getOrNull()
        if (utf8 != null) return utf8
        return runCatching { String(b, charset("GB18030")) }
            .getOrElse { String(b, Charsets.ISO_8859_1) }
    }
}
