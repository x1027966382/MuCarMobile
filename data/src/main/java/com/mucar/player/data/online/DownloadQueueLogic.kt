package com.mucar.player.data.online

/** 下载队列状态。Paused 的 .part 残片保留，继续时走 Range 断点续传（服务器不支持则整首重下）。 */
enum class DownloadStatus { Queued, Running, Paused, Failed, Done, Cancelled }

data class DownloadTask(
    val id: String,
    /** source|songId，与搜索页 downloadingKeys 同格式 */
    val key: String,
    val title: String,
    val artist: String,
    val quality: String,
    val status: DownloadStatus = DownloadStatus.Queued,
    val progress: Float = 0f,
    val error: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    /** OnlineTrack.encode 的在线曲目引用，持久化恢复队列用 */
    val onlineUri: String = "",
) {
    val isActive: Boolean get() = status == DownloadStatus.Queued || status == DownloadStatus.Running
    val statusLabel: String get() = when (status) {
        DownloadStatus.Queued -> "排队中"
        DownloadStatus.Running -> "下载中 ${(progress * 100).toInt()}%"
        DownloadStatus.Paused -> "已暂停"
        DownloadStatus.Failed -> "失败"
        DownloadStatus.Done -> "已完成"
        DownloadStatus.Cancelled -> "已取消"
    }
}

/** 队列纯逻辑（可单测）：并发归一、调度选取、状态迁移合法性、断点续传决策。 */
object DownloadQueueLogic {
    const val MIN_CONCURRENCY = 1
    const val MAX_CONCURRENCY = 5
    const val DEFAULT_CONCURRENCY = 2

    fun normalizeConcurrency(v: Int): Int = v.coerceIn(MIN_CONCURRENCY, MAX_CONCURRENCY)

    /** 还能再启动几个排队任务（按入队顺序取 id）。 */
    fun nextRunnable(tasks: List<DownloadTask>, concurrency: Int): List<String> {
        val running = tasks.count { it.status == DownloadStatus.Running }
        val slots = (normalizeConcurrency(concurrency) - running).coerceAtLeast(0)
        if (slots == 0) return emptyList()
        return tasks.filter { it.status == DownloadStatus.Queued }
            .sortedBy { it.createdAt }.take(slots).map { it.id }
    }

    fun canPause(s: DownloadStatus): Boolean =
        s == DownloadStatus.Queued || s == DownloadStatus.Running
    fun canResume(s: DownloadStatus): Boolean = s == DownloadStatus.Paused
    fun canRetry(s: DownloadStatus): Boolean =
        s == DownloadStatus.Failed || s == DownloadStatus.Cancelled || s == DownloadStatus.Paused
    fun canCancel(s: DownloadStatus): Boolean =
        s == DownloadStatus.Queued || s == DownloadStatus.Running ||
            s == DownloadStatus.Paused || s == DownloadStatus.Failed

    enum class ResumeMode { Fresh, Append, Restart }

    /**
     * 断点续传决策：无残片=全新下；残片音质与本次解析音质不同=丢弃重下（防拼错文件）；
     * 服务器回 206=追加；回 200=不支持 Range，截断重下。
     */
    fun resumeMode(partBytes: Long, partQuality: String?, quality: String, httpCode: Int): ResumeMode = when {
        partBytes <= 0L -> ResumeMode.Fresh
        !partQuality.isNullOrBlank() && partQuality != quality -> ResumeMode.Restart
        httpCode == 206 -> ResumeMode.Append
        else -> ResumeMode.Restart
    }

    /** 进程重启后恢复：下载中被打断的变已暂停（可继续续传），排队中保持排队自动续跑。 */
    fun restoredStatus(s: DownloadStatus): DownloadStatus =
        if (s == DownloadStatus.Running) DownloadStatus.Paused else s
}

