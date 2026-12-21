package com.mucar.player.data.recog

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.mucar.player.data.AppLog
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 本地音频指纹引擎（借鉴 Shazam 的 landmark 指纹思路，纯端侧、无登录、不联网）。
 *
 * 用途：给本地库里每首歌预生成指纹；播放某段音频时把这段也指纹化，
 * 用「时间偏移直方图」在库里匹配出最相近的那首——用于「我忘了这是哪首」的定位，
 * 或校验在线下载下来的歌曲实际对应库里哪首。
 *
 * 算法（务实版，够本地用）：
 * 1. 解码到单声道 PCM，重采样到 11025Hz；
 * 2. 短时傅里叶（1024 窗 / 512 跳）→ 对数幅度谱；
 * 3. 每帧取能量最高的若干峰，相邻帧峰两两配对成 (f1,f2,dt) 三元组 = landmark；
 * 4. 指纹 = List<Pair(landmarkHash, timeMs>>4>>；库里按 hash 分桶存时间戳；
 * 5. 匹配：查询段每个命中 hash 给候选累积 (queryTime - dbTime) 的偏移，取偏移众数命中最多者。
 */
object AudioFingerprint {

    private const val TAG = "识曲"
    private const val SR = 11025
    private const val FFT = 1024
    private const val HOP = 512
    private const val PEAKS_PER_FRAME = 8
    private const val PAIR_SPAN = 12   // 峰配对跨帧数
    private const val MAX_SECONDS = 90 // 每首歌最多指纹前 90s，省内存

    /** 一首歌的指纹：landmarkHash -> 该 hash 出现的时间桶列表 */
    data class SongFingerprint(val songId: Long, val map: HashMap<Long, MutableList<Int>>)

    /** 解码 + 指纹化。失败返回 null。 */
    fun build(context: Context, uri: String, songId: Long): SongFingerprint? = runCatching {
        val pcm = decodePcm(context, uri) ?: return null
        if (pcm.size < FFT) return null
        val landmarks = spectroPeaksToLandmarks(pcm)
        if (landmarks.isEmpty()) return null
        val map = HashMap<Long, MutableList<Int>>()
        for ((hash, bucket) in landmarks) {
            map.getOrPut(hash) { ArrayList() }.add(bucket)
        }
        SongFingerprint(songId, map)
    }.onFailure { AppLog.w(TAG, "指纹构建失败 songId=$songId: ${it.javaClass.simpleName}") }.getOrNull()

    /** 直接从 PCM(short) 建指纹（麦克风采集查询段用，避免再走解码器） */
    fun landmarksFromPcm(pcm: ShortArray): List<Pair<Long, Int>> {
        if (pcm.size < FFT) return emptyList()
        return spectroPeaksToLandmarks(pcm)
    }

    /**
     * 查询段匹配：返回 (库内 songId, 命中数, 偏移桶)。
     * [db] 是库里所有歌的指纹；[query] 是待识别的 landmark 列表。
     */
    fun match(
        db: List<SongFingerprint>,
        query: List<Pair<Long, Int>>,
    ): Triple<Long, Int, Int>? {
        // songId -> (offsetBucket -> count)
        val votes = HashMap<Long, HashMap<Int, Int>>()
        val byHash = HashMap<Long, ArrayList<Pair<Long, Int>>>() // hash -> list of (songId, timeBucket)
        for (fp in db) for ((h, times) in fp.map) {
            val list = byHash.getOrPut(h) { ArrayList() }
            for (t in times) list.add(fp.songId to t)
        }
        for ((qh, qt) in query) {
            val entries = byHash[qh] ?: continue
            for ((sid, dt) in entries) {
                val offset = qt - dt
                val m = votes.getOrPut(sid) { HashMap() }
                m[offset] = (m[offset] ?: 0) + 1
            }
        }
        var bestSong = -1L; var bestScore = 0; var bestOff = 0
        for ((sid, offs) in votes) {
            for ((off, c) in offs) {
                if (c > bestScore) { bestScore = c; bestSong = sid; bestOff = off }
            }
        }
        return if (bestScore >= 6) Triple(bestSong, bestScore, bestOff) else null
    }

    // ---------- 解码 ----------

    /**
     * 用 MediaExtractor+MediaCodec 把音频解码为单声道 short PCM，截前 MAX_SECONDS 秒。
     *
     * 内存铁律同响度测量：旧实现用 ArrayList<Short> 按源采样率收集 90 秒样本，
     * 装箱对象几十 MB 起步；现在边解码边混单声道并降采样到 SR，
     * 只保留一个预分配的 ShortArray（约 2MB），与源采样率无关。
     */
    private fun decodePcm(context: Context, uri: String): ShortArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        var codecStarted = false
        try {
            ex.setDataSource(context, android.net.Uri.parse(uri), null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val m = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { track = i; format = fmt; break }
            }
            val trackFormat = format ?: return null
            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return null
            ex.selectTrack(track)
            var sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2
            var pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT
            if (sampleRate <= 0 || channels <= 0) return null

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(trackFormat, null, null, 0)
            decoder.start()
            codecStarted = true

            val collector = MonoCollector(sampleRate)
            val info = MediaCodec.BufferInfo()
            var eos = false
            var done = false
            val deadline = android.os.SystemClock.elapsedRealtime() + 30_000L
            while (!done && android.os.SystemClock.elapsedRealtime() < deadline) {
                if (!eos) {
                    val inIdx = decoder.dequeueInputBuffer(2_000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        val size = if (inBuf == null) -1 else ex.readSampleData(inBuf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eos = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                when (val outIdx = decoder.dequeueOutputBuffer(info, 2_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = decoder.outputFormat
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        val newRate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        } else sampleRate
                        val newChannels = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        } else channels
                        if (newRate != sampleRate || newChannels != channels) {
                            if (collector.framesSeen > 0) return null
                            sampleRate = newRate
                            channels = newChannels
                            collector.reset(sampleRate)
                        }
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> if (eos) done = true
                    else -> if (outIdx >= 0) {
                        try {
                            if (info.size > 0) {
                                val buf = decoder.getOutputBuffer(outIdx)
                                if (buf != null) {
                                    buf.order(ByteOrder.LITTLE_ENDIAN)
                                    buf.position(info.offset)
                                    buf.limit(info.offset + info.size)
                                    feedMono(buf, channels, pcmEncoding, collector)
                                }
                            }
                        } finally {
                            decoder.releaseOutputBuffer(outIdx, false)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                        if (collector.isFull) done = true
                    }
                }
            }
            val mono = collector.result()
            // collector 已降采样到约 SR；源采样率低于 SR 时它原样收集，这里再上采样对齐
            return if (sampleRate < SR) resample(mono, sampleRate, SR) else mono
        } finally {
            if (codecStarted) runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
    }

    private fun feedMono(
        buf: ByteBuffer,
        channels: Int,
        pcmEncoding: Int,
        collector: MonoCollector,
    ) {
        val bytesPerSample = when (pcmEncoding) {
            android.media.AudioFormat.ENCODING_PCM_8BIT -> 1
            android.media.AudioFormat.ENCODING_PCM_FLOAT,
            android.media.AudioFormat.ENCODING_PCM_32BIT -> 4
            android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            else -> 2
        }
        val frameBytes = bytesPerSample * channels
        if (frameBytes <= 0) return
        while (buf.remaining() >= frameBytes && !collector.isFull) {
            var sum = 0.0
            for (ch in 0 until channels) {
                sum += when (pcmEncoding) {
                    android.media.AudioFormat.ENCODING_PCM_8BIT ->
                        ((buf.get().toInt() and 0xFF) - 128) * 256.0
                    android.media.AudioFormat.ENCODING_PCM_FLOAT ->
                        buf.float * 32768.0
                    android.media.AudioFormat.ENCODING_PCM_32BIT ->
                        buf.int / 65536.0
                    android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                        val b0 = buf.get().toInt() and 0xFF
                        val b1 = buf.get().toInt() and 0xFF
                        val b2 = buf.get().toInt()
                        (((b2 shl 16) or (b1 shl 8) or b0) / 256).toDouble()
                    }
                    else -> buf.short.toDouble()
                }
            }
            collector.push(sum / channels)
        }
    }

    /** 边混单声道边按帧平均降采样到 SR，输出进预分配 ShortArray。 */
    private class MonoCollector(sourceRate: Int) {
        private val out = ShortArray(SR * MAX_SECONDS + SR)
        private var count = 0
        private var ratio = 1.0
        private var nextEmitAt = 1.0
        private var sum = 0.0
        private var groupCount = 0

        var framesSeen = 0L
            private set
        val isFull: Boolean get() = count >= SR * MAX_SECONDS

        init {
            reset(sourceRate)
        }

        fun reset(sourceRate: Int) {
            ratio = (sourceRate.toDouble() / SR).coerceAtLeast(1.0)
            nextEmitAt = ratio
            sum = 0.0
            groupCount = 0
        }

        fun push(monoSample: Double) {
            if (isFull) return
            framesSeen++
            sum += monoSample
            groupCount++
            if (framesSeen >= nextEmitAt) {
                out[count++] = (sum / groupCount)
                    .coerceIn(-32768.0, 32767.0).toInt().toShort()
                sum = 0.0
                groupCount = 0
                nextEmitAt += ratio
            }
        }

        fun result(): ShortArray = out.copyOf(count)
    }

    private fun resample(input: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to) return input
        val ratio = to.toDouble() / from
        val out = ShortArray((input.size * ratio).toInt().coerceAtLeast(1))
        for (i in out.indices) {
            val src = i / ratio
            val s0 = src.toInt().coerceIn(0, input.size - 1)
            val s1 = (s0 + 1).coerceAtMost(input.size - 1)
            val frac = src - s0
            out[i] = (input[s0] * (1 - frac) + input[s1] * frac).toInt().toShort()
        }
        return out
    }

    // ---------- 频谱峰值 → landmark ----------

    private fun spectroPeaksToLandmarks(pcm: ShortArray): List<Pair<Long, Int>> {
        val nFrames = (pcm.size - FFT) / HOP + 1
        if (nFrames <= 1) return emptyList()
        val cosTable = DoubleArray(FFT / 2) { Math.cos(2 * Math.PI * it / FFT) }
        val sinTable = DoubleArray(FFT / 2) { Math.sin(2 * Math.PI * it / FFT) }
        // 每帧峰值 bin 集合
        val framePeaks = ArrayList<IntArray>(nFrames)
        for (f in 0 until nFrames) {
            val start = f * HOP
            val mag = realFft(pcm, start, FFT, cosTable, sinTable)
            framePeaks.add(topPeaks(mag, PEAKS_PER_FRAME))
        }
        val landmarks = ArrayList<Pair<Long, Int>>()
        for (f in 0 until nFrames - PAIR_SPAN) {
            val a = framePeaks[f]
            for (g in 1..PAIR_SPAN) {
                if (f + g >= nFrames) break
                val b = framePeaks[f + g]
                for (fa in a) for (fb in b) {
                    if (fa == fb) continue
                    val hash = (fa.toLong() shl 40) or ((fb.toLong() and 0x3ff) shl 16) or (g.toLong() and 0xffff)
                    landmarks.add(hash to (f * HOP * 1000 / SR shr 4)) // 时间桶 ~16ms
                }
            }
        }
        return landmarks
    }

    private fun topPeaks(mag: DoubleArray, n: Int): IntArray {
        val idx = IntArray(n); var cnt = 0
        val best = DoubleArray(n) { -1.0 }
        for (k in 8 until mag.size - 1) {
            if (mag[k] < mag[k - 1] || mag[k] < mag[k + 1]) continue
            var minPos = 0; var minVal = best[0]
            for (i in 1 until n) if (best[i] < minVal) { minVal = best[i]; minPos = i }
            if (mag[k] > minVal) { best[minPos] = mag[k]; idx[minPos] = k; cnt++ }
        }
        return idx.copyOfRange(0, cnt)
    }

    /** 输入实数序列做 FFT 取幅度谱（返回 half 长度） */
    private fun realFft(pcm: ShortArray, start: Int, n: Int, cos: DoubleArray, sin: DoubleArray): DoubleArray {
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        for (i in 0 until n) {
            val w = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1)) // Hann
            re[i] = (pcm[start + i] / 32768.0) * w
        }
        fft(re, im)
        val half = n / 2
        val mag = DoubleArray(half)
        for (k in 0 until half) mag[k] = Math.hypot(re[k], im[k])
        return mag
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 0 until n - 1) {
            if (i < j) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti }
            var m = n shr 1
            while (m >= 1 && j >= m) { j -= m; m = m shr 1 }
            j += m
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * Math.PI / len
            val wr = Math.cos(ang); val wi = Math.sin(ang)
            var i = 0
            while (i < n) {
                var cwr = 1.0; var cwi = 0.0
                for (k in 0 until len / 2) {
                    val l = i + k; val r = l + len / 2
                    val xr = re[r] * cwr - im[r] * cwi
                    val xi = re[r] * cwi + im[r] * cwr
                    re[r] = re[l] - xr; im[r] = im[l] - xi
                    re[l] += xr; im[l] += xi
                    val nw = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr
                    cwr = nw
                }
                i += len
            }
            len = len shl 1
        }
    }
}
