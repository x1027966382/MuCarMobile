package com.mucar.player.data

import android.content.Context
import com.mucar.player.data.online.OnlineStore
import com.mucar.player.data.online.TranslationStore
import java.io.File

/**
 * 缓存管理（设置 · 网络与存储）：封面 / 歌词 / 节拍网格 / 天气四类缓存的
 * 占用统计与清理。只清可再生缓存，绝不碰用户数据：
 * - 封面只清在线下载的 online_cover 目录，用户手选封面（song_covers）不动；
 * - 歌词只剥掉 OnlineStore 缓存里的歌词字段与译文缓存，
 *   歌曲详情/命中 id 保留，清完下次播放会按需重新补歌词；
 * - 节拍网格清掉后智能混音会重新分析一次；
 * - 天气清掉后首页下次打开重新定位拉取。
 */
typealias CacheKind = CacheStats.Kind
typealias CacheStat = CacheStats.Stat

object CacheManager {

    // 类别/统计类型见 CacheStats（CacheKind/CacheStat 别名）；此处转发纯函数供 UI 一处引用
    fun summarize(entries: List<Pair<CacheKind, Long>>): List<CacheStat> = CacheStats.summarize(entries)
    fun totalBytes(stats: List<CacheStat>): Long = CacheStats.totalBytes(stats)
    fun formatBytes(bytes: Long): String = CacheStats.formatBytes(bytes)

    /** 扫描四类缓存占用（文件 IO，调用方放 IO 线程）。 */
    fun stats(context: Context): List<CacheStat> {
        val ctx = context.applicationContext
        val entries = mutableListOf<Pair<CacheKind, Long>>()
        dirFiles(File(ctx.filesDir, OnlineStore.COVER_DIR_NAME))
            .forEach { entries += CacheKind.COVER to it.length() }
        // 歌词：OnlineStore 里的歌词字段字节 + 译文缓存整表字节，按条计数
        val lyricEntries = OnlineStore.lyricsCacheEntryBytes(ctx)
        lyricEntries.forEach { entries += CacheKind.LYRICS to it }
        val transBytes = TranslationStore.cacheBytes(ctx)
        if (transBytes > 0L) entries += CacheKind.LYRICS to transBytes
        dirFiles(File(ctx.filesDir, "beatgrid"))
            .forEach { entries += CacheKind.BEATGRID to it.length() }
        val weatherBytes = WeatherStore.cacheBytes()
        if (weatherBytes > 0L) entries += CacheKind.WEATHER to weatherBytes
        return summarize(entries)
    }

    /** 清理一类缓存（文件 IO，调用方放 IO 线程）。返回是否执行。 */
    fun clear(context: Context, kind: CacheKind) {
        val ctx = context.applicationContext
        when (kind) {
            CacheKind.COVER -> {
                dirFiles(File(ctx.filesDir, OnlineStore.COVER_DIR_NAME))
                    .forEach { runCatching { it.delete() } }
                AlbumArtStore.clearMemory()
            }
            CacheKind.LYRICS -> {
                OnlineStore.clearLyricsCache(ctx)
                TranslationStore.clearCache(ctx)
            }
            CacheKind.BEATGRID -> dirFiles(File(ctx.filesDir, "beatgrid"))
                .forEach { runCatching { it.delete() } }
            CacheKind.WEATHER -> WeatherStore.clearCache()
        }
    }

    fun clearAll(context: Context) = CacheKind.entries.forEach { clear(context, it) }

    private fun dirFiles(dir: File): List<File> =
        runCatching { dir.listFiles()?.filter { it.isFile } ?: emptyList() }
            .getOrDefault(emptyList())
}
