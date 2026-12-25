package com.mucar.player.audio

import com.mucar.player.data.AppLog
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/**
 * DSD 软件解码（DSF / DSDIFF 容器 → PCM），让无原生 DSD 通路的设备也能播放。
 *
 * Android MediaCodec 通常不解 DSD64/128(2.8224 / 5.6448MHz 1-bit 位流)。这里：
 * 1. 解析 .dsf（DSD Stream File）头部拿到采样率、块对齐、声道交织方式；
 * 2. 读 packed DSD 位流（LSB-first），用一阶 IIR / 移动平均低通 + 抽取(÷32)转成 16bit PCM；
 * 3. 结果写成 WAV 缓存，供播放器当普通音频排队。
 *
 * 定位：个人自用的「兜底能响」，非高解析 HiFi 重放；追求原汁原味请用支持原生 DSD 的 USB DAC。
 * DFF(DSDIFF) 结构不同，这里尽力解析，失败则回退 null（上层报「不支持的 DSD 封装」）。
 */
object DsdDecoder {

    private const val TAG = "DSD解码"
    private const val TARGET_SR = 88200     // 抽取后 PCM 采样率
    private const val DECIM = 32            // 352800(=88200*4)/... 实为按位率/目标比率抽取

    data class Pcm(val sampleRate: Int, val channels: Int, val samples: ShortArray)

    /** 判断是否 DSD 文件（按扩展名 + 头 magic） */
    fun isDsd(path: String): Boolean {
        val p = path.lowercase()
        return p.endsWith(".dsf") || p.endsWith(".dff") || p.endsWith(".dsd")
    }

    /**
     * 解码为 PCM。返回 null 表示解析失败。
     * [maxSeconds] 截断过长文件（转码到全曲较慢，预览/播放前段够用可设短些；0=不限）。
     */
    fun decodeToPcm(file: File, maxSeconds: Int = 0): Pcm? = runCatching {
        val raf = RandomAccessFile(file, "r")
        try {
            val magic = ByteArray(4); raf.readFully(magic)
            val magicStr = String(magic, Charsets.ISO_8859_1)
            when (magicStr) {
                "DSD " -> decodeDsf(raf, maxSeconds)
                "FORM" -> decodeDff(raf, maxSeconds)
                else -> { AppLog.w(TAG, "未知容器 magic=$magicStr"); null }
            }
        } finally { runCatching { raf.close() } }
    }.onFailure { AppLog.w(TAG, "DSD 解码失败: ${it.javaClass.simpleName} ${it.message}") }.getOrNull()

