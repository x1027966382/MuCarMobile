package com.mucar.player.data

/**
 * 歌曲详情行合并逻辑（纯函数，可单测）。
 *
 * 在线/Navidrome 曲目没有本地文件，旧版详情页一排「未知/0B」，
 * 年份流派还与下方「网络歌曲信息」重复。规则：
 * - 远程曲目：无数据行直接隐藏；编码/采样率/声道/码率优先本地探测，
 *   探测不到时用播放器当前 Format 的真实值（仅当正在播这首）；
 * - 年份/流派：本地标签优先，缺了用网络信息补，只显示一行；
 * - 本地曲目保持原样（含未知行），不改变既有观感。
 */
object SongDetailRows {

    data class PlayerFormat(
        val codec: String = "",
        val sampleRateHz: Int = 0,
        val channels: Int = 0,
        val bitrateKbps: Int = 0,
    )

    fun isRemote(uri: String, path: String): Boolean =
        uri.startsWith("mumusic-online://") ||
            uri.startsWith("http://") || uri.startsWith("https://") ||
            path.startsWith("subsonic://")

    fun codecFromMime(mime: String?): String = when {
        mime.isNullOrBlank() -> ""
        mime.contains("flac", ignoreCase = true) -> "FLAC"
        mime == "audio/mpeg" -> "MP3"
        mime.contains("mp4a", ignoreCase = true) -> "AAC"
        mime.contains("opus", ignoreCase = true) -> "Opus"
        mime.contains("vorbis", ignoreCase = true) -> "Vorbis"
        mime.contains("ogg", ignoreCase = true) -> "Ogg"
        mime.contains("pcm", ignoreCase = true) || mime.contains("wav", true) -> "PCM/WAV"
        mime.contains("alac", ignoreCase = true) -> "ALAC"
        mime.contains("amr", ignoreCase = true) -> "AMR"
        else -> mime.substringAfterLast('/').uppercase()
    }

    /**
     * 生成详情行（label to value）。[detail] 为本地探测结果（可空），
     * [player] 为播放器当前 Format（不是正在播这首时传 null）。
     */
    fun rows(
        remote: Boolean,
        detail: SongDetail?,
        player: PlayerFormat?,
        durationMs: Long,
        path: String,
        year: String,
        genre: String,
        onlineYear: String?,
        onlineGenre: String?,
        /** 在线解析估计的实际音质文案（PlayQuality.actualLabel）；空 = 不显示。 */
        actualQualityLabel: String? = null,
    ): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        if (!remote) {
            // 本地保持原样
            val d = detail
            if (d != null) {
                out += "编码格式" to "${d.codec}(.${d.format.lowercase()})"
                out += "采样率" to if (d.sampleRateHz > 0) {
                    "${"%.1f".format(d.sampleRateHz / 1000f)} kHz"
                } else "未知"
                out += "位深" to if (d.bitsPerSample > 0) {
                    "${d.bitsPerSample} bit"
                } else "未知(有损编码无位深)"
                out += "声道" to channelLabel(d.channels)
                out += "码率" to if (d.bitrateKbps > 0) "${d.bitrateKbps} kbps" else "未知"
                out += "文件大小" to formatSize(d.fileSizeBytes)
                out += "时长" to formatDuration(durationMs)
                out += "文件路径" to path
            }
            out += "年份" to year.ifBlank { onlineYear?.takeIf { it.isNotBlank() } ?: "未知" }
            out += "流派" to genre.ifBlank { onlineGenre?.takeIf { it.isNotBlank() } ?: "未知" }
            return out
        }

        // 远程：有真实值才显示
        val codec = detail?.codec?.takeIf { it.isNotBlank() && it != "未知" }
            ?: player?.codec?.takeIf { it.isNotBlank() }
        if (codec != null) {
            val fmt = detail?.format?.takeIf {
                it.isNotBlank() && it != "?" && !codec.equals(it, ignoreCase = true)
            }
            out += "编码格式" to if (fmt != null) "$codec(.${fmt.lowercase()})" else codec
        }
        val sampleRate = detail?.sampleRateHz?.takeIf { it > 0 }
            ?: player?.sampleRateHz?.takeIf { it > 0 }
        if (sampleRate != null) {
            out += "采样率" to "${"%.1f".format(sampleRate / 1000f)} kHz"
        }
        detail?.bitsPerSample?.takeIf { it > 0 }?.let {
            out += "位深" to "$it bit"
        }
        val channels = detail?.channels?.takeIf { it > 0 }
            ?: player?.channels?.takeIf { it > 0 }
        if (channels != null) out += "声道" to channelLabel(channels)
        val bitrate = detail?.bitrateKbps?.takeIf { it > 0 }
            ?: player?.bitrateKbps?.takeIf { it > 0 }
        if (bitrate != null) out += "码率" to "$bitrate kbps"
        detail?.fileSizeBytes?.takeIf { it > 0 }?.let {
            out += "文件大小" to formatSize(it)
        }
        actualQualityLabel?.takeIf { it.isNotBlank() }?.let {
            out += "实际音质" to it
        }
        if (durationMs > 0) out += "时长" to formatDuration(durationMs)
        year.ifBlank { onlineYear.orEmpty() }.takeIf { it.isNotBlank() }?.let {
            out += "年份" to it
        }
        genre.ifBlank { onlineGenre.orEmpty() }.takeIf { it.isNotBlank() }?.let {
            out += "流派" to it
        }
        return out
    }

    fun channelLabel(channels: Int): String = when (channels) {
        1 -> "单声道"
        2 -> "立体声"
        in 3..Int.MAX_VALUE -> "$channels 声道"
        else -> "未知"
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.2f GB".format(bytes.toDouble() / (1L shl 30))
        bytes >= 1L shl 20 -> "%.1f MB".format(bytes.toDouble() / (1L shl 20))
        bytes >= 1L shl 10 -> "%.0f KB".format(bytes.toDouble() / (1L shl 10))
        else -> "$bytes B"
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0) return "0:00"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val sec = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec)
        else "%d:%02d".format(m, sec)
    }
}
