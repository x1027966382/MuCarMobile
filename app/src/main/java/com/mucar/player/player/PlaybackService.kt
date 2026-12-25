package com.mucar.player.player

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.view.KeyEvent
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.mucar.player.MainActivity
import com.mucar.player.data.Prefs
import com.mucar.player.widget.MuCarWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 媒体会话服务：负责通知栏卡片、状态栏媒体控制、锁屏播放条、蓝牙/车机按键、后台播放、恢复上次播放。
 *
 * ## 通知为什么反复消失（1.8.2 查 media3 1.5.1 源码后确认）
 *
 * `MediaSessionService` 的通知链只跟「登记进服务的会话」走。`addSession()` 之后，
 * media3 会为这个会话**偷偷建一条内部 MediaController**（MediaNotificationManager.addSession →
 * MediaController.Builder(...).buildAsync()，带 connectionHints），然后用它来判断：
 *
 * ```java
 * // MediaNotificationManager.updateNotification()
 * if (!isSessionAdded(session) || !shouldShowNotification(session)) {
 *     maybeStopForegroundService(removeNotifications = true);   // ← 直接把通知 cancel 掉
 *     return;
 * }
 * // 只有 controller != null && controller.getPlayWhenReady() && 状态是 READY/BUFFERING
 * // 才会 startForeground，否则 stopForeground(STOP_FOREGROUND_DETACH)
 * ```
 *
 * 而 `MediaControllerListener.onDisconnected()` 里写着：
 * `if (isSessionAdded(session)) removeSession(session);`
 *
 * 也就是说：**这条内部 controller 只要断一次（澎湃 OS 抢占多媒体会话、系统回收 binder、
 * 会话被替换），media3 就会把会话从服务里摘掉，之后每次刷新通知都走
 * 「cancel 通知 + 退出前台」分支 —— 通知栏、锁屏播放条、车机 AVRCP 元数据一起消失，
 * 而播放本身还正常。** 这正是 1.7.4 看起来好了、1.8.1 又「全都没了」的原因：
 * 老代码只在 onCreate 里 addSession 一次，被摘掉之后永远不会再登记回来。
 *
 * 所以守护每 2 秒做三件事（顺序不能换）：
 * 1. 会话被移出服务 → `addSession(session)` 重新登记，再 `onUpdateNotification()` 让它重画；
 * 2. 前台服务被 detach → 自己 startForeground 补一次（10 秒退避，避免频繁重画）；
 * 3. 通知真的不在系统里 → 用同一个 id 补发一条。
 *
 * 会话对象本身不再随便重建：`release()` 旧会话会让它的内部 controller 走 onDisconnected，
 * 反而把新会话的通知一起 cancel 掉（1.8.1 的守护就踩了这个坑）。
 */
