package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class EmbeddedLyricsTest {

    private fun syncSafe(size: Int): ByteArray = byteArrayOf(
        ((size shr 21) and 0x7F).toByte(),
        ((size shr 14) and 0x7F).toByte(),
        ((size shr 7) and 0x7F).toByte(),
        (size and 0x7F).toByte(),
    )

    private fun be32(v: Int): ByteArray = byteArrayOf(
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte(),
    )

    private fun le32(v: Int): ByteArray = byteArrayOf(
        v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte(),
    )

    private fun id3Frame(id: String, body: ByteArray): ByteArray =
        id.toByteArray(Charsets.ISO_8859_1) + be32(body.size) + byteArrayOf(0, 0) + body

    private fun id3Tag(frames: ByteArray, major: Int = 3): ByteArray =
        "ID3".toByteArray() + byteArrayOf(major.toByte(), 0, 0) + syncSafe(frames.size) + frames

    @Test
    fun usltPlainAndLrc() {
        val body = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(0) +
            "[00:01.00]第一句\n[00:03.50]第二句".toByteArray(Charsets.UTF_8)
        val lyrics = EmbeddedLyrics.parseBytes(id3Tag(id3Frame("USLT", body)))!!
        assertTrue(lyrics.synced)
        assertEquals(listOf("第一句", "第二句"), lyrics.lines.map { it.text })
        assertEquals(3500L, lyrics.lines[1].timeMs)
        assertTrue(lyrics.source.contains("USLT"))
    }

    @Test
    fun syltBeatsUslt() {
        val syltBody = ByteArrayOutputStream().apply {
            write(3)
            write("zho".toByteArray())
            write(2) // timestamp format: milliseconds
            write(1) // content type: lyrics
            write(0) // descriptor terminator
            write("同步第一句".toByteArray(Charsets.UTF_8)); write(0); write(be32(1000))
            write("同步第二句".toByteArray(Charsets.UTF_8)); write(0); write(be32(2500))
        }.toByteArray()
        val usltBody = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(0) +
            "纯文本歌词".toByteArray(Charsets.UTF_8)
        val lyrics = EmbeddedLyrics.parseBytes(
            id3Tag(id3Frame("USLT", usltBody) + id3Frame("SYLT", syltBody))
        )!!
        assertTrue(lyrics.synced)
        assertEquals(listOf("同步第一句", "同步第二句"), lyrics.lines.map { it.text })
        assertEquals(2500L, lyrics.lines[1].timeMs)
        assertTrue(lyrics.source.contains("SYLT"))
    }

    @Test
    fun id3v22Ult() {
        val body = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(0) +
            "[00:02.00]旧版标签".toByteArray(Charsets.UTF_8)
        val frame = "ULT".toByteArray() + byteArrayOf(
            ((body.size shr 16) and 0xFF).toByte(),
            ((body.size shr 8) and 0xFF).toByte(),
            (body.size and 0xFF).toByte(),
        ) + body
        val lyrics = EmbeddedLyrics.parseBytes(id3Tag(frame, major = 2))!!
        assertEquals("旧版标签", lyrics.lines.single().text)
    }

    private fun vorbisComment(entries: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        val vendor = "test".toByteArray()
        out.write(le32(vendor.size)); out.write(vendor)
        out.write(le32(entries.size))
        entries.forEach {
            val bytes = it.toByteArray(Charsets.UTF_8)
            out.write(le32(bytes.size)); out.write(bytes)
        }
        return out.toByteArray()
    }

    @Test
    fun flacVorbisLyrics() {
        val comment = vorbisComment(
            listOf("TITLE=歌", "LYRICS=[00:01.00]FLAC 歌词\n[00:02.00]第二句")
        )
        val block = byteArrayOf((0x80 or 4).toByte()) + byteArrayOf(
            ((comment.size shr 16) and 0xFF).toByte(),
            ((comment.size shr 8) and 0xFF).toByte(),
            (comment.size and 0xFF).toByte(),
        ) + comment
        val lyrics = EmbeddedLyrics.parseBytes("fLaC".toByteArray() + block)!!
        assertTrue(lyrics.synced)
        assertEquals("FLAC 歌词", lyrics.lines.first().text)
        assertTrue(lyrics.source.contains("FLAC"))
    }

    private fun oggPage(packet: ByteArray): ByteArray {
        val segments = ArrayList<Int>()
        var remaining = packet.size
        while (remaining >= 255) { segments += 255; remaining -= 255 }
        segments += remaining
        val out = ByteArrayOutputStream()
        out.write("OggS".toByteArray())
        out.write(0) // version
        out.write(2) // header type: BOS
        out.write(ByteArray(8)) // granule
        out.write(le32(1)) // serial
        out.write(le32(0)) // sequence
        out.write(ByteArray(4)) // crc (parser does not verify)
        out.write(segments.size)
        segments.forEach { out.write(it) }
        out.write(packet)
        return out.toByteArray()
    }

    @Test
    fun oggVorbisAndOpusLyrics() {
        val vorbisPacket = byteArrayOf(3) + "vorbis".toByteArray() +
            vorbisComment(listOf("LYRICS=[00:01.00]Ogg 歌词")) + byteArrayOf(1)
        val vorbis = EmbeddedLyrics.parseBytes(oggPage(vorbisPacket))!!
        assertEquals("Ogg 歌词", vorbis.lines.single().text)

        val opusPacket = "OpusTags".toByteArray() +
            vorbisComment(listOf("UNSYNCEDLYRICS=Opus 纯文本"))
        val opus = EmbeddedLyrics.parseBytes(oggPage(opusPacket))!!
        assertEquals("Opus 纯文本", opus.lines.single().text)
        assertTrue(!opus.synced)
    }

    @Test
    fun apeLyrics() {
        val item = ByteArrayOutputStream().apply {
            val value = "[00:01.00]APE 歌词".toByteArray(Charsets.UTF_8)
            write(le32(value.size))
            write(le32(0)) // flags
            write("Lyrics".toByteArray()); write(0)
            write(value)
        }.toByteArray()
        val tagSize = item.size + 32
        val header = ByteArrayOutputStream().apply {
            write("APETAGEX".toByteArray())
            write(le32(2000))
            write(le32(tagSize))
            write(le32(1))
            write(le32(1 shl 29)) // is header
            write(ByteArray(8))
        }.toByteArray()
        val lyrics = EmbeddedLyrics.parseBytes(header + item)!!
        assertEquals("APE 歌词", lyrics.lines.single().text)
    }

    @Test
    fun noLyricsReturnsNull() {
        assertNull(EmbeddedLyrics.parseBytes(ByteArray(0)))
        assertNull(EmbeddedLyrics.parseBytes("not audio".toByteArray()))
    }

    @Test
    fun lrcLangTranslationLinesDropped() {
        val lines = LrcParser.parse(
            "[00:01.00]Hello world\n[00:01.00][lang:zh]你好世界\n[00:03.00]Next line"
        )!!
        assertEquals(listOf("Hello world", "Next line"), lines.map { it.text })
    }
}
