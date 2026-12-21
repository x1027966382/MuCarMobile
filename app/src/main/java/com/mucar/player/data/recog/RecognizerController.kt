package com.mucar.player.data.recog

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.mucar.player.data.AppLog
import com.mucar.player.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * 听歌识曲控制器（纯端侧、无登录、不联网）。
 *
 * - 库内每首歌的指纹懒构建，缓存到 cacheDir/recog/<songId>.fp（文件，重启复用）。
 * - [identify]：麦克风采集 ~5s 重采样到 11.025k → landmark → 与全库指纹做时间偏移直方图投票。
 * - [findInLibrary]：拿某个文件（如刚下载的歌）去库里找重复/相似，走同一匹配。
 */
object RecognizerController {

    private const val TAG = "识曲"
    private const val MIC_SR = 16000
    private const val MIC_SECONDS = 5

    private fun dir(context: Context) = File(context.cacheDir, "recog").apply { if (!exists()) mkdirs() }
    private fun fileFor(context: Context, songId: Long) = File(dir(context), "$songId.fp")

    /** 取（或建）某首歌指纹；命中磁盘缓存优先 */
    suspend fun fingerprintOf(context: Context, song: Song): AudioFingerprint.SongFingerprint? =
        withContext(Dispatchers.IO) {
            val f = fileFor(context, song.id)
            load(f, song.id)?.let { return@withContext it }
            val fp = AudioFingerprint.build(context, song.uri, song.id) ?: return@withContext null
            save(f, fp)
            fp
        }

    private fun load(f: File, songId: Long): AudioFingerprint.SongFingerprint? {
        if (!f.exists()) return null
        return runCatching {
            DataInputStream(f.inputStream().buffered()).use { din ->
                val n = din.readInt()
                val map = HashMap<Long, MutableList<Int>>(n)
                repeat(n) {
                    val hash = din.readLong()
                    val cnt = din.readInt()
                    val list = ArrayList<Int>(cnt)
                    repeat(cnt) { list.add(din.readInt()) }
                    map[hash] = list
                }
                AudioFingerprint.SongFingerprint(songId, map)
            }
        }.getOrNull()
    }

    private fun save(f: File, fp: AudioFingerprint.SongFingerprint) {
        runCatching {
            DataOutputStream(f.outputStream().buffered()).use { dout ->
                dout.writeInt(fp.map.size)
                for ((h, times) in fp.map) {
                    dout.writeLong(h)
                    dout.writeInt(times.size)
                    for (t in times) dout.writeInt(t)
                }
            }
        }.onFailure { AppLog.w(TAG, "指纹持久化失败: ${it.javaClass.simpleName}") }
    }

    private val cache = HashMap<Long, AudioFingerprint.SongFingerprint>()

    /** 取库里全部指纹（内存缓存 + 磁盘缓存，懒构建） */
    suspend fun fingerprintsCached(context: Context, songs: List<Song>): List<AudioFingerprint.SongFingerprint> {
        val out = ArrayList<AudioFingerprint.SongFingerprint>(songs.size)
        for (song in songs) {
            fingerprintOf(context, song)?.let { out.add(it) }
        }
        return out
    }

    /** 库内批量建指纹（后台预热，逐首让出，避免一次性占满 CPU） */
    suspend fun buildLibrary(context: Context, songs: List<Song>, limit: Int = 400, onProgress: (Int, Int) -> Unit = { _, _ -> Unit }) {
        val list = songs.take(limit)
        list.forEachIndexed { i, s ->
            fingerprintOf(context, s)
            if (i % 10 == 0) { onProgress(i, list.size); delay(1L) }
        }
        onProgress(list.size, list.size)
    }

    fun hasMicPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** 麦克风识别：返回匹配到的 songId + 命中分；无权限/无结果返回 null */
    suspend fun identify(context: Context, db: List<AudioFingerprint.SongFingerprint>): Pair<Long, Int>? {
        if (!hasMicPermission(context)) return null
        if (db.isEmpty()) return null
        val pcm = withContext(Dispatchers.IO) { recordMic() } ?: return null
        val resampled = resampleTo11025(pcm)
        val query = AudioFingerprint.landmarksFromPcm(resampled)
        if (query.isEmpty()) return null
        return withContext(Dispatchers.Default) { AudioFingerprint.match(db, query)?.let { it.first to it.second } }
    }

    /** 拿文件去库里比对（找重复下载） */
    suspend fun findInLibrary(context: Context, song: Song, db: List<AudioFingerprint.SongFingerprint>): Pair<Long, Int>? {
        if (db.isEmpty()) return null
        val q = fingerprintOf(context, song) ?: return null
        val query = ArrayList<Pair<Long, Int>>()
        q.map.forEach { (h, ts) -> ts.forEach { query.add(h to it) } }
        return withContext(Dispatchers.Default) { AudioFingerprint.match(db, query)?.let { it.first to it.second } }
    }

    private fun recordMic(): ShortArray? = runCatching {
        val minBuf = AudioRecord.getMinBufferSize(
            MIC_SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, MIC_SR, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, minBuf * 2,
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return null }
        val total = MIC_SR * MIC_SECONDS
        val out = ShortArray(total)
        rec.startRecording()
        try {
            var idx = 0
            val chunk = ShortArray(2048)
            while (idx < total) {
                val read = rec.read(chunk, 0, (total - idx).coerceAtMost(chunk.size))
                if (read > 0) { System.arraycopy(chunk, 0, out, idx, read); idx += read } else if (read < 0) break
            }
        } finally {
            rec.stop(); rec.release()
        }
        out
    }.onFailure { AppLog.w(TAG, "录音失败: ${it.javaClass.simpleName}") }.getOrNull()

    private fun resampleTo11025(input: ShortArray): ShortArray {
        // 16k -> 11.025k 线性插值（与指纹引擎内部 SR 对齐）
        val to = 11025
        val r = to.toDouble() / MIC_SR
        val out = ShortArray((input.size * r).toInt().coerceAtLeast(1))
        for (i in out.indices) {
            val src = i / r
            val s0 = src.toInt().coerceIn(0, input.size - 1)
            val s1 = (s0 + 1).coerceAtMost(input.size - 1)
            val frac = src - s0
            out[i] = (input[s0] * (1 - frac) + input[s1] * frac).toInt().toShort()
        }
        return out
    }
}
