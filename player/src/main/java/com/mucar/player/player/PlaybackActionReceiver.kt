package com.mucar.player.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 兼容通知上的按钮（上一首/播放暂停/下一首）。
 * 只在系统没能显示 media3 的媒体卡片时，作为兜底通知的点击入口。
 */
class PlaybackActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 通知按钮按下时，把耳机那边还挂着的延迟单击作废，别互相打
        MediaButtons.cancelPending()
        val player = runCatching { PlayerHolder.player }.getOrNull() ?: return
        when (intent.action) {
            ACTION_PLAY_PAUSE -> if (player.isPlaying) player.pause() else player.play()
            ACTION_NEXT -> {
                if (player.hasNextMediaItem()) player.seekToNextMediaItem() else player.seekTo(0, 0L)
            }
            ACTION_PREV -> {
                if (player.currentPosition > 3000L) player.seekTo(0L)
                else if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
                else player.seekTo(0L)
            }
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.mucar.player.action.PLAY_PAUSE"
        const val ACTION_NEXT = "com.mucar.player.action.NEXT"
        const val ACTION_PREV = "com.mucar.player.action.PREV"
    }
}
