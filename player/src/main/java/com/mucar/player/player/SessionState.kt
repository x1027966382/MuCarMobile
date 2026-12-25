package com.mucar.player.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.mucar.player.data.MusicRepository
import com.mucar.player.data.Prefs
import com.mucar.player.data.toMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「上次播放到哪儿」的落盘与还原。
 *
 * 场景：用户把 App 从最近任务里划掉、或者澎湃 OS 在后台把进程回收了。
 * 以前重新打开就是一片空白（队列、进度、通知栏全没了），现在：
 *
 * 1. 播放器每次切歌 / 暂停 / 每 5 秒把「队列 id + 当前第几首 + 进度」写进 SharedPreferences；
 * 2. 重新打开 App 时，等曲库加载完再按 id 换回 Song，重建队列并 prepare 成**暂停态**，
 *    所以进 App 就能看到退出前那首歌，按一下播放从原位置继续；
 * 3. 系统侧（蓝牙耳机 / 车机按下播放、系统的媒体恢复卡片）走 media3 的
 *    `onPlaybackResumption` 通道，同样从这份快照恢复，见 [PlaybackService]。
 *
 * 只存 id 不存整条 MediaItem：歌曲信息（专辑、封面）变了也不会错位，
 * 队列再长也只是几 KB 的字符串。
 */
object SessionState {

    private var lastSavedAt = 0L

    /** 把播放器当前队列落盘。force=true 时不看节流（切歌、暂停、退出前必写） */
    fun save(player: Player?, force: Boolean = false) {
        if (player == null) return
        val count = runCatching { player.mediaItemCount }.getOrDefault(0)
        if (count == 0) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastSavedAt < 4_000L) return
        lastSavedAt = now
        runCatching {
            val ids = ArrayList<Long>(count)
            for (i in 0 until count) {
                val id = player.getMediaItemAt(i).mediaId.toLongOrNull()
                if (id != null) ids += id
            }
            if (ids.isEmpty()) return
            Prefs.saveSession(
                ids = ids,
                index = player.currentMediaItemIndex,
                position = player.currentPosition.coerceAtLeast(0L),
                playing = player.isPlaying,
                // 3.4.13：随机 / 循环模式随快照一起落盘，重开时恢复。
                shuffle = player.shuffleModeEnabled,
                repeat = player.repeatMode,
            )
        }
    }

    /**
     * 按快照重建队列。曲库是 MediaStore 查出来的，可能比较慢，所以放在 IO 线程。
     * 返回 (队列, 起始下标)，没有可恢复的内容时返回 null。
     */
    suspend fun restoreItems(context: Context): Pair<List<MediaItem>, Int>? = withContext(Dispatchers.IO) {
        val saved = Prefs.loadSession() ?: return@withContext null
        val songs = runCatching { MusicRepository(context.applicationContext).loadSongs() }
            .getOrDefault(emptyList())
        val online = com.mucar.player.data.online.OnlineTrackStore.load()
        val all = (songs + online).distinctBy { it.id }
        if (all.isEmpty()) return@withContext null
        val byId = all.associateBy { it.id }
        var picked = saved.ids.mapNotNull { byId[it] }
        // 3.4.12：旧版硬截断的 600 首快照，用全量曲库重建，避免系统恢复也只有 600 首。
        // 混排队列（含在线负 id）不走这条，否则在线曲会被全量本地曲库冲掉。
        if (saved.ids.size == 600 && songs.size > 600 && saved.ids.all { it > 0 }) picked = songs
        if (picked.isEmpty()) return@withContext null
        // 3.4.9：按歌曲 id 定位退出前那一首，队列里有歌被删时 index 会错位。
        val bySongId = picked.indexOfFirst { it.id == saved.currentId }
        val index = if (bySongId >= 0) bySongId else saved.index.coerceIn(0, picked.lastIndex)
        picked.map { song ->
            val ref = com.mucar.player.data.online.OnlineTrack.refOf(song)
            if (ref == null) {
                song.toMediaItem(com.mucar.player.data.online.OnlineStore.coverFile(context, song.id))
            } else {
                androidx.media3.common.MediaItem.Builder()
                    .setUri(song.uri)
                    .setMediaId(song.id.toString())
                    .setMediaMetadata(
                        androidx.media3.common.MediaMetadata.Builder()
                            .setTitle(song.title).setArtist(song.artist)
                            .setAlbumTitle(song.album).setAlbumArtist(song.artist)
                            .setArtworkUri(ref.coverUrl?.let { android.net.Uri.parse(it) })
                            .setIsBrowsable(false).setIsPlayable(true).build()
                    ).build()
            }
        } to index
    }
}