@UnstableApi
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibraryService.MediaLibrarySession? = null
    private val provider by lazy { MuCarNotificationProvider(this) }
    private var lastPushAt = 0L
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    /** 上一次同步给桌面小组件的 mediaId（歌词刷新不动小组件） */
    private var lastWidgetMediaId = ""
    /** 上一次「会话被摘掉后重新登记」的次数，连续成功会被清零 */
    private var sessionReadds = 0
    /** 上一次自己补前台的时间（毫秒），用来做退避 */
    private var lastForegroundFixAt = 0L
    /** 后台/锁屏歌词驱动：ViewModel 销毁后由服务持续喂歌词给系统；最近一次喂入行用于去重 */
    private var lyricLoopJob: kotlinx.coroutines.Job? = null
    private var lastFedLine: String? = null
    private var lastFedProgressBucket = -1
    private var lastLyricMediaId = ""
    /** 后台提升前台被系统拒绝过（Android 12+）：置位后停止重试，避免每 10 秒刷一条错误；播放恢复时重置 */
    private var bgPromoteBlocked = false
    private var lastKnownPresent = true
    private var notifyChecked = false
    private var missingStreak = 0
    private var lastMissingRepostAt = 0L

    private val guardHandler = Handler(Looper.getMainLooper())
    private var lastPluginEvictAt = 0L

    private val guardTick = object : Runnable {
        override fun run() {
            runCatching { guardOnce() }
            // 自适应守护间隔（1.4.30 省电）：播放中 4s 查一次通知/会话；
            // 暂停时通知不消失也无妨，15s 一次。原固定 2s 全天候空转。
            val playing = PlayerHolder.playerOrNull?.isPlaying == true
            guardHandler.postDelayed(this, if (playing) 4_000L else 15_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instanceRef = java.lang.ref.WeakReference(this)
        SystemLyrics.attach(this)
        val player = PlayerHolder.init(this)

        // 通知栏卡片：自己画（渠道 IMPORTANCE_DEFAULT + 封面 + 小米焦点通知参数）
        setMediaNotificationProvider(provider)

        session = createSession(player)
        PlayerHolder.session = session

        // ★ 把会话登记进服务。没有这一行，media3 的通知管理器根本不知道有这个会话，
        // 通知永远不会出现（UI 是同进程直连 ExoPlayer，没有 controller 来触发 onGetSession）。
        session?.let { addSession(it) }

        // 系统拒绝前台服务提升时（Android 12+ 后台限制），media3 只回调这里，不抛给调用方
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() {
                NotificationDiag.recordError(
                    this@PlaybackService,
                    "系统拒绝前台服务提升(ForegroundServiceStartNotAllowed)，已降级为普通通知",
                )
            }
        })

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(
                mediaItem: androidx.media3.common.MediaItem?,
                reason: Int,
            ) {
                // 歌词同步会不停 replaceMediaItem 刷新元数据，也会走到这里；
                // mediaId 没变就不算换歌，别每次都重建桌面小组件（要读文件解封面，很费）
                val id = mediaItem?.mediaId.orEmpty()
                if (id != lastLyricMediaId) {
                    // 切歌立刻撤掉上一首歌词，避免新歌配旧词（歌词加载完会重新喂）
                    lastLyricMediaId = id
                    lastFedLine = null
                    lastFedProgressBucket = -1
                    if (LyricHolder.songId.toString() != id) {
                        // 撤旧词 + 还原当前项可能残留的上次歌词元数据（回播旧曲污染）
                        SystemLyrics.clearAndRestore(this@PlaybackService)
                    }
                }
                if (id != lastWidgetMediaId) {
                    lastWidgetMediaId = id
                    MuCarWidgetProvider.push(this@PlaybackService)
                }
                // 真切歌才落盘+强刷通知；歌词 replaceMediaItem（PLAYLIST_CHANGED）
                // 每句都会走这里，无条件 save/push 会造成落盘与通知风暴。
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    SessionState.save(PlayerHolder.playerOrNull, force = true)
                    pushNotification(force = true)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) bgPromoteBlocked = false
                AudioRouteMonitor.onPlayStateChanged(isPlaying)
                MuCarWidgetProvider.push(this@PlaybackService)
                SessionState.save(PlayerHolder.playerOrNull, force = true)
                pushNotification(force = true)
                if (isPlaying && !notifyChecked) {
                    notifyChecked = true
                    Handler(mainLooper).postDelayed({ checkNotificationVisible() }, 2500)
                }
            }

            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                // 这里不动桌面小组件：歌词同步每换一句都会触发，重建 RemoteViews 太浪费
                pushNotification()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) pushNotification(force = true)
            }
        })

        pushNotification(force = true)

        // 歌曲之间的交叉淡入淡出：跟着播放服务走，App 退到后台、锁屏也照样衔接
        // （不能挂在 ViewModel 上，任务被划掉时 VM 会销毁，正在跑的歌就没法淡入了）
        CrossfadeEngine.attach(this)

        // 蓝牙 / 车机走人自动暂停、回来自动继续（ExoPlayer 的 becoming-noisy 只是被动广播，
        // 有些车机熄火根本不发）
        AudioRouteMonitor.attach(this)

        guardHandler.removeCallbacks(guardTick)
        guardHandler.postDelayed(guardTick, 2000L)

        startLyricLoop()
    }

    /**
     * 服务侧歌词驱动循环：每 250ms 按播放位置算当前行+逐字进度，喂给 SystemLyrics。
     * 放在服务（而非 ViewModel）里，是为了 App 退后台/锁屏/杀进程后锁屏歌词仍继续刷新——
     * 手机端 ViewModel 随 Activity 销毁会停摆。播放停止时空转（lineAt 返回 null 不写）。
     */
    private fun startLyricLoop() {
        lyricLoopJob?.cancel()
        lyricLoopJob = scope.launch {
            while (true) {
                // 暂停时歌词行不变，1s 醒一次足够（1.4.30 省电）；播放中 250ms 保逐字进度
                val playingNow = runCatching { session?.player?.isPlaying }.getOrNull() == true
                kotlinx.coroutines.delay(if (playingNow) 250L else 1_000L)
                val p = runCatching { session?.player }.getOrNull() ?: continue
                if (p.mediaItemCount == 0) continue
                // 三开关全关：清一次后直接跳过，不再每句 restore
                if (!com.mucar.player.data.Prefs.lyricInNotification &&
                    !com.mucar.player.data.Prefs.lyricReplaceArtist &&
                    !com.mucar.player.data.Prefs.lyricToBluetooth
                ) {
                    if (SystemLyrics.line != null) {
                        SystemLyrics.clearAndRestore(this@PlaybackService)
                        lastFedLine = null
                    }
                    continue
                }
                val mediaId = p.currentMediaItem?.mediaId.orEmpty()
                // 防串歌：歌词源不属于当前曲目时不喂（切歌后新歌词还没加载完）
                if (LyricHolder.songId.toString() != mediaId) continue
                val state = LyricHolder.stateAt(p.currentPosition)
                val line = state?.line
                // 逐字进度按 5% 分桶，避免每 250ms 都刷通知
                val bucket = ((state?.progress ?: 0f) * 20).toInt()
                if (line != lastFedLine || (p.isPlaying && bucket != lastFedProgressBucket)) {
                    SystemLyrics.updateState(
                        this@PlaybackService, line,
                        state?.progress ?: 0f, state?.nextLine,
                    )
                    lastFedLine = line
                    lastFedProgressBucket = bucket
                }
            }
        }
    }

    private fun createSession(player: Player): MediaLibraryService.MediaLibrarySession {
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return MediaLibrarySession.Builder(this, player, SessionCallback())
            .setSessionActivity(sessionActivity)
            .build()
    }

    /**
     * 每 2 秒一次的健康检查。三件事按顺序做：
     * 会话没登记回来 → 登记；前台被摘 → 补；通知没了 → 重发。
     */
    private fun guardOnce() {
        // 插件常驻实例闲置回收（1.4.30 省电）：每分钟扫一次，5 分钟没用
        // 的 QuickJS 实例关掉释放内存/线程；下次用时懒重建（官方也是常驻，
        // 但 24 个混淆插件实例全留着对内存和后台唤醒不友好）。
        val nowMs = android.os.SystemClock.elapsedRealtime()
        if (nowMs - lastPluginEvictAt > 60_000L) {
            lastPluginEvictAt = nowMs
            runCatching {
                com.mucar.player.data.online.MusicFreeHost.evictIdleResidents()
            }
        }
        val player = PlayerHolder.playerOrNull ?: return
        if (player.mediaItemCount == 0) return

        val s = session
        val alive = s != null && runCatching { s.player === player }.getOrDefault(false)
        if (!alive) {
            rebuildSession(player)
            return
        }
        val session0 = s!!

        // ① 最关键：会话被 media3 自己摘掉（内部 controller 断开）→ 通知链从此静默
        val added = runCatching { isSessionAdded(session0) }.getOrDefault(true)
        if (!added) {
            if (sessionReadds >= 30) return
            sessionReadds++
            val ok = runCatching { addSession(session0) }.isSuccess
            NotificationDiag.recordEvent(
                this,
                if (ok) "会话被系统移出服务，已重新登记" else "会话重新登记失败(第 ${sessionReadds} 次)",
            )
            if (ok) {
                runCatching { onUpdateNotification(session0, false) }
                pushNotification(force = true)
            }
            return
        }
        sessionReadds = 0

        // ② 前台服务被 detach：Android 12+ 在后台不允许再次提升，失败就算了（只记一次）
        val now = android.os.SystemClock.elapsedRealtime()
        if (!isPlaybackOngoing() && !bgPromoteBlocked && now - lastForegroundFixAt > 10_000L) {
            promoteForeground()
        }

        // ③ 通知不在系统里 → 补发
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val present = runCatching {
            nm.activeNotifications.any {
                it.packageName == packageName && it.id == MuCarNotificationProvider.NOTIFICATION_ID
            }
        }.getOrDefault(true)
        if (present) {
            missingStreak = 0
            if (!lastKnownPresent) {
                lastKnownPresent = true
                NotificationDiag.recordEvent(this, "播放通知已恢复")
            }
            return
        }
        if (lastKnownPresent) {
            lastKnownPresent = false
            NotificationDiag.recordEvent(this, "播放通知从系统里消失了(${stateSummary(nm)})")
        }
        // 连续两次（4 秒）都查不到才补，且 6 秒最多补一次：
        // 个别 ROM 的 activeNotifications 会短暂少报，别为它每 2 秒重发一条通知。
        missingStreak++
        if (missingStreak < 2) return
        if (now - lastMissingRepostAt < 6_000L) return
        lastMissingRepostAt = now
        pushNotification(force = true)
    }

    /** 会话真的没了（被 release / 换了 player）才重建。这条路很少走，走了就重新登记一次 */
    private fun rebuildSession(player: Player) {
        if (sessionReadds >= 30) return
        sessionReadds++
        NotificationDiag.recordEvent(this, "媒体会话失效，重建(第 ${sessionReadds} 次)")
        runCatching {
            session?.let { old ->
                runCatching { removeSession(old) }
                runCatching { old.release() }
            }
            val fresh = createSession(player)
            session = fresh
            PlayerHolder.session = fresh
            addSession(fresh)
        }.onFailure {
            NotificationDiag.recordEvent(this, "重建会话失败: ${it.javaClass.simpleName}: ${it.message}")
        }
        pushNotification(force = true)
    }

    private fun stateSummary(nm: NotificationManager): String {
        val channel = nm.getNotificationChannel(MuCarNotificationProvider.CHANNEL_ID)
        return buildString {
            append("通知开关=").append(if (nm.areNotificationsEnabled()) "开" else "关")
            append(", 渠道=").append(channel?.importance ?: "未创建")
            append(", 会话已登记=").append(runCatching { session?.let { isSessionAdded(it) } ?: false }.getOrDefault(false))
            append(", 前台=").append(isPlaybackOngoing())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        // startForegroundService 启动后必须在 5 秒内 startForeground，这里立刻做；
        // 没有任何歌曲时直接退出，避免空转一条常驻通知
        if ((session?.player?.mediaItemCount ?: 0) > 0) {
            pushNotification(force = true)
        } else {
            stopSelf()
        }
        return result
    }

    /**
     * 主动把服务推进前台并刷新通知。
     * Media3 自己也会发同 ID 通知，内容一致，谁后发谁生效，不会出现两条。
     */
    private fun pushNotification(force: Boolean = false) {
        val s = session ?: return
        val p = runCatching { s.player }.getOrNull() ?: return
        if (p.mediaItemCount == 0) return
        // 通知权限被拒绝时仍须按时调用 startForeground；系统会处理前台服务通知的展示。
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastPushAt < 400) return
        lastPushAt = now

        val notification = buildNotification(p, s) ?: return
        // 前台状态先自己兜一次：只要队列里有歌就保持前台，
        // 否则 Android 12+ 里服务一旦进后台就可能被回收，通知跟着消失。
        if (!isPlaybackOngoing() && !bgPromoteBlocked && (force || now - lastForegroundFixAt > 5_000L)) {
            promoteForeground(notification)
        }
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(MuCarNotificationProvider.NOTIFICATION_ID, notification)
        }.onFailure {
            NotificationDiag.recordError(this, "notify 失败: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun buildNotification(p: Player, s: MediaSession): android.app.Notification? =
        runCatching { provider.buildStandalone(p, s) }.getOrElse {
            NotificationDiag.recordError(this, "构建通知失败: ${it.javaClass.simpleName}: ${it.message}")
            null
        }

    private fun promoteForeground(notification: android.app.Notification? = null) {
        val s = session ?: return
        val n = notification ?: buildNotification(s.player, s) ?: return
        lastForegroundFixAt = android.os.SystemClock.elapsedRealtime()
        runCatching {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, MuCarNotificationProvider.NOTIFICATION_ID, n, type)
        }.onFailure {
            if (it.javaClass.simpleName == "ForegroundServiceStartNotAllowedException") {
                bgPromoteBlocked = true
                NotificationDiag.recordEvent(
                    this,
                    "后台暂停时无法提升前台服务(Android 12+ 系统限制)，已停止重试；播放恢复后自动重置",
                )
            } else {
                NotificationDiag.recordError(this, "startForeground 失败: ${it.javaClass.simpleName}: ${it.message}")
            }
        }
    }

    /**
     * 通知到底有没有出现在系统里？没有就当场说清楚原因，并把结果写进自检。
     */
    private fun checkNotificationVisible() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val shown = nm.activeNotifications.any {
            it.packageName == packageName && it.id == MuCarNotificationProvider.NOTIFICATION_ID
        }
        if (shown) return

        val reason = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                "通知权限没给(设置里打开'允许通知')"
            !nm.areNotificationsEnabled() -> "系统里本应用的通知总开关是关的"
            nm.getNotificationChannel(MuCarNotificationProvider.CHANNEL_ID)?.importance ==
                NotificationManager.IMPORTANCE_NONE -> "播放通知渠道被关掉了"
            else -> "通知已经提交，但系统没展示(ROM 层拦了媒体通知)"
        }
        NotificationDiag.recordError(this, "通知未出现：$reason")
        runCatching { NotificationDiag.postPlaybackFallback(this) }
        runCatching {
            android.widget.Toast.makeText(this, "播放通知没显示：$reason", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 默认实现就会接受所有连接（通知栏、锁屏、蓝牙、车机）。
     * 这里补上 `onPlaybackResumption`：进程被杀之后，蓝牙耳机/车机按播放、
     * 或者系统媒体恢复卡片，能按上次的快照把队列重新拉起来。
     */
    private inner class SessionCallback : MediaLibraryService.MediaLibrarySession.Callback {

        /**
         * 耳机线控 / 蓝牙 AVRCP / 车机方向盘键。
         *
         * media3 会先问这里，返回 true 就不再走它自己的那套（它的双击只在「没有通知 controller」
         * 时才变成下一首，而且没有三击）。详见 [MediaButtons] 的类注释。
         */
        override fun onMediaButtonEvent(
            mediaSession: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val event = runCatching {
                androidx.core.content.IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_KEY_EVENT,
                    KeyEvent::class.java,
                )
            }.getOrNull() ?: return false
            return runCatching { MediaButtons.handle(this@PlaybackService, event) }
                .getOrDefault(false)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // 进程还活着、队列还在：直接给当前状态
            val live = PlayerHolder.playerOrNull
            if (live != null && live.mediaItemCount > 0) {
                val items = (0 until live.mediaItemCount).map { live.getMediaItemAt(it) }
                return Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(
                        items,
                        live.currentMediaItemIndex,
                        live.currentPosition.coerceAtLeast(0L),
                    )
                )
            }
            // 进程被回收过：从落盘的快照重建（要查 MediaStore，放后台）
            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            val saved = Prefs.loadSession()
            val startPos = saved?.position ?: 0L
            scope.launch {
                // 3.4.13：系统恢复（蓝牙 / 车机按播放键）同样还原随机 / 循环。
                // setMediaItems 不会重置这两个模式，先写进 player 即可。
                if (saved != null) {
                    runCatching {
                        PlayerHolder.playerOrNull?.let { p ->
                            p.repeatMode = com.mucar.player.data.PlayMode.normalize(saved.repeat)
                            p.shuffleModeEnabled = saved.shuffle
                        }
                    }
                }
                val restored = runCatching { SessionState.restoreItems(this@PlaybackService) }.getOrNull()
                val value = if (restored == null) {
                    MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L)
                } else {
                    MediaSession.MediaItemsWithStartPosition(restored.first, restored.second, startPos)
                }
                future.set(value)
            }
            return future
        }

        /**
         * Android Auto / 系统媒体浏览器点了一首歌。
         *
         * 我们的曲库节点（[MusicLibraryProvider]）已经给每条 MediaItem 配好完整可播的
         * MediaStore content URI 和稳定 mediaId（= Song.id），所以直接放行即可 ——
         * media3 默认实现会用这些 item 去 replaceMediaItems + play，落回同一个
         * [PlayerHolder.player]。这里只做两件事：
         *
         * 1. 取掉正在进行的交叉淡化（外部切歌不能接着淡，否则会和 seek 撞在一起）；
         * 2. 立刻把新队列落盘，保证进程被回收后还能恢复。
         */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            CrossfadeEngine.cancel()
            return Futures.immediateFuture(mediaItems)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            CrossfadeEngine.cancel()
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(mediaItems, startIndex, startPositionMs)
            )
        }

        // ---- Android Auto 曲库浏览回调 ----

        /** 根目录：返回「歌曲 / 专辑 / 歌手」三个文件夹 */
        override fun onGetLibraryRoot(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            controllerInfo: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder()
                .setMediaId("")
                .setMediaMetadata(
                    androidx.media3.common.MediaMetadata.Builder()
                        .setTitle("MuMusic 曲库")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(androidx.media3.common.MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        /** 分页获取子项 */
        override fun onGetChildren(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            controllerInfo: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children = MusicLibraryProvider.getChildren(this@PlaybackService, parentId, page)
            return Futures.immediateFuture(LibraryResult.ofItemList(children, params))
        }

        /** 按 mediaId 取单条 */
        override fun onGetItem(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            controllerInfo: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = MusicLibraryProvider.getItem(this@PlaybackService, mediaId)
            return if (item != null) {
                Futures.immediateFuture(LibraryResult.ofItem(item, null))
            } else {
                Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
            }
        }

        /** 搜索请求（Android Auto 语音 / 手动搜索） */
        override fun onSearch(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            controllerInfo: MediaSession.ControllerInfo,
            query: String,
            params: MediaLibraryService.LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        /** 搜索结果分页 */
        override fun onGetSearchResult(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            controllerInfo: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val results = MusicLibraryProvider.search(this@PlaybackService, query, page)
            return Futures.immediateFuture(LibraryResult.ofItemList(results, params))
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibraryService.MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = runCatching { session?.player }.getOrNull() ?: PlayerHolder.playerOrNull
        // 先把「播到哪儿」落盘：进程被杀之后，下次打开还能看到这首歌
        SessionState.save(player, force = true)
        // 暂停状态被划掉就停服务（避免留下一条点不动的死通知）；
        // 播放中则继续留在后台，通知和锁屏一起活着。
        if (player == null || !player.playWhenReady) stopSelf()
    }

    override fun onDestroy() {
        lyricLoopJob?.cancel()
        lyricLoopJob = null
        if (instanceRef?.get() === this) instanceRef = null
        guardHandler.removeCallbacks(guardTick)
        // 衔接引擎挂在服务上：服务没了播放也就没了，次级播放器一并收掉，
        // 免得留下一条「没人管但还在出声」的音轨
        CrossfadeEngine.detach()
        AudioRouteMonitor.detach()
        SessionState.save(PlayerHolder.playerOrNull, force = true)
        // 只释放会话，不释放播放器：播放器由 PlayerHolder 全局持有，
        // 服务被系统回收后 Activity 仍在用同一个实例，提前 release 会崩。
        if (PlayerHolder.session === session) PlayerHolder.session = null
        session?.release()
        session = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "mucar_playback"

        /** 服务实例：歌词行变化时由 ViewModel 触发刷新通知用（不持有强引用，避免泄漏） */
        @Volatile
        private var instanceRef: java.lang.ref.WeakReference<PlaybackService>? = null

        /** 歌词行变化 / 歌词开关切换后，重画一次通知（第二行就是当前歌词） */
        fun refreshNotification(
            @Suppress("UNUSED_PARAMETER") context: Context?,
            force: Boolean = false,
        ) {
            // 歌词每换一句都会调用，默认走 400ms 节流；
            // 手动匹配完封面时传 force=true，让通知栏/锁屏立刻重画一次。
            instanceRef?.get()?.pushNotification(force = force)
        }

        fun isRunning(): Boolean = instanceRef?.get() != null

        /**
         * 保证播放服务在跑。
         *
         * 服务被系统回收（澎湃 OS 后台清理常见）之后，播放器和队列还在进程里，
         * 但会话没了 → 通知栏、锁屏、车机全空。UI 侧每隔几秒调一次这里，
         * 服务不在就重新拉起来，会话和通知随即恢复。
         */
        fun ensureRunning(context: Context) {
            if (isRunning()) return
            val player = PlayerHolder.playerOrNull ?: return
            if (player.mediaItemCount == 0) return
            val ctx = context.applicationContext
            runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, PlaybackService::class.java))
            }
        }
    }

    /** 通知权限刚拿到 / 从后台回前台时，立刻把前台状态和通知补一次 */
    fun holdForegroundNow() = pushNotification(force = true)
}
