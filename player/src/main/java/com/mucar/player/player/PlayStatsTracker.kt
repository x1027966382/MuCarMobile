package com.mucar.player.player

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.mucar.player.data.ListeningStore
import com.mucar.player.data.PlayStatsLogic
import com.mucar.player.data.PlaylistStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 进程级听歌统计（1.4.42）：挂在单例播放器上，不随 ViewModel 回收而停。
 * 此前统计在 VM ticker/监听里：退后台 VM 被回收后自动切歌的次数、
 * 最近播放、听歌时长全部漏记，是「统计不准」主因。
 *
 * 口径见 PlayStatsLogic：实际出声满 30 秒计 1 次；时长按真实时间，
 * 倍速不放大；最近/历史在真正开始出声时记（只切到不播不记）。
 */
object PlayStatsTracker {

    /** 统计落盘后自增，VM 收集后刷新首页/曲库展示。 */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private val handler = Handler(Looper.getMainLooper())
    private var attached: Player? = null

    private var currentId = 0L
    private var currentArtist = ""
    private var playedMsThisInstance = 0L
    private var counted = false
    private var recentPushed = false
    private var segmentStartElapsed = 0L
    private var segmentStartWall = 0L
    private var segmentArtist = ""
    private var currentDurationMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            val p = attached ?: return
            if (!p.isPlaying) return
            checkThreshold(p, completed = false)
            // 每 30 秒落盘一段时长：进程被杀最多丢 30 秒
            if (segmentStartElapsed > 0L &&
                SystemClock.elapsedRealtime() - segmentStartElapsed >= 30_000L
            ) {
                flushSegment(p, restart = true)
            }
            handler.postDelayed(this, 5_000L)
        }
    }

    fun attach(player: Player) {
        if (attached === player) return
        attached = player
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId?.toLongOrNull() ?: 0L
                // 同曲元数据刷新（歌词/封面 replaceMediaItem）不是新播放实例
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                    id == currentId && id != 0L
                ) {
                    updateArtist(mediaItem)
                    return
                }
                flushSegment(player, restart = false)
                checkThreshold(player, completed = false)
                currentId = id
                currentDurationMs = 0L
                playedMsThisInstance = 0L
                counted = false
                recentPushed = false
                updateArtist(mediaItem)
                if (player.isPlaying) startSegment()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    if (currentId == 0L) {
                        currentId = player.currentMediaItem?.mediaId?.toLongOrNull() ?: 0L
                        updateArtist(player.currentMediaItem)
                    }
                    pushRecentOnce()
                    startSegment()
                    handler.removeCallbacks(tick)
                    handler.postDelayed(tick, 5_000L)
                } else {
                    handler.removeCallbacks(tick)
                    flushSegment(player, restart = false)
                    checkThreshold(player, completed = false)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    flushSegment(player, restart = false)
                    checkThreshold(player, completed = true)
                }
            }
        })
        if (player.isPlaying) {
            currentId = player.currentMediaItem?.mediaId?.toLongOrNull() ?: 0L
            updateArtist(player.currentMediaItem)
            pushRecentOnce()
            startSegment()
            handler.postDelayed(tick, 5_000L)
        }
    }

    /** VM 主动刷新（下拉/暂停落盘）时调用：把当前段先落盘。 */
    fun flush() {
        val p = attached ?: return
        flushSegment(p, restart = p.isPlaying)
        checkThreshold(p, completed = false)
    }

    private fun updateArtist(item: MediaItem?) {
        val artist = item?.mediaMetadata?.artist?.toString().orEmpty()
        if (artist.isNotBlank()) currentArtist = artist
    }

    private fun pushRecentOnce() {
        if (recentPushed || currentId == 0L) return
        recentPushed = true
        PlaylistStore.pushRecent(currentId)
        PlaylistStore.pushHistory(currentId, System.currentTimeMillis())
        _revision.value++
    }

    private fun startSegment() {
        if (segmentStartElapsed != 0L) return
        segmentStartElapsed = SystemClock.elapsedRealtime()
        segmentStartWall = System.currentTimeMillis()
        segmentArtist = currentArtist
    }

    private fun flushSegment(player: Player, restart: Boolean) {
        if (segmentStartElapsed == 0L) return
        val ms = (SystemClock.elapsedRealtime() - segmentStartElapsed).coerceAtLeast(0L)
        val artist = segmentArtist
        val wall = segmentStartWall
        segmentStartElapsed = 0L
        if (ms > 0L) {
            playedMsThisInstance += ms
            // 按段开始时刻归日：跨午夜的 30 秒段不整段记到第二天
            ListeningStore.record(artist, ms, wall)
            _revision.value++
        }
        if (restart && player.isPlaying) startSegment()
    }

    private fun checkThreshold(player: Player, completed: Boolean) {
        if (counted || currentId == 0L) return
        val playingMs = if (segmentStartElapsed > 0L) {
            playedMsThisInstance +
                (SystemClock.elapsedRealtime() - segmentStartElapsed).coerceAtLeast(0L)
        } else {
            playedMsThisInstance
        }
        if (player.duration > 0L && segmentStartElapsed > 0L) currentDurationMs = player.duration
        if (PlayStatsLogic.shouldCount(playingMs, currentDurationMs, completed)) {
            counted = true
            PlaylistStore.bumpCount(currentId)
            _revision.value++
        }
    }
}