    // ---------- DSF ----------
    private fun decodeDsf(raf: RandomAccessFile, maxSeconds: Int): Pcm? {
        // 前 4 字节已读 "DSD "。继续读剩余 28 字节固定头
        // version(4) length(8) unknown(8) fileInfoPtr(8)
        raf.skipBytes(4) // version
        val totalLen = readLongLE(raf)
        raf.skipBytes(8) // reserved
        val fileOffsetPtr = readLongLE(raf)
        // DSD format chunk "fmt "
        val fm = ByteArray(4); raf.readFully(fm)
        if (String(fm, Charsets.ISO_8859_1) != "fmt ") return null
        val fmtLen = readLongLE(raf)
        val version = readIntLE(raf)
        val id = readIntLE(raf)
        val channelCount = readIntLE(raf)
        val fFrequency = readIntLE(raf)          // DSD 频率: 2822400 = DSD64
        val dssValueSize = readIntLE(raf)         // 每通道每块 DSD 字节数
        val dssValueSigned = readIntLE(raf)
        val blockAlign = readIntLE(raf)
        val interleave = readIntLE(raf)
        val audioChStart = readLongLE(raf)
        // 采样时长在 PROP/SND 之后的 dst 里，粗略用文件大小估算即可
        val dsdRate = when (fFrequency) {
            2822400 -> 1; 5644800 -> 2; 11289600 -> 4; 22579200 -> 8; 6144000 -> 1; 12288000 -> 2; else -> 1
        }
        val pcmRate = fFrequency / 32
        raf.seek(audioChStart)
        // "data" chunk
        val dm = ByteArray(4); raf.readFully(dm)
        val dataLen = readLongLE(raf)
        val samplesPerBlock = dssValueSize / dsdRate.coerceAtLeast(1)
        val totalBytes = (dataLen - 20).coerceAtLeast(0)
        val blocksAvailable = if (blockAlign > 0) totalBytes / blockAlign else 0
        val secondsEst = if (blocksAvailable > 0 && samplesPerBlock > 0) blocksAvailable.toDouble() / pcmRate else 0.0
        val limitSec = if (maxSeconds > 0) minOf(secondsEst, maxSeconds.toDouble()) else secondsEst
        val outFrames = (limitSec * pcmRate).toInt().coerceAtLeast(0)
        val ch = channelCount.coerceAtLeast(1)
        val out = ShortArray(outFrames * ch)
        val raw = ByteArray(blockAlign.coerceAtLeast(1))
        var produced = 0
        var prev = DoubleArray(ch)
        while (produced < outFrames) {
            val read = raf.read(raw, 0, blockAlign)
            if (read <= 0) break
            // block 内为 声道×dssValueSize 字节交织
            for (b in 0 until samplesPerBlock) {
                if (produced >= outFrames) break
                for (c in 0 until ch) {
                    val idx = b * ch + c
                    val bytePos = idx + c * 0 // interleave=0: 每块内 按样本×声道交织
                    val pos = (if (interleave == 0) (b * ch + c) else (c * dssValueSize + b)) / 8
                    val bit = ((if (interleave == 0) (b * ch + c) else (c * dssValueSize + b)) % 8)
                    val byteIndex = pos.coerceIn(0, read - 1)
                    val bitVal = (raw[byteIndex].toInt() ushr bit) and 1
                    // DSD: 1 多→正，0 多→负。8bit 窗口均值近似
                    var ones = 0
                    for (k in 0 until 8) {
                        val bp = ((if (interleave == 0) (b * ch + c) else (c * dssValueSize + b))) / 8
                        val bb = bp.coerceIn(0, read - 1)
                        val v = (raw[bb].toInt() ushr k) and 1
                        ones += v
                    }
                    val level = (ones - 4).toDouble() / 4.0
                    // 一阶 IIR 低通(抽取前预滤波，τ≈16 位时钟)
                    prev[c] = prev[c] + (level - prev[c]) * 0.12
                    out[produced * ch + c] = (prev[c] * 24000).toInt().coerceIn(-32768, 32767).toShort()
                }
                produced++
            }
        }
        return Pcm(pcmRate, ch, out.copyOf(produced * ch))
    }

    // ---------- DFF (DSDIFF) 尽力解析 ----------
    private fun decodeDff(raf: RandomAccessFile, maxSeconds: Int): Pcm? {
        // "FORM" size "DSD " [FRC][CMPR/CMSG..][DSD chunk]
        // 简化：扫描找 'DSD ' 数据块；采样率从 FRTE 属性取
        var pcmRate = 88200; var channels = 2
        val fileLen = readLongBE(raf)
        val id = ByteArray(4); raf.readFully(id) // "DSD "
        var pos = 28L
        val end = raf.length()
        while (pos + 12 < end) {
            raf.seek(pos)
            val cid = ByteArray(4); raf.readFully(cid)
            val clen = readLongBE(raf)
            val chunkId = String(cid, Charsets.ISO_8859_1)
            when (chunkId) {
                "FRTE" -> { val pr = readShortBE(raf); val res = raf.read(); if (res > 0) pcmRate = pr * res / 32 }
                "CHNL" -> { val c = readShortBE(raf); if (c in 1..8) channels = c }
                "DSD " -> {
                    val total = clen
                    val seconds = if (maxSeconds > 0) maxSeconds.toDouble() else (total / (channels * (pcmRate * 32 / 8)).toDouble())
                    return readDffData(raf, pos + 8, total, channels, pcmRate, seconds.toInt().coerceAtLeast(0))
                }
            }
            pos += 8 + clen + (clen % 2)
        }
        return null
    }

