package com.mucar.player.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 音频内嵌歌词读取。
 *
 * 为什么需要它：Android 13+ 只给了 READ_MEDIA_AUDIO，读取音频文件本身没问题，
 * 但同目录的 .lrc 需要「所有文件访问」权限。内嵌歌词跟着音频走，
 * 不需要任何额外权限，是「用户没放 lrc 也能看到歌词」的兜底。
 *
 * 支持：
 * - FLAC：VORBIS_COMMENT（type=4）里的 LYRICS / UNSYNCEDLYRICS
 * - MP3 ：ID3v2.3 / 2.4 的 USLT（非同步歌词）/ ULT / TXXX:LYRICS
 * - M4A/MP4：©lyr 原子
 *
 * 标签里如果本身是 LRC 文本，会按逐行时间轴解析；否则当纯文本歌词显示。
 */
object EmbeddedLyrics {

    /** 只读文件头部：ID3v2 / FLAC 注释 / MP4 moov 基本都在前几 MB 内 */
    private const val HEAD_BYTES = 6 * 1024 * 1024

    suspend fun load(context: Context, song: Song): Lyrics? = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(Uri.parse(song.uri))?.use { input ->
                val out = java.io.ByteArrayOutputStream(256 * 1024)
                val buf = ByteArray(64 * 1024)
                var total = 0
                while (total < HEAD_BYTES) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return@withContext null

        val found = runCatching { fromFlac(bytes) }.getOrNull()
            ?: runCatching { fromId3(bytes) }.getOrNull()
            ?: runCatching { fromMp4(bytes) }.getOrNull()
            ?: return@withContext null

        val (text, source) = found
        buildLyrics(text, source)
    }

    private fun buildLyrics(raw: String, source: String): Lyrics? {
        val text = raw.replace("\r\n", "\n").replace('\u0000', '\n').trim()
        if (text.isBlank()) return null

        val parsed = LrcParser.parse(text)
        if (parsed != null && parsed.isNotEmpty()) {
            return Lyrics(
                lines = parsed,
                synced = true,
                wordLevel = parsed.any { it.words.isNotEmpty() },
                source = source,
            )
        }
        // 纯文本歌词：按行显示，不跟随进度
        val lines = text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { LrcLine(0L, it) }
        if (lines.isEmpty()) return null
        return Lyrics(lines = lines, synced = false, source = "$source(未带时间轴)")
    }

    // ---------- FLAC ----------

    private fun fromFlac(b: ByteArray): Pair<String, String>? {
        if (b.size < 8) return null
        if (!(b[0] == 'f'.code.toByte() && b[1] == 'L'.code.toByte() &&
                b[2] == 'a'.code.toByte() && b[3] == 'C'.code.toByte())
        ) return null

        var pos = 4
        while (pos + 4 <= b.size) {
            val header = b[pos].toInt() and 0xFF
            val last = header and 0x80 != 0
            val type = header and 0x7F
            val len = ((b[pos + 1].toInt() and 0xFF) shl 16) or
                ((b[pos + 2].toInt() and 0xFF) shl 8) or
                (b[pos + 3].toInt() and 0xFF)
            pos += 4
            if (type == 4) {
                vorbisLyrics(b, pos, len)?.let { return it to "FLAC 内嵌歌词" }
            }
            pos += len
            if (last) break
        }
        return null
    }

    private fun vorbisLyrics(b: ByteArray, offset: Int, len: Int): String? {
        val end = minOf(offset + len, b.size)
        if (offset < 0 || offset >= end) return null
        var p = offset
        fun le32(): Int? {
            if (p + 4 > end) return null
            val v = (b[p].toInt() and 0xFF) or
                ((b[p + 1].toInt() and 0xFF) shl 8) or
                ((b[p + 2].toInt() and 0xFF) shl 16) or
                ((b[p + 3].toInt() and 0xFF) shl 24)
            p += 4
            return v
        }

        val vendorLen = le32() ?: return null
        if (vendorLen < 0 || p + vendorLen > end) return null
        p += vendorLen
        val count = le32() ?: return null
        if (count < 0 || count > 100_000) return null

        repeat(count) {
            val l = le32() ?: return null
            if (l < 0 || p + l > end) return null
            val entry = String(b, p, l, Charsets.UTF_8)
            p += l
            val eq = entry.indexOf('=')
            if (eq > 0) {
                val key = entry.substring(0, eq).uppercase()
                val value = entry.substring(eq + 1)
                if (value.isNotBlank() && (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "LYRIC")) {
                    return value
                }
            }
        }
        return null
    }

    // ---------- MP3 / ID3v2 ----------

