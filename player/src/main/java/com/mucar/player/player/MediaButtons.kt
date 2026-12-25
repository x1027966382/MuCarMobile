package com.mucar.player.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.mucar.player.data.Prefs

/**
 * 耳机线控 / 蓝牙耳机（AVRCP）/ 车机方向盘键的统一按键入口。
 *
 * ## 为什么自己接管，而不用 media3 内建的
 *
 * 反编译 media3 1.5.1 的 `MediaSessionImpl.onMediaButtonEvent` 可以看到，它自己确实有一套
 * 双击逻辑，但**有两个前提**：
 *
 * ```java
 * if (callback.onMediaButtonEvent(session, controller, intent)) return true;  // 先问我们
 * ...
 * case KEYCODE_HEADSETHOOK / KEYCODE_MEDIA_PLAY_PAUSE:
 *     if (hasPendingPlayPauseTask()) { clearPendingPlayPauseTask(); secondClick = true; }
 *     else { setPendingPlayPauseTask(...); return true; }
 * ...
 * // 只有「没有媒体通知 controller 连着」时，双击才会变成下一首
 * if (!isMediaNotificationControllerConnected() && secondClick) onSkipToNext();
 * ```
 *
 * 也就是说：本 App 用了自定义通知 provider，一旦通知 controller 连上，双击就退化成
 * 「两次播放/暂停里被吞掉一次」，而**三击（上一首）它根本没有**。
 * 所以这里在 `Callback.onMediaButtonEvent` 第一步就返回 true 整体接管，行为才可控。
 *
 * ## 接线
 *
 * | 操作 | 动作 |
 * | --- | --- |
 * | 单击 | 播放 / 暂停 |
 * | 双击 | 下一首 |
 * | 三击 | 上一首 |
 * | 长按 | 忽略（留给系统语音助手，抢过来反而会误触） |
 *
 * 单击必须**延迟一个双击窗口**才执行，否则双击的第一下会先把歌暂停了。
 * 窗口取 320ms（系统 `ViewConfiguration.getDoubleTapTimeout()` 是 300ms，
 * 加一点余量应付蓝牙链路的抖动）。三击不等，按完立刻切。
 */
object MediaButtons {

    /**
     * 判定「这几下算一组」的时间窗。
     *
     * 蓝牙耳机（AVRCP）的两下间隔抖动比有线大，320ms 会有相当比例的「双击被拆成两次单击」——
     * 表现就是「想切下一首，结果歌停了」。380ms 能盖住绝大多数设备，单击延迟也还能忍。
     */
    private const val CLICK_WINDOW_MS = 380L

    private val handler = Handler(Looper.getMainLooper())
    private var clicks = 0
    private var lastDownAt = 0L
    /** 第一下按下时的曲目与播放状态，用来判断这组连击要不要作废 */
    private var pendingIndex = -1
    private var pendingWasPlaying = false

    /** 自检用：最近一次按键与判定结果 */
    @Volatile
    var lastEvent: String = "还没有收到按键"
        private set

    /** 收到过多少次按键，用来判断「到底有没有送进来」 */
    @Volatile
    var receivedCount: Int = 0
        private set

    private val resolve = Runnable {
        val n = clicks
        clicks = 0
        val p = PlayerHolder.playerOrNull ?: return@Runnable
        if (p.mediaItemCount == 0) return@Runnable
        // 这 380ms 里已经切过歌 / 手动按过播放暂停，那这次单击就是在旧状态下按的，
        // 必须作废 —— 否则会出现「按了下一首，380 毫秒后新歌自己暂停」。
        if (n == 1 && (p.currentMediaItemIndex != pendingIndex || p.isPlaying != pendingWasPlaying)) {
            lastEvent = "单击已作废(期间切歌或改过播放状态)"
            return@Runnable
        }
        when (n) {
            1 -> {
                lastEvent = "单击 -> ${if (p.isPlaying) "暂停" else "播放"}"
                toggle(p)
            }
            2 -> {
                lastEvent = "双击 -> 下一首"
                next(p)
            }
            else -> {
                lastEvent = "三击 -> 上一首"
                previous(p)
            }
        }
    }

