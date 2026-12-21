package com.mucar.player.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

/**
 * 音频文件内嵌歌词读取（歌词来源第一优先级：内嵌 > 同名 .lrc > 在线补全）。
 *
 * 支持：
 * - MP3/WAV 等 ID3v2.2/2.3/2.4：SYLT（同步歌词）优先，其次 USLT/ULT、TXXX:LYRICS
 * - FLAC：Vorbis Comment 的 SYNCEDLYRICS / LYRICS / UNSYNCEDLYRICS
 * - Ogg Vorbis / Opus：注释头同上字段
 * - M4A/MP4：©lyr 原子
 * - APEv2：Lyrics 字段（文件头或尾部标签）
 *
 * 标签里如果本身是 LRC 文本，会按逐行/逐字时间轴解析；否则当纯文本歌词显示。
 * 只读文件头（+必要时文件尾 APE 标签），不整文件载入。
 */
object EmbeddedLyrics {

    private const val HEAD_BYTES = 6 * 1024 * 1024
    private const val TAIL_BYTES = 1024 * 1024

    private data class Candidate(
        val text: String? = null,
        val syncedLines: List<LrcLine>? = null,
        val source: String,
        /** 同步歌词优先于纯文本；同级按发现顺序 */
        val rank: Int,
    )

    suspend fun load(context: Context, song: Song): Lyrics? = withContext(Dispatchers.IO) {
        if (song.uri.startsWith("mumusic-online://") || song.uri.startsWith("http")) {
            return@withContext null
        }
        val head = runCatching {
            context.contentResolver.openInputStream(Uri.parse(song.uri))?.use { input ->
                val out = java.io.ByteArrayOutputStream(256 * 1024)
                val buf = ByteArray(64 * 1024)
                var total = 0
                while (total < HEAD_BYTES) {
                    val n = input.read(buf, 0, minOf(buf.size, HEAD_BYTES - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            }
        }.getOrNull()
        head?.let { parseBytes(it) }?.let { return@withContext it }

        // APEv2 标签常在文件尾；本地路径可直接 seek 读尾部
        val path = song.path.takeIf { it.isNotBlank() } ?: return@withContext null
        val tail = runCatching {
            val file = File(path)
            if (!file.isFile || file.length() <= HEAD_BYTES) return@runCatching null
            RandomAccessFile(file, "r").use { raf ->
                val len = minOf(TAIL_BYTES.toLong(), raf.length()).toInt()
                val bytes = ByteArray(len)
                raf.seek(raf.length() - len)
                raf.readFully(bytes)
                bytes
            }
        }.getOrNull() ?: return@withContext null
        parseBytes(tail)
    }

    /** 纯字节解析入口（单测与 load 共用）。 */
    internal fun parseBytes(bytes: ByteArray): Lyrics? {
        if (bytes.isEmpty()) return null
        val candidates = ArrayList<Candidate>()
        runCatching { fromFlac(bytes) }.getOrNull()?.let { candidates += it }
        runCatching { fromOgg(bytes) }.getOrNull()?.let { candidates += it }
        candidates += runCatching { fromId3(bytes) }.getOrDefault(emptyList())
        runCatching { fromMp4(bytes) }.getOrNull()?.let { candidates += it }
        runCatching { fromApe(bytes) }.getOrNull()?.let { candidates += it }
        val best = candidates.maxByOrNull { it.rank } ?: return null
        return buildLyrics(best)
    }

    private fun buildLyrics(candidate: Candidate): Lyrics? {
        candidate.syncedLines?.takeIf { it.isNotEmpty() }?.let { lines ->
            return Lyrics(
                lines = lines.sortedBy { it.timeMs },
                synced = true,
                wordLevel = lines.any { it.words.isNotEmpty() },
                source = candidate.source,
            )
        }
        val raw = candidate.text ?: return null
        val text = raw.replace("\r\n", "\n").replace('\u0000', '\n').trim()
        if (text.isBlank()) return null
        val parsed = LrcParser.parse(text)
        if (!parsed.isNullOrEmpty()) {
            return Lyrics(
                lines = parsed,
                synced = true,
                wordLevel = parsed.any { it.words.isNotEmpty() },
                source = candidate.source,
            )
        }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .map { LrcLine(0L, it) }
        if (lines.isEmpty()) return null
        return Lyrics(lines = lines, synced = false, source = "${candidate.source}(未带时间轴)")
    }

    private fun textCandidate(text: String?, source: String, syncedRank: Int = 20): Candidate? {
        val clean = text?.takeIf { it.isNotBlank() } ?: return null
        val rank = if (LrcParser.parse(clean) != null) syncedRank else 10
        return Candidate(text = clean, source = source, rank = rank)
    }

    // ---------- FLAC / Vorbis Comment ----------

    private fun fromFlac(b: ByteArray): Candidate? {
        if (b.size < 8 || !b.startsWithAscii(0, "fLaC")) return null
        var pos = 4
        while (pos + 4 <= b.size) {
            val header = b[pos].toInt() and 0xFF
            val last = header and 0x80 != 0
            val type = header and 0x7F
            val len = ((b[pos + 1].toInt() and 0xFF) shl 16) or
                ((b[pos + 2].toInt() and 0xFF) shl 8) or (b[pos + 3].toInt() and 0xFF)
            pos += 4
            if (type == 4) {
                vorbisCommentLyrics(b, pos, minOf(pos + len, b.size))
                    ?.let { return textCandidate(it, "FLAC 内嵌歌词") }
            }
            if (len < 0 || pos + len > b.size) break
            pos += len
            if (last) break
        }
        return null
    }

    /** Vorbis Comment 本体：vendor + 条目列表，取歌词字段（同步字段优先）。 */
    private fun vorbisCommentLyrics(b: ByteArray, offset: Int, end: Int): String? {
        if (offset < 0 || offset >= end || end > b.size) return null
        var p = offset
        fun le32(): Int? {
            if (p + 4 > end) return null
            val v = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or
                ((b[p + 2].toInt() and 0xFF) shl 16) or ((b[p + 3].toInt() and 0xFF) shl 24)
            p += 4
            return v
        }
        val vendorLen = le32() ?: return null
        if (vendorLen < 0 || p + vendorLen > end) return null
        p += vendorLen
        val count = le32() ?: return null
        if (count < 0 || count > 100_000) return null
        var synced: String? = null
        var plain: String? = null
        repeat(count) {
            val len = le32() ?: return synced ?: plain
            if (len < 0 || p + len > end) return synced ?: plain
            val entry = String(b, p, len, Charsets.UTF_8)
            p += len
            val eq = entry.indexOf('=')
            if (eq > 0) {
                val key = entry.substring(0, eq).uppercase()
                val value = entry.substring(eq + 1)
                if (value.isNotBlank()) {
                    when (key) {
                        "SYNCEDLYRICS", "SYNCED_LYRICS" -> if (synced == null) synced = value
                        "LYRICS", "UNSYNCEDLYRICS", "LYRIC" -> if (plain == null) plain = value
                    }
                }
            }
        }
        return synced ?: plain
    }

    // ---------- Ogg Vorbis / Opus ----------

    private fun fromOgg(b: ByteArray): Candidate? {
        if (b.size < 27 || !b.startsWithAscii(0, "OggS")) return null
        var pos = 0
        var packet = java.io.ByteArrayOutputStream()
        var packetsSeen = 0
        while (pos + 27 <= b.size && packetsSeen < 8) {
            if (!b.startsWithAscii(pos, "OggS")) break
            val segmentCount = b[pos + 26].toInt() and 0xFF
            val tableStart = pos + 27
            if (tableStart + segmentCount > b.size) break
            var dataPos = tableStart + segmentCount
            var pageDone = false
            for (i in 0 until segmentCount) {
                val segLen = b[tableStart + i].toInt() and 0xFF
                if (dataPos + segLen > b.size) return null
                packet.write(b, dataPos, segLen)
                dataPos += segLen
                if (segLen < 255) {
                    val bytes = packet.toByteArray()
                    packet = java.io.ByteArrayOutputStream()
                    packetsSeen++
                    parseOggCommentPacket(bytes)?.let { return it }
                    if (packetsSeen >= 8) { pageDone = true; break }
                }
            }
            if (pageDone) break
            pos = dataPos
        }
        return null
    }

    private fun parseOggCommentPacket(packet: ByteArray): Candidate? {
        return when {
            packet.size > 7 && packet[0] == 3.toByte() && packet.startsWithAscii(1, "vorbis") ->
                textCandidate(
                    vorbisCommentLyrics(packet, 7, packet.size),
                    "Ogg Vorbis 内嵌歌词",
                )
            packet.startsWithAscii(0, "OpusTags") ->
                textCandidate(
                    vorbisCommentLyrics(packet, 8, packet.size),
                    "Opus 内嵌歌词",
                )
            else -> null
        }
    }

    // ---------- ID3v2 (MP3 / WAV id3 chunk 等) ----------

    private fun fromId3(b: ByteArray): List<Candidate> {
        // ID3 可能不在文件头（WAV 的 id3 chunk 等），在头部范围内找 "ID3"
        var start = -1
        var i = 0
        while (i + 10 <= b.size) {
            if (b[i] == 'I'.code.toByte() && b[i + 1] == 'D'.code.toByte() &&
                b[i + 2] == '3'.code.toByte() && (b[i + 3].toInt() and 0xFF) in 2..4
            ) { start = i; break }
            i++
        }
        if (start < 0) return emptyList()
        val major = b[start + 3].toInt() and 0xFF
        val flags = b[start + 5].toInt() and 0xFF
        val tagSize = syncSafe(b, start + 6)
        if (tagSize <= 0) return emptyList()
        val tagEnd = minOf(start + 10 + tagSize, b.size)
        var body = b.copyOfRange(start + 10, tagEnd)
        if (flags and 0x80 != 0) body = deUnsynchronise(body)

        var p = 0
        if (flags and 0x40 != 0 && major >= 3) {
            val extSize = if (major >= 4) syncSafe(body, 0) else be32(body, 0)
            p += if (major >= 4) extSize.coerceAtLeast(0) else extSize + 4
        }
        val candidates = ArrayList<Candidate>()
        if (major == 2) {
            while (p + 6 <= body.size) {
                val id = String(body, p, 3, Charsets.ISO_8859_1)
                if (!id.all { it.isLetterOrDigit() }) break
                val frameSize = ((body[p + 3].toInt() and 0xFF) shl 16) or
                    ((body[p + 4].toInt() and 0xFF) shl 8) or (body[p + 5].toInt() and 0xFF)
                val frameBody = p + 6
                if (frameSize <= 0 || frameBody + frameSize > body.size) break
                collectId3Frame(id, body, frameBody, frameSize, candidates)
                p = frameBody + frameSize
            }
        } else {
            while (p + 10 <= body.size) {
                val id = String(body, p, 4, Charsets.ISO_8859_1)
                if (!id.all { it.isLetterOrDigit() }) break
                val frameSize = if (major >= 4) syncSafe(body, p + 4) else be32(body, p + 4)
                val frameBody = p + 10
                if (frameSize <= 0 || frameBody + frameSize > body.size) break
                collectId3Frame(id, body, frameBody, frameSize, candidates)
                p = frameBody + frameSize
            }
        }
        return candidates
    }

    private fun collectId3Frame(
        id: String, b: ByteArray, off: Int, len: Int, out: MutableList<Candidate>,
    ) {
        when (id) {
            "SYLT", "SLT" -> decodeSylt(b, off, len)?.takeIf { it.isNotEmpty() }?.let {
                out += Candidate(syncedLines = it, source = "MP3 内嵌同步歌词(SYLT)", rank = 30)
            }
            "USLT", "ULT" -> textCandidate(
                decodeLyricFrame(b, off, len), "MP3 内嵌歌词(USLT)",
            )?.let { out += it }
            "TXXX", "TXX" -> textCandidate(
                decodeTxxx(b, off, len), "MP3 内嵌歌词(TXXX)",
            )?.let { out += it }
        }
    }

    private fun deUnsynchronise(b: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            out.write(b[i].toInt())
            if (b[i] == 0xFF.toByte() && i + 1 < b.size && b[i + 1] == 0.toByte()) i++
            i++
        }
        return out.toByteArray()
    }

    /**
     * SYLT：encoding(1) + 语言(3) + 时间戳格式(1: 1=帧 2=毫秒) + 内容类型(1)
     * + 描述(0 结尾) + [文本(0 结尾) + 时间戳(4 字节大端)]*
     */
    private fun decodeSylt(b: ByteArray, off: Int, len: Int): List<LrcLine>? {
        if (len < 7) return null
        val enc = b[off].toInt() and 0xFF
        val timestampFormat = b[off + 4].toInt() and 0xFF
        if (timestampFormat != 2) return null // 帧格式无帧率信息，无法换算
        val end = off + len
        var p = skipTerminated(b, off + 6, end, enc) ?: return null
        val lines = ArrayList<LrcLine>()
        while (p < end) {
            val textEnd = findTerminator(b, p, end, enc) ?: break
            val text = decodeWithEncoding(b, p, textEnd - p, enc)?.trim()
            p = textEnd + terminatorSize(enc)
            if (p + 4 > end) break
            val timeMs = be32(b, p).toLong() and 0xFFFFFFFFL
            p += 4
            if (!text.isNullOrBlank()) {
                text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    .forEach { lines += LrcLine(timeMs, it) }
            }
        }
        return lines.takeIf { it.isNotEmpty() }
    }

    /** USLT：encoding(1) + 语言(3) + 内容描述(0 结尾) + 歌词正文 */
    private fun decodeLyricFrame(b: ByteArray, off: Int, len: Int): String? {
        if (len < 5) return null
        val enc = b[off].toInt() and 0xFF
        val end = off + len
        val p = skipTerminated(b, off + 4, end, enc) ?: return null
        if (p >= end) return null
        return decodeWithEncoding(b, p, end - p, enc)
    }

    /** TXXX：encoding(1) + 描述 + 值，描述为 LYRICS 时取后面的值 */
    private fun decodeTxxx(b: ByteArray, off: Int, len: Int): String? {
        if (len < 3) return null
        val enc = b[off].toInt() and 0xFF
        val end = off + len
        val descEnd = findTerminator(b, off + 1, end, enc) ?: return null
        val desc = decodeWithEncoding(b, off + 1, descEnd - (off + 1), enc)?.trim() ?: return null
        if (!desc.equals("LYRICS", true) && !desc.equals("LYRIC", true) &&
            !desc.equals("UNSYNCEDLYRICS", true) && !desc.equals("SYNCEDLYRICS", true)
        ) return null
        val p = descEnd + terminatorSize(enc)
        if (p >= end) return null
        return decodeWithEncoding(b, p, end - p, enc)
    }

    private fun terminatorSize(enc: Int): Int = if (enc == 1 || enc == 2) 2 else 1

    private fun findTerminator(b: ByteArray, start: Int, end: Int, enc: Int): Int? {
        var p = start
        if (enc == 1 || enc == 2) {
            while (p + 1 < end) {
                if (b[p] == 0.toByte() && b[p + 1] == 0.toByte()) return p
                p += 2
            }
            return null
        }
        while (p < end && b[p] != 0.toByte()) p++
        return if (p < end) p else null
    }

    private fun skipTerminated(b: ByteArray, start: Int, end: Int, enc: Int): Int? {
        val term = findTerminator(b, start, end, enc) ?: return null
        return term + terminatorSize(enc)
    }

    private fun decodeWithEncoding(b: ByteArray, off: Int, len: Int, enc: Int): String? {
        if (len <= 0 || off < 0 || off >= b.size) return null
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

    private fun fromMp4(b: ByteArray): Candidate? {
        val tag = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())
        var i = 4
        while (i + 20 < b.size) {
            if (b[i] == tag[0] && b[i + 1] == tag[1] && b[i + 2] == tag[2] && b[i + 3] == tag[3]) {
                if (String(b, i + 8, 4, Charsets.ISO_8859_1) == "data") {
                    val childSize = be32(b, i + 4)
                    val payloadLen = childSize - 16
                    val start = i + 20
                    if (payloadLen in 1..(b.size - start)) {
                        val text = LyricsProvider.decodeText(b.copyOfRange(start, start + payloadLen))
                        textCandidate(text, "M4A 内嵌歌词")?.let { return it }
                    }
                }
            }
            i++
        }
        return null
    }

    // ---------- APEv2 ----------

    private fun fromApe(b: ByteArray): Candidate? {
        var header = -1
        var i = 0
        while (i + 32 <= b.size) {
            if (b.startsWithAscii(i, "APETAGEX")) { header = i; break }
            i++
        }
        if (header < 0) return null
        fun le32At(off: Int): Int =
            (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)
        val tagSize = le32At(header + 12)
        val itemCount = le32At(header + 16)
        if (tagSize <= 0 || itemCount < 0 || itemCount > 10_000) return null
        // 头标签：条目在 32 字节头之后；尾标签：条目在头之前 tagSize-32 字节
        val flags = le32At(header + 20)
        val isHeader = flags and (1 shl 29) != 0
        var p = if (isHeader) header + 32 else header - (tagSize - 32)
        val end = if (isHeader) minOf(header + tagSize, b.size) else header
        if (p < 0) return null
        repeat(itemCount) {
            if (p + 8 > end) return null
            val valueSize = le32At(p)
            p += 8
            val keyEnd = findTerminator(b, p, end, 3) ?: return null
            val key = String(b, p, keyEnd - p, Charsets.UTF_8)
            p = keyEnd + 1
            if (valueSize < 0 || p + valueSize > end) return null
            if (key.equals("Lyrics", true) || key.equals("UnsyncedLyrics", true) ||
                key.equals("SyncedLyrics", true)
            ) {
                val text = LyricsProvider.decodeText(b.copyOfRange(p, p + valueSize))
                textCandidate(text, "APE 内嵌歌词")?.let { return it }
            }
            p += valueSize
        }
        return null
    }

    // ---------- 工具 ----------

    private fun ByteArray.startsWithAscii(offset: Int, text: String): Boolean {
        if (offset < 0 || offset + text.length > size) return false
        for (i in text.indices) {
            if (this[offset + i] != text[i].code.toByte()) return false
        }
        return true
    }

    private fun syncSafe(b: ByteArray, off: Int): Int {
        if (off < 0 || off + 4 > b.size) return 0
        return ((b[off].toInt() and 0x7F) shl 21) or
            ((b[off + 1].toInt() and 0x7F) shl 14) or
            ((b[off + 2].toInt() and 0x7F) shl 7) or
            (b[off + 3].toInt() and 0x7F)
    }

    private fun be32(b: ByteArray, off: Int): Int {
        if (off < 0 || off + 4 > b.size) return 0
        return ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)
    }
}