    private fun fromId3(b: ByteArray): Pair<String, String>? {
        if (b.size < 10) return null
        if (!(b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte())) return null

        val major = b[3].toInt() and 0xFF
        val flags = b[5].toInt() and 0xFF
        val tagSize = syncSafe(b, 6)
        if (tagSize <= 0) return null

        var p = 10
        if (flags and 0x40 != 0) {
            // 扩展头
            val extSize = if (major >= 4) syncSafe(b, p) else be32(b, p)
            p += if (major >= 4) extSize.coerceAtLeast(0) else extSize + 4
        }

        val end = minOf(10 + tagSize, b.size)
        while (p + 10 <= end) {
            val id = String(b, p, 4, Charsets.ISO_8859_1)
            if (id[0] == '\u0000' || !id.all { it.isLetterOrDigit() }) break
            val frameSize = if (major >= 4) syncSafe(b, p + 4) else be32(b, p + 4)
            val body = p + 10
            if (frameSize <= 0 || body + frameSize > end) break

            if (id == "USLT" || id == "ULT") {
                decodeLyricFrame(b, body, frameSize)?.let { return it to "MP3 内嵌歌词" }
            } else if (id == "TXXX") {
                decodeTxxx(b, body, frameSize)?.let { return it to "MP3 内嵌歌词" }
            }
            p = body + frameSize
        }
        return null
    }

    /** USLT：encoding(1) + 语言(3) + 内容描述(以 0 结尾) + 歌词正文 */
    private fun decodeLyricFrame(b: ByteArray, off: Int, len: Int): String? {
        if (len < 5) return null
        val enc = b[off].toInt() and 0xFF
        var p = off + 4
        val end = off + len
        // 跳过内容描述
        if (enc == 1 || enc == 2) {
            while (p + 1 < end) {
                if (b[p] == 0.toByte() && b[p + 1] == 0.toByte()) { p += 2; break }
                p += 2
            }
        } else {
            while (p < end && b[p] != 0.toByte()) p++
            p++
        }
        if (p >= end) return null
        return decodeWithEncoding(b, p, end - p, enc)
    }

    /** TXXX：encoding(1) + 描述 + 值，描述为 LYRICS 时取后面的值 */
    private fun decodeTxxx(b: ByteArray, off: Int, len: Int): String? {
        if (len < 3) return null
        val enc = b[off].toInt() and 0xFF
        val end = off + len
        var p = off + 1
        val descStart = p
        if (enc == 1 || enc == 2) {
            while (p + 1 < end) {
                if (b[p] == 0.toByte() && b[p + 1] == 0.toByte()) break
                p += 2
            }
            val desc = decodeWithEncoding(b, descStart, p - descStart, enc)?.trim() ?: return null
            p += 2
            if (!desc.equals("LYRICS", true) && !desc.equals("LYRIC", true)) return null
            return decodeWithEncoding(b, p, end - p, enc)
        } else {
            while (p < end && b[p] != 0.toByte()) p++
            val desc = decodeWithEncoding(b, descStart, p - descStart, enc)?.trim() ?: return null
            p++
            if (!desc.equals("LYRICS", true) && !desc.equals("LYRIC", true)) return null
            return decodeWithEncoding(b, p, end - p, enc)
        }
    }

    private fun decodeWithEncoding(b: ByteArray, off: Int, len: Int, enc: Int): String? {
        if (len <= 0) return null
        val slice = b.copyOfRange(off, minOf(off + len, b.size))
        return runCatching {
            when (enc) {
                1 -> String(slice, Charsets.UTF_16)
                2 -> String(slice, Charsets.UTF_16BE)
                3 -> String(slice, Charsets.UTF_8)
                else -> LyricsProvider.decodeText(slice)
            }.trim('\u0000', '\uFEFF', '\n', ' ')
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    // ---------- M4A / MP4 ----------

    private fun fromMp4(b: ByteArray): Pair<String, String>? {
        val tag = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())
        var i = 4
        while (i + 20 < b.size) {
            if (b[i] == tag[0] && b[i + 1] == tag[1] && b[i + 2] == tag[2] && b[i + 3] == tag[3]) {
                // 子原子 data 在 ©lyr 之后
                if (String(b, i + 8, 4, Charsets.ISO_8859_1) == "data") {
                    val childSize = be32(b, i + 4)
                    val payloadLen = childSize - 16
                    val start = i + 20
                    if (payloadLen in 1..(b.size - start)) {
                        val text = LyricsProvider.decodeText(b.copyOfRange(start, start + payloadLen))
                        if (text.isNotBlank()) return text to "M4A 内嵌歌词"
                    }
                }
            }
            i++
        }
        return null
    }

    // ---------- 工具 ----------

    private fun syncSafe(b: ByteArray, off: Int): Int {
        if (off + 4 > b.size) return 0
        return ((b[off].toInt() and 0x7F) shl 21) or
            ((b[off + 1].toInt() and 0x7F) shl 14) or
            ((b[off + 2].toInt() and 0x7F) shl 7) or
            (b[off + 3].toInt() and 0x7F)
    }

    private fun be32(b: ByteArray, off: Int): Int {
        if (off + 4 > b.size) return 0
        return ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)
    }
}