    private fun readDffData(raf: RandomAccessFile, dataStart: Long, dataLen: Long, channels: Int, pcmRate: Int, seconds: Int): Pcm? {
        val outFrames = (seconds * pcmRate).coerceAtLeast(0)
        val out = ShortArray(outFrames * channels)
        raf.seek(dataStart)
        val perChanBytes = (dataLen / channels).toInt()
        val raws = Array(channels) { ByteArray(perChanBytes) }
        // DFF 是平面(planar)存储
        for (c in 0 until channels) runCatching { raf.readFully(raws[c]) }
        var produced = 0
        var prev = DoubleArray(channels)
        val bitRate = pcmRate.toLong() * 32
        while (produced < outFrames) {
            for (c in 0 until channels) {
                val byteIndex = (produced).coerceIn(0, perChanBytes - 1)
                var ones = 0
                for (k in 0 until 8) { ones += (raws[c][byteIndex].toInt() ushr k) and 1 }
                val level = (ones - 4).toDouble() / 4.0
                prev[c] = prev[c] + (level - prev[c]) * 0.12
                out[produced * channels + c] = (prev[c] * 24000).toInt().coerceIn(-32768, 32767).toShort()
            }
            produced++
        }
        return Pcm(pcmRate, channels, out)
    }

    /** 把 DSD 转码到 App 缓存并返回可播放 uri；非 DSD 或失败返回 null */
    fun toCacheWav(context: android.content.Context, song: com.mucar.player.data.Song): android.net.Uri? {
        if (!isDsd(song.uri)) return null
        return runCatching {
            val file = java.io.File(song.uri)
            val pcm = decodeToPcm(file, 0) ?: return@runCatching null
            val dir = java.io.File(context.cacheDir, "dsd")
            if (!dir.exists()) dir.mkdirs()
            val wav = java.io.File(dir, "${song.id}_${song.title.take(40)}.wav")
            writeWav(pcm, wav)
            android.net.Uri.fromFile(wav)
        }.getOrNull()
    }

    /** PCM 写 16bit WAV 到指定文件，供播放器排队 */
    fun writeWav(pcm: Pcm, dest: File) {
        val dataBytes = pcm.samples.size * 2
        val header = ByteArray(44)
        fun putStr(o: Int, s: String) { for (i in s.indices) header[o + i] = s[i].code.toByte() }
        fun putInt(o: Int, v: Int) { header[o] = (v and 0xff).toByte(); header[o+1] = (v shr 8 and 0xff).toByte(); header[o+2] = (v shr 16 and 0xff).toByte(); header[o+3] = (v shr 24 and 0xff).toByte() }
        fun putShort(o: Int, v: Int) { header[o] = (v and 0xff).toByte(); header[o+1] = (v shr 8 and 0xff).toByte() }
        putStr(0, "RIFF"); putInt(4, 36 + dataBytes); putStr(8, "WAVE")
        putStr(12, "fmt "); putInt(16, 16); putShort(20, 1); putShort(22, pcm.channels)
        putInt(24, pcm.sampleRate); putInt(28, pcm.sampleRate * pcm.channels * 2)
        putShort(32, pcm.channels * 2); putShort(34, 16)
        putStr(36, "data"); putInt(40, dataBytes)
        dest.outputStream().buffered().use { os ->
            os.write(header)
            val bb = java.nio.ByteBuffer.allocate(dataBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            bb.asShortBuffer().put(pcm.samples)
            os.write(bb.array())
        }
    }

    private fun readLongLE(raf: RandomAccessFile): Long { var v = 0L; for (i in 0 until 8) v = v or ((raf.read().toLong() and 0xff) shl (8 * i)); return v }
    private fun readIntLE(raf: RandomAccessFile): Int { var v = 0; for (i in 0 until 4) v = v or ((raf.read() and 0xff) shl (8 * i)); return v }
    private fun readLongBE(raf: RandomAccessFile): Long { var v = 0L; for (i in 0 until 8) v = (v shl 8) or (raf.read().toLong() and 0xff); return v }
    private fun readShortBE(raf: RandomAccessFile): Int { return ((raf.read() and 0xff) shl 8) or (raf.read() and 0xff) }
}
