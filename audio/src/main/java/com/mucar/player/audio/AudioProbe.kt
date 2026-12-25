package com.mucar.player.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.os.SystemClock

/**
 * 音频自检：完全绕开 ExoPlayer，直接用系统 MediaExtractor + MediaCodec 试解一小段，
 * 再让系统 MediaPlayer 同步 prepare 一次。
 *
 * 目的：判断"192kHz / 24bit FLAC 到底是解码器解不出来，还是播放器输出通道的问题"。
 * 只在诊断文本里输出，不参与播放。
 */
object AudioProbe {

    fun probe(path: String): String = buildString {
        appendLine("--- 音频自检(直接调系统解码器)---")
        val mime = runCatching { firstAudioMime(path) }.getOrDefault("audio/flac")
        appendLine("轨道类型: $mime")
        appendLine(codecCaps(mime))
        appendLine(decodeTest(path, mime, null))
        appendLine(decodeTest(path, mime, AudioFormat.ENCODING_PCM_16BIT))
        appendLine(mediaPlayerTest(path))
    }

    private fun firstAudioMime(path: String): String {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(path)
            for (i in 0 until ex.trackCount) {
                val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                if (m != null && m.startsWith("audio/")) return m
            }
        } finally {
            runCatching { ex.release() }
        }
        return "audio/flac"
    }

    private fun codecCaps(mime: String): String = buildString {
        runCatching {
            val list = MediaCodecList(MediaCodecList.ALL_CODECS)
            var found = false
            for (info in list.codecInfos) {
                if (info.isEncoder) continue
                if (!info.supportedTypes.any { it.equals(mime, true) }) continue
                found = true
                append("解码器 ${info.name}")
                append(if (info.isSoftwareOnly) "(软)" else "(硬)")
                runCatching {
                    val caps = info.getCapabilitiesForType(mime)
                    val audio = caps.audioCapabilities
                    val probed = listOf(44100, 48000, 96000, 192000).filter { r ->
                        runCatching { audio?.isSampleRateSupported(r) == true }.getOrDefault(false)
                    }
                    append(" 支持采样率=$probed 声道上限=${audio?.maxInputChannelCount}")
                }
                appendLine()
            }
            if (!found) appendLine("未找到 $mime 解码器")
        }.onFailure { appendLine("查询解码器失败: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun decodeTest(path: String, mime: String, pcmEncoding: Int?): String {
        val label = if (pcmEncoding == null) "解码测试(默认)" else "解码测试(强制16bit)"
        var ex: MediaExtractor? = null
        var codec: MediaCodec? = null
        val text = runCatching {
            ex = MediaExtractor()
            ex.setDataSource(path)
            var track = -1
            for (i in 0 until ex.trackCount) {
                val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                if (m != null && m.startsWith("audio/")) {
                    track = i
                    break
                }
            }
            if (track < 0) return@runCatching "$label: 无音频轨道"
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            if (pcmEncoding != null) {
                runCatching { format.setInteger(MediaFormat.KEY_PCM_ENCODING, pcmEncoding) }
            }
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            val info = MediaCodec.BufferInfo()
            val start = SystemClock.elapsedRealtime()
            var inCount = 0
            var outCount = 0
            var outFmt = "未收到输出格式"
            var eosSent = false

            while (SystemClock.elapsedRealtime() - start < 3000) {
                if (!eosSent) {
                    val inIdx = c.dequeueInputBuffer(0)
                    if (inIdx >= 0) {
                        val buf = c.getInputBuffer(inIdx)
                        val size = if (buf == null) -1 else ex.readSampleData(buf, 0)
                        if (size < 0) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        } else {
                            c.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                            ex.advance()
                            inCount++
                        }
                    }
                }
                when (val outIdx = c.dequeueOutputBuffer(info, 5_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = c.outputFormat
                        val sr = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else -1
                        val enc = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else -1
                        outFmt = "sr=$sr enc=$enc"
                    }

                    MediaCodec.INFO_TRY_AGAIN_LATER, MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> {}

                    else -> if (outIdx >= 0) {
                        outCount++
                        c.releaseOutputBuffer(outIdx, false)
                    }
                }
                if (outCount > 3) break
            }
            "$label: 送入${inCount}包 解出${outCount}包 输出格式[$outFmt]"
        }.getOrElse { "$label: 异常 ${it.javaClass.simpleName}: ${it.message}" }

        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { ex?.release() }
        return text
    }

    private fun mediaPlayerTest(path: String): String {
        var result = "MediaPlayer: 超时(6s 内没准备好，系统解码器同样卡住)"
        val t = Thread {
            result = runCatching {
                val mp = MediaPlayer()
                try {
                    mp.setDataSource(path)
                    mp.prepare()
                    "MediaPlayer: 准备成功 时长=${mp.duration}ms"
                } finally {
                    runCatching { mp.release() }
                }
            }.getOrElse { "MediaPlayer: 失败 ${it.javaClass.simpleName}: ${it.message}" }
        }
        t.isDaemon = true
        t.start()
        t.join(6000)
        return result
    }
}
