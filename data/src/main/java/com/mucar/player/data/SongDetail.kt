package com.mucar.player.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * 歌曲文件详情：编码格式、采样率、位深、声道、码率、大小。
 * 采样率/位深直接从解复用器读（FLAC/WAV 有位深，MP3 只有码率）。
 */
data class SongDetail(
    val format: String,
    val codec: String,
    val bitrateKbps: Int,
    val sampleRateHz: Int,
    val bitsPerSample: Int,
    val channels: Int,
    val fileSizeBytes: Long,
) {
    /** 采样率 ≥ 88.2kHz 或位深 ≥ 24bit 视为 Hi-Res */
    val isHiRes: Boolean
        get() = sampleRateHz >= 88200 || (bitsPerSample >= 24 && isLossless)

    val isLossless: Boolean
        get() = codec.contains("flac", ignoreCase = true) ||
            codec.contains("wav", ignoreCase = true) ||
            codec.contains("alac", ignoreCase = true) ||
            codec.contains("ape", ignoreCase = true)
}

data class SongExtraTags(val year: String = "", val genre: String = "", val cover: File? = null)

object SongTagOverrides {
    private const val PREFS_NAME = "song_tag_overrides"
    private const val MAX_COVER_BYTES = 10L * 1024 * 1024

    // URI includes the MediaStore volume; unlike a bare id it will not collide across volumes.
    private fun key(song: Song) = song.uri
    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private fun coverName(song: Song) = MessageDigest.getInstance("SHA-256")
        .digest(song.uri.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    private fun coverDir(context: Context) = File(context.applicationContext.filesDir, "song_covers")
    private fun coverFile(context: Context, song: Song) = File(coverDir(context), coverName(song))

    private fun stored(context: Context, song: Song): JSONObject? = runCatching {
        JSONObject(prefs(context).getString(key(song), null) ?: return null)
    }.getOrNull()

    fun apply(context: Context, song: Song): Song {
        val data = stored(context, song) ?: return song
        return song.copy(
            title = data.optString("title", song.title),
            artist = data.optString("artist", song.artist),
            album = data.optString("album", song.album),
        )
    }

    fun extras(context: Context, song: Song): SongExtraTags {
        val data = stored(context, song)
        val original = readOriginalExtras(context, song)
        val cover = if (data?.optBoolean("cover", false) == true)
            coverFile(context, song).takeIf { it.isFile && it.length() > 0L } else null
        return SongExtraTags(
            year = data?.optString("year", original.year) ?: original.year,
            genre = data?.optString("genre", original.genre) ?: original.genre,
            cover = cover,
        )
    }

    fun coverFileOrNull(context: Context, song: Song): File? {
        val selected = stored(context, song)?.optBoolean("cover", false) == true
        return if (selected) coverFile(context, song).takeIf { it.isFile && it.length() > 0L } else null
    }

    fun readOriginalExtras(context: Context, song: Song): SongExtraTags {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(song.uri))
            SongExtraTags(
                year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR).orEmpty(),
                genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE).orEmpty(),
            )
        } catch (_: Exception) {
            SongExtraTags()
        } finally {
            retriever.release()
        }
    }

    /** 空年份或流派表示恢复该字段原值；cover 为 null 表示删除手选封面。 */
    fun save(
        context: Context, original: Song, title: String, artist: String, album: String,
        year: String, genre: String, cover: File?,
    ): Boolean {
        val values = listOf(title, artist, album).map { it.trim() }
        if (values.any { it.isEmpty() }) return false
        val cleanYear = year.trim()
        if (cleanYear.isNotEmpty() && (cleanYear.length != 4 || cleanYear.toIntOrNull() == null)) return false
        val cleanGenre = genre.trim()
        val source = readOriginal(context, original) ?: return false
        val originalExtras = readOriginalExtras(context, original)
        val existing = stored(context, original)
        val data = JSONObject()
        if (values[0] != source.title) data.put("title", values[0])
        if (values[1] != source.artist) data.put("artist", values[1])
        if (values[2] != source.album) data.put("album", values[2])
        if (cleanYear.isNotEmpty() && (cleanYear != originalExtras.year || existing?.has("year") == true))
            data.put("year", cleanYear)
        if (cleanGenre.isNotEmpty() && (cleanGenre != originalExtras.genre || existing?.has("genre") == true))
            data.put("genre", cleanGenre)
        if (cover != null && cover == coverFile(context, original) && cover.isFile) data.put("cover", true)
        val editor = prefs(context).edit()
        if (data.length() == 0) editor.remove(key(original))
        else editor.putString(key(original), data.toString())
        val saved = editor.commit()
        if (saved && !data.has("cover")) coverFile(context, original).delete()
        return saved
    }

    /** 兼容旧调用：不清空新增字段。 */
    fun save(context: Context, original: Song, title: String, artist: String, album: String): Boolean {
        val extra = extras(context, original)
        return save(context, original, title, artist, album, extra.year, extra.genre, extra.cover)
    }

    /** SAF 输入限制读取字节数，并验证图片可解码；成功后原子替换私有目录的封面。 */
    fun importCover(context: Context, song: Song, uri: Uri): File? {
        val dir = coverDir(context)
        if (!dir.exists() && !dir.mkdirs()) return null
        val temp = File.createTempFile("cover-", ".tmp", dir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_COVER_BYTES) return null
                        output.write(buffer, 0, count)
                    }
                }
            } ?: return null
            if (temp.length() == 0L) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(temp.path, bounds)
            if (bounds.outWidth !in 1..8192 || bounds.outHeight !in 1..8192) return null
            val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 512)
            val bitmap = BitmapFactory.decodeFile(temp.path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            bitmap.recycle()
            val target = coverFile(context, song)
            if (!temp.renameTo(target)) return null
            return target
        } finally {
            temp.delete()
        }
    }

    fun readOriginal(context: Context, song: Song): Song? {
        val columns = arrayOf(
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
        )
        return context.contentResolver.query(Uri.parse(song.uri), columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            fun value(index: Int, fallback: String): String = cursor.getString(index)
                ?.trim()?.takeUnless { it.isEmpty() || it == "<unknown>" } ?: fallback
            song.copy(
                title = value(0, "未知歌曲"),
                artist = value(1, "未知艺术家"),
                album = value(2, "未知专辑"),
            )
        }
    }

    fun restore(context: Context, song: Song): Boolean {
        val saved = prefs(context).edit().remove(key(song)).commit()
        if (saved) coverFile(context, song).delete()
        return saved
    }
}

