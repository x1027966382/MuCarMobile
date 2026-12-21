package com.mucar.player.data

/**
 * 缓存分类与占用统计的纯逻辑（无 Android 依赖，可单测）；
 * 实际扫描/清理在 CacheManager。
 */
object CacheStats {

    enum class Kind(val label: String, val note: String) {
        COVER("封面缓存", "在线补全下载的专辑封面，清掉后按需重新下载"),
        LYRICS("歌词缓存", "在线歌词与译文，清掉后按需重新查询（详情与匹配记录保留）"),
        BEATGRID("节拍分析缓存", "智能混音的节拍网格，清掉后重新分析一次"),
        WEATHER("天气缓存", "首页问候天气，清掉后重新定位拉取"),
    }

    data class Stat(val kind: Kind, val bytes: Long, val count: Int)

    /** 把 (类别, 字节) 条目汇总成每类统计（缺失类别补 0，负数钳 0）。 */
    fun summarize(entries: List<Pair<Kind, Long>>): List<Stat> =
        Kind.entries.map { kind ->
            val mine = entries.filter { it.first == kind }
            Stat(kind, mine.sumOf { it.second.coerceAtLeast(0L) }, mine.size)
        }

    fun totalBytes(stats: List<Stat>): Long = stats.sumOf { it.bytes }

    /** 字节数 → 人读文本（B/KB/MB/GB，一位小数，整数不带 .0）。 */
    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = listOf("KB", "MB", "GB")
        var value = bytes.toDouble()
        var unit = "B"
        for (u in units) {
            if (value < 1024.0) break
            value /= 1024.0
            unit = u
        }
        val text = if (value >= 100 || value == value.toLong().toDouble()) {
            value.toLong().toString()
        } else {
            "%.1f".format(java.util.Locale.US, value)
        }
        return "$text $unit"
    }
}
