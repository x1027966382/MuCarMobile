package com.mucar.player.data

/**
 * 1.4.6 首页打磨的持久化：听歌日志 + 板块配置。
 * 都走 Prefs 原始字符串、按本地档案（AccountStore）隔离，
 * 与收藏 / 在线曲目目录同一套命名空间规则；纯编解码在 HomePolish.kt。
 */
object ListeningStore {

    private const val KEY = "listeningLogV1"

    @Volatile private var memory: List<ListeningLog.Slice>? = null
    @Volatile private var memoryKey: String? = null

    private fun scopedKey(): String = AccountStore.scopedKey(KEY)

    fun load(): List<ListeningLog.Slice> {
        val key = scopedKey()
        memory?.takeIf { memoryKey == key }?.let { return it }
        val slices = ListeningLog.decode(Prefs.rawString(key))
        memory = slices
        memoryKey = key
        return slices
    }

    /** 记一笔实际听歌时长并落盘，返回最新周报（调用方已节流：30 秒 / 暂停 / 切歌手时）。 */
    fun record(artist: String, ms: Long, nowMs: Long = System.currentTimeMillis()): ListeningLog.Report {
        if (ms > 0L) {
            val next = ListeningLog.addSlice(load(), nowMs, artist, ms)
            memory = next
            memoryKey = scopedKey()
            Prefs.setRawString(scopedKey(), ListeningLog.encode(next))
        }
        return report(nowMs)
    }

    fun report(nowMs: Long = System.currentTimeMillis()): ListeningLog.Report =
        ListeningLog.weeklyReport(load(), nowMs)
}

/** 首页板块显隐 / 排序配置（同样按档案隔离）。 */
object HomeSectionStore {

    private const val KEY = "homeSectionsV1"

    fun load(): List<HomeSections.Entry> =
        HomeSections.decode(Prefs.rawString(AccountStore.scopedKey(KEY)))

    fun save(entries: List<HomeSections.Entry>) {
        Prefs.setRawString(
            AccountStore.scopedKey(KEY),
            HomeSections.encode(entries),
        )
    }
}