object SongDetailStore {

    private val cache = HashMap<Long, SongDetail>()
    private val mutex = Mutex()

    suspend fun load(song: Song): SongDetail = mutex.withLock {
        cache[song.id]?.let { return it }

        val detail = withContext(Dispatchers.IO) { probe(song) } ?: SongDetail(
            format = song.path.substringAfterLast('.', "").uppercase(),
            codec = "未知",
            bitrateKbps = 0,
            sampleRateHz = 0,
            bitsPerSample = 0,
            channels = 0,
            fileSizeBytes = 0L,
        )
        cache[song.id] = detail
        detail
    }

    fun clear() = cache.clear()

    private fun probe(song: Song): SongDetail? {
        val path = song.path
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists()) return null

        val format = path.substringAfterLast('.', "").uppercase().ifBlank { "?" }
        var codec = format
        var sampleRate = 0
        var bits = 0
        var channels = 0
        var bitrateKbps = 0

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            if (extractor.trackCount > 0) {
                val f = extractor.getTrackFormat(0)
                val mime = if (f.containsKey("mime")) f.getString("mime") ?: "" else ""
                codec = when {
                    mime.contains("flac", ignoreCase = true) -> "FLAC"
                    mime == "audio/mpeg" -> "MP3"
                    mime.contains("mp4a", ignoreCase = true) -> "AAC"
                    mime.contains("opus", ignoreCase = true) -> "Opus"
                    mime.contains("vorbis", ignoreCase = true) -> "Vorbis"
                    mime.contains("ogg", ignoreCase = true) -> "Ogg"
                    mime.contains("pcm", ignoreCase = true) || mime.contains("wav", true) -> "PCM/WAV"
                    mime.contains("alac", ignoreCase = true) -> "ALAC"
                    mime.contains("amr", ignoreCase = true) -> "AMR"
                    mime.isBlank() -> format
                    else -> mime.substringAfterLast('/').uppercase()
                }
                if (f.containsKey("sample-rate")) sampleRate = f.getInteger("sample-rate")
                if (f.containsKey("channel-count")) channels = f.getInteger("channel-count")
                if (f.containsKey("bits-per-sample")) bits = f.getInteger("bits-per-sample")
                if (f.containsKey("bit-rate")) {
                    bitrateKbps = f.getInteger("bit-rate") / 1000
                }
            }
        } catch (_: Exception) {
            // 解不出来就走兜底
        } finally {
            runCatching { extractor.release() }
        }

        if (bitrateKbps <= 0 && song.durationMs > 0) {
            bitrateKbps = ((file.length() * 8L) / song.durationMs).toInt() / 1000
        }

        return SongDetail(
            format = format,
            codec = codec,
            bitrateKbps = bitrateKbps,
            sampleRateHz = sampleRate,
            bitsPerSample = bits,
            channels = channels,
            fileSizeBytes = file.length(),
        )
    }
}