    /**
     * @return true 表示这次按键由本模块处理完了，media3 不要再走它那套默认逻辑
     */
    fun handle(context: Context, event: KeyEvent): Boolean {
        // 关掉开关就完全交回系统 / media3 的默认行为
        if (!Prefs.headsetButtons) return false
        // 只处理按下，抬起直接吞掉（吞掉可以避免系统再走一遍）
        if (event.action != KeyEvent.ACTION_DOWN) return true

        val player = PlayerHolder.playerOrNull ?: return true
        receivedCount++

        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                lastEvent = "播放键"
                play(player)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                lastEvent = "暂停键"
                pause(player)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> {
                // 长按（repeatCount > 0）留给语音助手，不参与连击计数
                if (event.repeatCount > 0) return true
                countClick(player)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                flushPending()
                lastEvent = "下一首键"
                next(player)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                flushPending()
                lastEvent = "上一首键"
                previous(player)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_STOP -> {
                flushPending()
                lastEvent = "停止键 -> 暂停"
                pause(player)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                flushPending()
                lastEvent = "快进键 -> +10s"
                seekBy(player, 10_000L)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                flushPending()
                lastEvent = "快退键 -> −10s"
                seekBy(player, -10_000L)
                return true
            }

            else -> return false
        }
    }

    // ---------------- 连击判定 ----------------

    private fun countClick(player: ExoPlayer) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDownAt > CLICK_WINDOW_MS) clicks = 0
        if (clicks == 0) {
            pendingIndex = player.currentMediaItemIndex
            pendingWasPlaying = player.isPlaying
        }
        lastDownAt = now
        clicks++
        handler.removeCallbacks(resolve)
        when (clicks) {
            1, 2 -> handler.postDelayed(resolve, CLICK_WINDOW_MS)
            // 三击不再等：等下去就成了「按完半天才切歌」
            else -> handler.post(resolve)
        }
    }

    /** 收到明确的方向键（下一首 / 上一首）时，把还挂着的单击作废，别等会儿又暂停一下 */
    private fun flushPending() {
        if (clicks == 0) return
        clicks = 0
        handler.removeCallbacks(resolve)
    }

    /** 用户从界面操作时可以调一下，避免延迟的单击稍后冒出来 */
    fun cancelPending() = flushPending()

    // ---------------- 动作 ----------------

    private fun toggle(p: ExoPlayer) {
        if (p.isPlaying) pause(p) else play(p)
    }

    private fun play(p: ExoPlayer) {
        CrossfadeEngine.cancel()
        if (p.mediaItemCount == 0) return
        // 被系统回收过 / 恢复上次播放是暂停态时，playbackState 还是 IDLE，直接 play 不响
        if (p.playbackState == Player.STATE_IDLE) runCatching { p.prepare() }
        runCatching { p.play() }
    }

    private fun pause(p: ExoPlayer) {
        CrossfadeEngine.cancel()
        runCatching { p.pause() }
        SessionState.save(p, force = true)
    }

    private fun next(p: ExoPlayer) {
        CrossfadeEngine.cancel()
        if (p.hasNextMediaItem()) p.seekToNextMediaItem() else p.seekTo(0, 0L)
    }

    private fun previous(p: ExoPlayer) {
        CrossfadeEngine.cancel()
        if (p.currentPosition > 3000L) {
            p.seekTo(0L)
        } else if (p.hasPreviousMediaItem()) {
            p.seekToPreviousMediaItem()
        } else {
            p.seekTo(0L)
        }
    }

    private fun seekBy(p: ExoPlayer, delta: Long) {
        CrossfadeEngine.cancel()
        val target = (p.currentPosition + delta).coerceIn(0L, p.duration.coerceAtLeast(0L))
        runCatching { p.seekTo(target) }
    }

    fun status(): String =
        "最近按键：$lastEvent(累计收到 $receivedCount 次)，接管${if (Prefs.headsetButtons) "开" else "关"}"
}
