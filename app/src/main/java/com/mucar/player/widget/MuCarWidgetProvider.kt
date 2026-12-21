package com.mucar.player.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.RemoteViews
import androidx.media3.common.MediaItem
import com.mucar.player.MainActivity
import com.mucar.player.R
import com.mucar.player.player.PlayerHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 桌面小组件：封面 + 歌名 + 上一首/播放暂停/下一首。
 * 按钮直接操作共享的 PlayerHolder 播放器（与 App 同进程，App 存活即有效）；
 * 点歌名区域打开主界面。
 */
class MuCarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        push(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE -> runCatching {
                val p = PlayerHolder.player
                if (p.isPlaying) p.pause() else p.play()
            }
            ACTION_NEXT -> runCatching {
                val p = PlayerHolder.player
                if (p.hasNextMediaItem()) p.seekToNextMediaItem()
            }
            ACTION_PREV -> runCatching {
                val p = PlayerHolder.player
                if (p.hasPreviousMediaItem()) p.seekToPreviousMediaItem()
            }
        }
        if (intent.action in setOf(ACTION_TOGGLE, ACTION_NEXT, ACTION_PREV)) {
            push(context)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.mucar.player.WIDGET_TOGGLE"
        const val ACTION_NEXT = "com.mucar.player.WIDGET_NEXT"
        const val ACTION_PREV = "com.mucar.player.WIDGET_PREV"

        fun componentName(context: Context) =
            ComponentName(context, MuCarWidgetProvider::class.java)

        /**
         * 把当前播放状态刷到桌面所有小组件上。
         * 注意：ExoPlayer 只允许主线程访问，必须先在主线程抓状态快照，
         * 再切后台线程做封面解码，否则会抛 wrong thread 异常导致闪退。
         */
        fun push(context: Context) {
            val appContext = context.applicationContext
            val snapshot = runCatching {
                val player = PlayerHolder.player
                Snapshot(player.currentMediaItem, player.isPlaying)
            }.getOrNull()
            CoroutineScope(Dispatchers.Default).launch {
                val views = buildViews(appContext, snapshot?.item, snapshot?.playing == true)
                withContext(Dispatchers.Main) {
                    runCatching {
                        AppWidgetManager.getInstance(appContext)
                            .updateAppWidget(componentName(appContext), views)
                    }
                }
            }
        }

        private data class Snapshot(val item: MediaItem?, val playing: Boolean)

        private fun pending(context: Context, action: String, requestCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, MuCarWidgetProvider::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private suspend fun buildViews(
            context: Context,
            item: MediaItem?,
            playing: Boolean,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_mucar)

            val openApp = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            views.setOnClickPendingIntent(R.id.widget_toggle, pending(context, ACTION_TOGGLE, 11))
            views.setOnClickPendingIntent(R.id.widget_next, pending(context, ACTION_NEXT, 12))
            views.setOnClickPendingIntent(R.id.widget_prev, pending(context, ACTION_PREV, 13))

            if (item == null) {
                views.setTextViewText(R.id.widget_title, "MuCar 车载音乐")
                views.setTextViewText(R.id.widget_artist, "点开 App 开始播放")
                views.setImageViewResource(
                    R.id.widget_toggle,
                    android.R.drawable.ic_media_play,
                )
                return views
            }

            views.setTextViewText(
                R.id.widget_title,
                item.mediaMetadata.title?.toString() ?: "未知标题",
            )
            views.setTextViewText(
                R.id.widget_artist,
                item.mediaMetadata.artist?.toString() ?: "",
            )
            views.setImageViewResource(
                R.id.widget_toggle,
                if (playing) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play,
            )

            // 封面：从文件里抽内嵌图片
            val uri = item.localConfiguration?.uri
            if (uri != null) {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        val r = MediaMetadataRetriever()
                        try {
                            r.setDataSource(context, uri)
                            r.embeddedPicture?.let { bytes ->
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            }
                        } finally {
                            runCatching { r.release() }
                        }
                    }.getOrNull()
                }
                if (bmp != null) {
                    views.setImageViewBitmap(R.id.widget_art, bmp)
                }
            }
            return views
        }
    }
}
