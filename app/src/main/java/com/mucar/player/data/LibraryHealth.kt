package com.mucar.player.data

/**
 * 曲库健康纯逻辑（无 Android 依赖，可单测）：把每首歌的
 * 封面/歌词/详情有无汇总成缺失计数与批量补全目标清单。
 * 实际探测（内嵌图/同目录 lrc/在线缓存）在 MainViewModelHealth。
 */
object LibraryHealth {

    /** 单曲探测结果。detail = 年份或流派（本地标签或在线详情）任一存在。 */
    data class SongHealth(
        val songId: Long,
        val hasCover: Boolean,
        val hasLyrics: Boolean,
        val hasDetail: Boolean,
    ) {
        val missingAny: Boolean get() = !hasCover || !hasLyrics || !hasDetail
    }

    data class Report(
        val total: Int = 0,
        val missingCoverIds: List<Long> = emptyList(),
        val missingLyricsIds: List<Long> = emptyList(),
        val missingDetailIds: List<Long> = emptyList(),
        /** 任一缺失的歌曲 id（保持曲库顺序，去重），批量补全的目标清单。 */
        val missingAnyIds: List<Long> = emptyList(),
    ) {
        val missingCover: Int get() = missingCoverIds.size
        val missingLyrics: Int get() = missingLyricsIds.size
        val missingDetail: Int get() = missingDetailIds.size
        val healthy: Int get() = total - missingAnyIds.size
    }

    fun count(items: List<SongHealth>): Report {
        // 同一首歌重复探测只算一次（后一次结果覆盖前一次）
        val byId = LinkedHashMap<Long, SongHealth>()
        items.forEach { byId[it.songId] = it }
        val all = byId.values.toList()
        return Report(
            total = all.size,
            missingCoverIds = all.filter { !it.hasCover }.map { it.songId },
            missingLyricsIds = all.filter { !it.hasLyrics }.map { it.songId },
            missingDetailIds = all.filter { !it.hasDetail }.map { it.songId },
            missingAnyIds = all.filter { it.missingAny }.map { it.songId },
        )
    }
}

/** 曲库健康扫描状态（设置页展示进度，可取消）。 */
data class LibraryHealthUi(
    val scanning: Boolean = false,
    val scanned: Int = 0,
    val total: Int = 0,
    val report: LibraryHealth.Report? = null,
    val note: String = "",
)

/** 批量补全状态：限速逐首走在线补全管线，进度/成功/失败/取消都可见。 */
data class BatchFillUi(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val filled: Int = 0,
    val failed: Int = 0,
    val currentTitle: String = "",
    val note: String = "",
)
