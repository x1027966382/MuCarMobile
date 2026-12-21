package com.mucar.player.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.mucar.player.MainActivity
import com.mucar.player.R
import com.mucar.player.data.Prefs
import com.mucar.player.data.XiaomiFocus
import java.io.File

/**
 * 通知自检：为什么通知栏 / 锁屏没有播放条，靠这个一眼看清。
 * 顺便留一份「上次真正播放时」的快照，方便远程排查。
 */
object NotificationDiag {

    private const val FILE_NAME = "notif_state.txt"
    private const val ERROR_FILE = "notif_error.txt"
    /** 守护进程的流水账：通知什么时候消失、会话什么时候被系统释放 */
    private const val EVENT_FILE = "notif_events.txt"
    const val TEST_ID = 1002
    const val FALLBACK_ID = 1003

    /** 记录一条时间线事件（通知消失 / 会话重建），只留最近 30 条 */
    @Synchronized
    fun recordEvent(context: Context, message: String) {
        runCatching {
            val f = File(context.filesDir, EVENT_FILE)
            val old = if (f.exists()) f.readLines() else emptyList()
            val line = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date()) + " " + message
            f.writeText((old + line).takeLast(30).joinToString("\n"))
        }
        com.mucar.player.data.AppLog.i("通知守护", message)
    }

    fun eventLog(context: Context): String =
        runCatching { File(context.filesDir, EVENT_FILE).readText() }.getOrDefault("")

    /** 记录一次通知链路异常（startForeground / notify 失败等），只留最近 8 条 */
    @Synchronized
    fun recordError(context: Context, message: String) {
        runCatching {
            val f = File(context.filesDir, ERROR_FILE)
            val old = if (f.exists()) f.readLines() else emptyList()
            val line = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date()) + " " + message
            f.writeText((old + line).takeLast(8).joinToString("\n"))
        }
        com.mucar.player.data.AppLog.e("通知异常", message)
    }

    fun lastError(context: Context): String =
        runCatching { File(context.filesDir, ERROR_FILE).readText() }.getOrDefault("")

    /**
     * 播放后检查媒体通知是否真的出现了：
     * - 有（且是 provider 的 1001）→ 收掉兜底通知
     * - 一条都没有 → 发兜底通知并记一笔，方便排查
     */
    fun verifyMediaNotification(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val ids = nm.activeNotifications
            .filter { it.packageName == context.packageName }
            .map { it.id }
        if (ids.contains(MuCarNotificationProvider.NOTIFICATION_ID)) {
            runCatching { nm.cancel(FALLBACK_ID) }
        } else if (ids.isEmpty() || ids == listOf(TEST_ID)) {
            postPlaybackFallback(context)
        }
        record(context)
    }

    fun record(context: Context) {
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val active = nm.activeNotifications.filter { it.packageName == context.packageName }
            val text = buildString {
                appendLine("时间: ${java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
                appendLine("通知总开关: ${nm.areNotificationsEnabled()}")
                val ch = nm.getNotificationChannel(MuCarNotificationProvider.CHANNEL_ID)
                appendLine("媒体渠道: ${ch?.let { "importance=${it.importance} 锁屏=${it.lockscreenVisibility}" } ?: "未创建"}")
                appendLine("活动通知数: ${active.size}")
                active.forEach { appendLine("  · id=${it.id} tag=${it.tag}") }
                appendLine(XiaomiFocus.statusLine(context))
            }
            File(context.filesDir, FILE_NAME).writeText(text)
        }
    }

    fun status(context: Context): String = buildString {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm == null) {
            append("拿不到 NotificationManager")
            return@buildString
        }
        appendLine("通知总开关: " + if (nm.areNotificationsEnabled()) "开" else "关 < 关着的话通知栏和锁屏都不会有")
        appendLine("媒体会话: " + if (PlayerHolder.session != null) "已创建并登记" else "未创建 < 播放服务没起来")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            appendLine("通知权限(POST_NOTIFICATIONS): " + if (granted) "已允许" else "未允许 < 必须允许")
        }
        val ch: NotificationChannel? = nm.getNotificationChannel(MuCarNotificationProvider.CHANNEL_ID)
        appendLine(
            "媒体渠道: " + when {
                ch == null -> "还没创建(先播放一首歌就会创建)"
                ch.importance == NotificationManager.IMPORTANCE_NONE -> "已被关闭(importance=NONE)< 到系统设置里打开"
                else -> "${ch.id} / importance=${ch.importance}"
            }
        )
        val active = nm.activeNotifications.filter { it.packageName == context.packageName }
        appendLine("当前活动通知: ${active.size} 条")
        appendLine()
        appendLine(XiaomiFocus.statusLine(context))
        appendLine()
        appendLine("小米侧还要确认两件事：")
        appendLine("1. 设置 -> 通知与控制中心 -> 焦点通知：总开关打开")
        appendLine("2. 同上 -> 应用通知管理 -> 本地音乐播放器 -> 焦点通知 / 锁屏通知 打开")
        val snapshot = runCatching { File(context.filesDir, FILE_NAME).readText() }.getOrNull()
        if (!snapshot.isNullOrBlank()) {
            appendLine()
            appendLine("--- 上次播放时的快照 ---")
            append(snapshot)
        }
        val err = lastError(context)
        if (err.isNotBlank()) {
            appendLine()
            appendLine("--- 通知链路异常记录 ---")
            append(err)
        }
        val events = eventLog(context)
        if (events.isNotBlank()) {
            appendLine()
            appendLine("--- 通知/会话守护记录 ---")
            append(events)
        }
    }

    /**
     * 兜底播放通知：media3 的媒体卡片没出现时（系统侧拦了、会话没起来等），
     * 至少让通知栏有一条能暂停/切歌的播放条。按钮走广播，不依赖 MediaSession。
     */
    fun postPlaybackFallback(context: Context) {
        val player = runCatching { PlayerHolder.player }.getOrNull() ?: return
        if (player.mediaItemCount == 0) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) return

        val channelId = MuCarNotificationProvider.CHANNEL_ID
        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    context.getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
            )
        }

        val metadata = player.mediaMetadata
        val title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "本地音乐"
        val artist = metadata.artist?.toString().orEmpty()
        val isPlaying = player.isPlaying || player.playWhenReady

        fun action(icon: Int, label: String, actionName: String, code: Int): NotificationCompat.Action {
            val pi = PendingIntent.getBroadcast(
                context,
                code,
                Intent(actionName).setPackage(context.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Action(icon, label, pi)
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_mucar)
            .setContentTitle(title)
            .setContentText(if (artist.isBlank()) "点击回到播放页" else artist)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(isPlaying)
            .setShowWhen(false)
            .setColor(0xFF9C8CFF.toInt())
            .addAction(
                action(
                    R.drawable.ic_notif_prev,
                    context.getString(R.string.notif_prev),
                    PlaybackActionReceiver.ACTION_PREV,
                    11,
                )
            )
            .addAction(
                action(
                    if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play,
                    context.getString(if (isPlaying) R.string.notif_pause else R.string.notif_play),
                    PlaybackActionReceiver.ACTION_PLAY_PAUSE,
                    12,
                )
            )
            .addAction(
                action(
                    R.drawable.ic_notif_next,
                    context.getString(R.string.notif_next),
                    PlaybackActionReceiver.ACTION_NEXT,
                    13,
                )
            )

        // 能拿到媒体会话就套 MediaStyle（锁屏会当成媒体卡片），拿不到就退回普通通知
        val session = PlayerHolder.session
        if (session != null) {
            runCatching {
                builder.setStyle(
                    androidx.media3.session.MediaStyleNotificationHelper.MediaStyle(session)
                        .setShowActionsInCompactView(0, 1, 2)
                )
            }
        }

        if (Prefs.focusNotification && XiaomiFocus.isXiaomi()) {
            val json = XiaomiFocus.mediaParamJson(
                ticker = if (isPlaying) "正在播放 · $title" else "已暂停 · $title",
                aodTitle = if (artist.isBlank()) title else "$title - $artist",
            )
            if (json.isNotBlank()) {
                builder.addExtras(Bundle().apply { putString("miui.focus.param", json) })
            }
        }

        runCatching { nm.notify(FALLBACK_ID, builder.build()) }
    }

    /** 发一条测试通知：能弹出来说明通知链路本身没问题，问题在媒体会话或系统侧设置 */
    fun postTest(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val channelId = MuCarNotificationProvider.CHANNEL_ID
        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    context.getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
            )
        }
        val pi = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_mucar)
            .setContentTitle("测试通知：通知链路正常")
            .setContentText("如果这条能看到，说明通知权限和渠道没问题，问题在媒体会话或系统侧设置")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(0xFF9C8CFF.toInt())
        if (Prefs.focusNotification && XiaomiFocus.isXiaomi()) {
            val json = XiaomiFocus.mediaParamJson("MuMusic 测试通知", "MuMusic · 超级岛测试")
            if (json.isNotBlank()) {
                builder.addExtras(Bundle().apply { putString("miui.focus.param", json) })
            }
        }
        runCatching { nm.notify(TEST_ID, builder.build()) }
    }
}
