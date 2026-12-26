package com.mucar.player.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.LruCache
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import com.google.common.collect.ImmutableList
import com.mucar.player.AppContext
import com.mucar.player.player.R
import com.mucar.player.data.Prefs
import com.mucar.player.data.XiaomiFocus

/**
 * 自己画媒体通知。
 *
 * 为什么要自己画（而不是用 media3 默认的）：
 * 1. 默认渠道是 IMPORTANCE_LOW，某些 ROM（含 HyperOS）会把媒体卡片折叠进「静默通知」，
 *    表现就是「通知栏和锁屏都看不到」；
 * 2. 要往 extras 里塞 `miui.focus.param` 让小米焦点通知 / 超级岛接管，默认 Provider 没法加；
 * 3. 顺手把封面（largeIcon）、锁屏可见性、点按回到播放页都配好。
 *
 * 出错一律回退到 media3 默认实现，保证不会因为通知画不出来把播放也拖崩。
 */
@UnstableApi
class MuCarNotificationProvider(private val context: Context) : MediaNotification.Provider {

    private val fallback: DefaultMediaNotificationProvider =
        DefaultMediaNotificationProvider.Builder(context)
            .setNotificationId(NOTIFICATION_ID)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.notif_channel_name)
            .build()
            .apply { setSmallIcon(R.drawable.ic_stat_mucar) }

    private var lastFailedArtworkKey: String? = null
    private val artCache = object : LruCache<String, Bitmap>(4 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    override fun createNotification(
        session: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        return runCatching { build(session, actionFactory) }.getOrElse {
            runCatching {
                fallback.createNotification(
                    session,
                    mediaButtonPreferences,
                    actionFactory,
                    onNotificationChangedCallback,
                )
            }.getOrThrow()
        }
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean =
        false

    // Media3 1.11 起 Provider 新增抽象方法：会话服务靠它知道通知渠道，
    // 必须与 ensureChannel() 实际创建的渠道一致。
    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
        MediaNotification.Provider.NotificationChannelInfo(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
        )

    /**
     * 不依赖 media3 内部机制的通知构建，供服务自己 startForeground 用。
     *
     * 为什么要这条路径：MediaSessionService 内部只在「它认为需要」时才把服务推进前台，
     * 一旦这个判断在某个 ROM 上没走到（播放器由 App 进程直接持有、会话没有外部 controller 等），
     * 通知就永远不会出现，而播放照常。自己 startForeground 后，卡片一定在。
     */
    fun buildStandalone(player: Player, session: MediaSession?): Notification {
        ensureChannel()
        val metadata = player.mediaMetadata
        val title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "本地音乐"
        val artist = SystemLyrics.realArtist(metadata)
        val album = SystemLyrics.realAlbum(metadata)
        val isPlaying = player.isPlaying || player.playWhenReady
        // 第二行优先显示当前歌词（这是通知栏里唯一稳定可控的一行），关掉开关或没歌词时显示歌手
        val lyric = SystemLyrics.line
        val showLyric = Prefs.lyricInNotification && !lyric.isNullOrBlank()
        val secondLine = if (showLyric) lyric!! else artist.ifBlank { "本地音乐" }
        val thirdLine = if (showLyric) artist.takeIf { it.isNotBlank() } else album.takeIf { it.isNotBlank() }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mucar)
            .setContentTitle(title)
            .setContentText(secondLine)
            .setSubText(thirdLine)
            .setContentIntent(sessionActivity(session))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setColor(0xFF9C8CFF.toInt())
            .apply {
                if (showLyric) {
                    setProgress(100, (SystemLyrics.progress * 100).toInt(), false)
                }
            }
            .addAction(broadcastAction(R.drawable.ic_notif_prev, R.string.notif_prev, PlaybackActionReceiver.ACTION_PREV, 11))
            .addAction(
                broadcastAction(
                    if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play,
                    if (isPlaying) R.string.notif_pause else R.string.notif_play,
                    PlaybackActionReceiver.ACTION_PLAY_PAUSE,
                    12,
                )
            )
            .addAction(broadcastAction(R.drawable.ic_notif_next, R.string.notif_next, PlaybackActionReceiver.ACTION_NEXT, 13))

        if (session != null) {
            runCatching {
                builder.setStyle(
                    MediaStyleNotificationHelper.MediaStyle(session).setShowActionsInCompactView(0, 1, 2)
                )
            }
        }

        loadArtwork(metadata.artworkData)?.let { builder.setLargeIcon(it) }

        if (Prefs.focusNotification && XiaomiFocus.isXiaomi() &&
            XiaomiFocus.protocolVersion(context) > 0 &&
            XiaomiFocus.hasFocusPermission(context)
        ) {
            val json = XiaomiFocus.mediaParamJson(
                ticker = when {
                    isPlaying && showLyric -> lyric!!
                    isPlaying -> "正在播放 · $title"
                    else -> "已暂停 · $title"
                },
                aodTitle = when {
                    isPlaying && showLyric -> "$title · ${lyric!!}"
                    artist.isBlank() -> title
                    else -> "$title - $artist"
                },
            )
            if (json.isNotBlank()) {
                builder.addExtras(Bundle().apply { putString("miui.focus.param", json) })
            }
        }
        return builder.build()
    }

    private fun broadcastAction(icon: Int, label: Int, action: String, code: Int): NotificationCompat.Action {
        val pi = PendingIntent.getBroadcast(
            context,
            code,
            Intent(action).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action(icon, context.getString(label), pi)
    }

    private fun build(
        session: MediaSession,
        factory: MediaNotification.ActionFactory,
    ): MediaNotification {
        ensureChannel()

        val player = session.player
        val metadata = player.mediaMetadata
        val title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "本地音乐"
        val artist = SystemLyrics.realArtist(metadata)
        val album = SystemLyrics.realAlbum(metadata)
        val isPlaying = player.isPlaying || player.playWhenReady
        val lyric = SystemLyrics.line
        val showLyric = Prefs.lyricInNotification && !lyric.isNullOrBlank()
        val secondLine = if (showLyric) lyric!! else artist.ifBlank { "本地音乐" }
        val thirdLine = if (showLyric) artist.takeIf { it.isNotBlank() } else album.takeIf { it.isNotBlank() }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mucar)
            .setContentTitle(title)
            .setContentText(secondLine)
            .setSubText(thirdLine)
            .setContentIntent(sessionActivity(session))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setColor(0xFF9C8CFF.toInt())
            .apply {
                if (showLyric) {
                    setProgress(100, (SystemLyrics.progress * 100).toInt(), false)
                }
            }

        val prev = factory.createMediaAction(
            session,
            IconCompat.createWithResource(context, R.drawable.ic_notif_prev),
            context.getString(R.string.notif_prev),
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )
        val playPause = factory.createMediaAction(
            session,
            IconCompat.createWithResource(
                context,
                if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play,
            ),
            context.getString(if (isPlaying) R.string.notif_pause else R.string.notif_play),
            Player.COMMAND_PLAY_PAUSE,
        )
        val next = factory.createMediaAction(
            session,
            IconCompat.createWithResource(context, R.drawable.ic_notif_next),
            context.getString(R.string.notif_next),
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        )
        builder.addAction(prev)
        builder.addAction(playPause)
        builder.addAction(next)

        val style = MediaStyleNotificationHelper.MediaStyle(session)
            .setShowActionsInCompactView(0, 1, 2)
        builder.setStyle(style)

        loadArtwork(metadata.artworkData)?.let { builder.setLargeIcon(it) }

        // 小米焦点通知 / 超级岛：媒体通知本身就会被系统识别为「播放器岛」，
        // 这里再补 ticker / aodTitle，让状态栏与息屏文案是人话。
        if (Prefs.focusNotification && XiaomiFocus.isXiaomi() &&
            XiaomiFocus.protocolVersion(context) > 0 &&
            XiaomiFocus.hasFocusPermission(context)
        ) {
            val json = XiaomiFocus.mediaParamJson(
                ticker = when {
                    isPlaying && showLyric -> lyric!!
                    isPlaying -> "正在播放 · $title"
                    else -> "已暂停 · $title"
                },
                aodTitle = when {
                    isPlaying && showLyric -> "$title · ${lyric!!}"
                    artist.isBlank() -> title
                    else -> "$title - $artist"
                },
            )
            if (json.isNotBlank()) {
                builder.addExtras(Bundle().apply { putString("miui.focus.param", json) })
            }
        }

        return MediaNotification(NOTIFICATION_ID, builder.build())
    }

    private fun sessionActivity(session: MediaSession?): PendingIntent =
        session?.sessionActivity ?: PendingIntent.getActivity(
            context,
            0,
            AppContext.mainActivityIntent(context).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun loadArtwork(bytes: ByteArray?): Bitmap? {
        if (bytes == null) return null
        val key = "${bytes.size}:${bytes.contentHashCode()}"
        artCache.get(key)?.let { return it }
        val bitmap = runCatching {
            com.mucar.player.data.BitmapDecode.decodeSampled(bytes, 512)
        }
            .onFailure { NotificationDiag.recordError(context, "通知封面解码失败: ${it.javaClass.simpleName}") }
            .getOrNull()
        if (bitmap == null && key != lastFailedArtworkKey) {
            lastFailedArtworkKey = key
            NotificationDiag.recordEvent(context, "通知封面不可解码: ${bytes.size}B")
        }
        return bitmap?.also { artCache.put(key, it) }
    }

    private fun ensureChannel() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            // DEFAULT 而不是 LOW：LOW 在部分 ROM 上会被折叠进「静默通知」，锁屏也不显示
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_channel_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "mucar_playback_v2"
    }
}
