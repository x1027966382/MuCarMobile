package com.mucar.player.data

/**
 * 「继续播放」会话解析（纯逻辑，无 Android 依赖，可单测）。
 *
 * 输入是 Prefs 里存的上次队列快照（歌曲 id 串 + 下标 + 当前歌曲 id + 进度），
 * 输出是换算到当前曲库后的可播放队列与定位。启动恢复与首页「继续播放」卡共用同一套换算，
 * 避免两处各写一份、删歌/旧快照时行为不一致。
 */
object SessionResume {

    data class Resolved(
        val queue: List<Song>,
        val index: Int,
        val positionMs: Long,
    ) {
        val song: Song get() = queue[index]
    }

    /**
     * @param savedIds 快照里的队列 id 顺序
     * @param savedIndex 快照保存时的下标（仅作兜底）
     * @param currentId 退出前正在播的歌曲 id（优先按它定位，删歌后下标会错位）
     * @param positionMs 保存的进度
     * @param library 当前曲库
     * @return 曲库为空、快照为空或队列歌曲已全部不在库中时返回 null
     */
    fun resolve(
        savedIds: List<Long>,
        savedIndex: Int,
        currentId: Long,
        positionMs: Long,
        library: List<Song>,
    ): Resolved? {
        if (savedIds.isEmpty() || library.isEmpty()) return null
        val byId = library.associateBy { it.id }
        var queue = savedIds.mapNotNull { byId[it] }
        // 旧版本把队列硬截断到 600 首：曲库远大于快照且快照正好 600 时，
        // 用全量曲库重建队列，再按 currentId 定位，避免恢复出残缺队列。
        if (savedIds.size == LEGACY_TRUNCATED_QUEUE && library.size > LEGACY_TRUNCATED_QUEUE) {
            queue = library
        }
        if (queue.isEmpty()) return null
        val bySongId = queue.indexOfFirst { it.id == currentId }
        val index = if (bySongId >= 0) bySongId else savedIndex.coerceIn(0, queue.lastIndex)
        val position = positionMs.coerceIn(0L, queue[index].durationMs.coerceAtLeast(0L))
        return Resolved(queue = queue, index = index, positionMs = position)
    }

    /** 首页继续播放卡是否展示：有可恢复会话且当前没在播放（播放中迷你条已承担入口）。 */
    fun shouldShowContinue(hasResume: Boolean, isPlaying: Boolean): Boolean =
        hasResume && !isPlaying

    /**
     * UI 层「正在播放」判定：真出声，或已按下播放正缓冲（playWhenReady）。
     * 只看 ExoPlayer.isPlaying 时，缓冲期 UI 会误报暂停（继续播放卡冒出来、
     * 迷你条显示播放键）；播完/未准备时 playWhenReady 可能仍为 true，必须排除。
     */
    fun isEffectivelyPlaying(
        isPlaying: Boolean,
        playWhenReady: Boolean,
        endedOrIdle: Boolean,
    ): Boolean = isPlaying || (playWhenReady && !endedOrIdle)

    private const val LEGACY_TRUNCATED_QUEUE = 600
}

/** 首页「继续播放」卡的展示数据（由 ViewModel 从 Prefs 快照 + 曲库换算）。 */
data class ContinueSession(
    val song: Song,
    val positionMs: Long,
    val queueSize: Int,
    val index: Int,
)
