package com.mucar.player.data

/** 手动歌词纯逻辑：序列化/编辑校验/预览（不做译文）。 */
object ManualLyricLogic {

    /** 把当前歌词序列化成可编辑 LRC 文本（带时间轴写时间戳，纯文本逐行）。 */
    fun serialize(lyrics: Lyrics?): String {
        if (lyrics == null || lyrics.lines.isEmpty()) return ""
        return lyrics.lines.joinToString("\n") { line ->
            if (lyrics.synced) "[${formatTag(line.timeMs)}]${line.text}"
            else line.text
        }
    }

    fun formatTag(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val m = total / 60_000L
        val s = (total % 60_000L) / 1000L
        val cs = (total % 1000L) / 10L
        return "%02d:%02d.%02d".format(m, s, cs)
    }

    /**
     * 校验并净化编辑后的歌词文本：去译文行/空行首尾、统一换行。
     * 返回 null = 内容为空或一行有效歌词都没有。
     */
    fun normalizeEdited(raw: String): String? {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n')
            .lines()
            .filterNot { it.contains("[lang:", ignoreCase = true) }
            .map { it.trimEnd() }
            .dropWhile { it.isBlank() }
            .dropLastWhile { it.isBlank() }
        if (lines.none { it.isNotBlank() }) return null
        // 带时间戳的行至少一行有正文，或纯文本至少一行
        val hasText = lines.any { line ->
            line.replace(Regex("""\[\d{1,3}:\d{1,2}([.:]\d{1,3})?]"""), "")
                .isNotBlank()
        }
        if (!hasText) return null
        return lines.joinToString("\n")
    }

    /** 候选预览：前几行正文（去时间戳）。 */
    fun previewLines(lrc: String, max: Int = 4): List<String> =
        lrc.lines().map {
            it.replace(Regex("""\[\d{1,3}:\d{1,2}([.:]\d{1,3})?]"""), "")
                .replace(Regex("""<\d{1,3}:\d{1,2}([.:]\d{1,3})?>"""), "")
                .trim()
        }.filter { it.isNotBlank() }.take(max)

    fun lineCount(lrc: String): Int =
        lrc.lines().count { it.isNotBlank() }
}

