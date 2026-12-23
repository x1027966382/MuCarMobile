package com.mucar.player.data.online

/**
 * 在线播放音质（纯逻辑可单测）。
 *
 * 档位与下载共用 [DownloadQuality.TIERS]。竞速请求带用户所选档位，
 * 但 LX 协议不校验脚本实际返回：请求 320k 也可能拿到 128k 直链，
 * 且低音质脚本往往响应最快、截胡高音质结果。故竞速拿到可播链接后，
 * 若估计实际档位低于所选、且还有未完成尝试声明支持更高档，
 * 短等一个窗口等更高档结果，超时用已有——能播优先于音质，
 * 等待有上限，绝不为音质把首播拖长。
 *
 * 实际档位估计只靠探活拿到的 Content-Type / 文件总长 + 歌曲时长：
 * FLAC 按格式判无损档；有损按平均码率落档。估不出返回 null，
 * 调用方按请求档位处理（不误判低档去空等）。
 */
object PlayQuality {

    /** 高音质短等窗口：首个可播结果疑似低档时最多再等这么久。 */
    const val HOLD_WINDOW_MS = 1_500L

    /** 档位高低分（越大越高）；非法档位按默认档。 */
    fun rank(key: String?): Int {
        val idx = DownloadQuality.TIERS.indexOf(DownloadQuality.normalize(key))
        return DownloadQuality.TIERS.size - idx
    }

    /** 脚本为某平台声明的最高档；未声明（旧脚本）返回 null，按可能支持处理。 */
    fun declaredMax(declared: List<String>?): String? =
        declared.orEmpty()
            .map { it.trim().lowercase() }
            .filter { it in DownloadQuality.TIERS }
            .maxByOrNull { rank(it) }

    data class Estimate(
        /** 估计实际档位 key；null = 估不出。 */
        val tier: String?,
        /** 估计平均码率 kbps；0 = 未知。 */
        val bitrateKbps: Int = 0,
        /** 格式名（MP3/FLAC/AAC…）；空 = 未知。 */
        val format: String = "",
    )

    /**
     * 由直链 URL / Content-Type / 文件总长 / 时长估计实际音质。
     * [contentLength] 为探活拿到的文件总字节数（Content-Range 总长），
     * 拿不到传 -1。时长未知时有损格式估不出码率，tier 返回 null。
     */
    fun estimate(
        url: String,
        contentType: String?,
        contentLength: Long,
        durationMs: Long,
        sniffedFormat: String = "",
    ): Estimate {
        // 探活魔数最可信（直链常无后缀、Content-Type 乱写），其次 CT/后缀
        val format = sniffedFormat.ifBlank { formatOf(url, contentType) }
        val bitrate = if (contentLength > 0 && durationMs > 0) {
            (contentLength * 8_000L / durationMs / 1000L).toInt()
        } else 0
        val tier = when {
            // 真机日志：酷我直链无后缀/Content-Type 不识别，842-2735kbps
            // 被旧阈值封顶标成 320k。平均码率本身已证明是无损量级，
            // 先按码率判无损档，再看格式/有损落档。
            bitrate > 1_500 -> "flac24bit"
            bitrate > 500 -> "flac"
            format == "FLAC" -> "flac"
            format == "APE" -> "flac"
            bitrate >= 256 -> "320k"
            bitrate >= 160 -> "192k"
            bitrate > 0 -> "128k"
            else -> null
        }
        return Estimate(tier, bitrate, format)
    }

    /** 格式识别：Content-Type 优先，URL 后缀兜底（去 query）。 */
    fun formatOf(url: String, contentType: String?): String {
        val ct = contentType.orEmpty().lowercase()
        when {
            "flac" in ct -> return "FLAC"
            "ape" in ct -> return "APE"
            "mpeg" in ct || "mp3" in ct -> return "MP3"
            "mp4" in ct || "m4a" in ct || "aac" in ct -> return "AAC"
            "ogg" in ct || "opus" in ct -> return "OGG"
            "wav" in ct || "pcm" in ct -> return "WAV"
        }
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".flac") -> "FLAC"
            path.endsWith(".ape") -> "APE"
            path.endsWith(".mp3") -> "MP3"
            path.endsWith(".m4a") || path.endsWith(".aac") -> "AAC"
            path.endsWith(".ogg") || path.endsWith(".opus") -> "OGG"
            path.endsWith(".wav") -> "WAV"
            else -> ""
        }
    }

    /**
     * 是否值得短等更高档：当前结果估计档位低于所选，
     * 且未完成尝试里有声明最高档高于当前估计的（未声明按可能支持所选档算）。
     * 估计为 null（估不出）不等待，避免无谓拖慢首播。
     */
    fun shouldHold(
        selected: String,
        currentTier: String?,
        pendingDeclaredMax: List<String?>,
    ): Boolean {
        if (currentTier == null) return false
        if (rank(currentTier) >= rank(selected)) return false
        return pendingDeclaredMax.any { declared ->
            rank(declared ?: selected) > rank(currentTier)
        }
    }

    /** 详情页/日志用的实际音质文案，如「320k · MP3 约 320kbps」「FLAC 无损」。 */
    fun actualLabel(estimate: Estimate, requested: String): String {
        val tier = estimate.tier
            ?: return "请求 ${DownloadQuality.label(DownloadQuality.normalize(requested))}，实际未知"
        val base = DownloadQuality.label(tier)
        return when {
            (estimate.format == "FLAC" || estimate.format == "APE") &&
                estimate.bitrateKbps > 0 ->
                "$base · ${estimate.format} 约 ${estimate.bitrateKbps}kbps"
            estimate.format == "FLAC" || estimate.format == "APE" -> base
            estimate.bitrateKbps > 0 && estimate.format.isNotBlank() ->
                "$base · ${estimate.format} 约 ${estimate.bitrateKbps}kbps"
            estimate.bitrateKbps > 0 -> "$base · 约 ${estimate.bitrateKbps}kbps"
            else -> base
        }
    }
}
