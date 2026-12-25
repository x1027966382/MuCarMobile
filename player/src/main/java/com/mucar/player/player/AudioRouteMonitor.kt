package com.mucar.player.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import com.mucar.player.audio.DeviceEffectProfile
import com.mucar.player.data.Prefs

/**
 * 蓝牙 / 车机的「走人」与「回来」。
 *
 * ExoPlayer 自带 `setHandleAudioBecomingNoisy(true)`，能处理 `ACTION_AUDIO_BECOMING_NOISY`
 * （拔有线耳机、A2DP 断开），但那是**被动**的广播：部分车机熄火、蓝牙栈异常断开时并不发，
 * 歌就在车里静悄悄地继续放（下次上车从中间开始，很容易被误会成「进度丢了」）。
 *
 * 这里用 `AudioDeviceCallback` 主动盯路由变化：
 *
 * - 正在放歌 + 蓝牙输出消失 → 暂停，并记下「这次暂停是因为设备走了」；
 * - 同一副蓝牙回来 → 只有「上次是因为断连才停的」才自动继续，其它情况绝不主动出声；
 * - 用户手动按过播放 / 暂停，标记就清掉，避免下次连着蓝牙突然冒出声音。
 *
 * 判断「当前是不是真的在走蓝牙」不能用 `getDevices(GET_DEVICES_OUTPUTS)`：那是「所有已连接的
 * 输出设备」，手表、车机只要连着就一直躺在列表里，哪怕声音走的是手机扬声器。
 * API 33+ 用 `getAudioDevicesForAttributes`（按媒体用法实际路由），低版本退化成 A2DP 开关。
 */
object AudioRouteMonitor {

    private var appContext: Context? = null
    private var callback: AudioDeviceCallback? = null
    private var lastBluetoothActive = false

    /** 上次暂停是不是因为设备走了（只有这种才允许自动继续） */
    @Volatile
    private var pausedByRouteLoss = false

    /** 自检用 */
    @Volatile
    var lastEvent: String = "还没有监听"
        private set

    /**
     * 断开后等这么久再确认。
     *
     * 切歌、蓝牙重连、车机切协议时 A2DP 会短暂拆掉又挂回来，
     * 一看到「蓝牙没了」就暂停，表现就是「切歌偶尔变成暂停」。1.5 秒足够让抖动自己恢复。
     */
    private const val DISCONNECT_CONFIRM_MS = 1_500L

    private var disconnectJob: Runnable? = null
    private var deviceCheckJob: Runnable? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    fun attach(context: Context) {
        if (callback != null) return
        val ctx = context.applicationContext
        appContext = ctx
        val am = runCatching { ctx.getSystemService(AudioManager::class.java) }.getOrNull() ?: return

        lastBluetoothActive = bluetoothRouteActive(ctx)
        scheduleDeviceEffectCheck(ctx)
        lastEvent = if (lastBluetoothActive) "初始：蓝牙在走" else "初始：没用蓝牙"

        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                mainHandler.post { evaluate(ctx, "设备接入") }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                mainHandler.post { evaluate(ctx, "设备断开") }
            }
        }
        callback = cb
        runCatching { am.registerAudioDeviceCallback(cb, mainHandler) }.onFailure {
            callback = null
            lastEvent = "注册设备回调失败：${it.javaClass.simpleName}"
        }
    }

    fun detach() {
        cancelDisconnectConfirm()
        deviceCheckJob?.let { mainHandler.removeCallbacks(it) }
        deviceCheckJob = null
        val ctx = appContext
        val cb = callback
        callback = null
        appContext = null
        if (ctx != null && cb != null) {
            runCatching {
                ctx.getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(cb)
            }
        }
    }

    /** 播放器自己开始/停止播放时调一下，清掉「因断连暂停」的标记 */
    fun onPlayStateChanged(isPlaying: Boolean) {
        if (isPlaying) pausedByRouteLoss = false
    }

    private fun evaluate(ctx: Context, why: String) {
        scheduleDeviceEffectCheck(ctx)
        val player = PlayerHolder.playerOrNull ?: return
        val bt = bluetoothRouteActive(ctx)
        val wasBt = lastBluetoothActive
        if (bt == wasBt) {
            // 状态没变：蓝牙还在的话，把可能挂着的「断开确认」撤掉
            if (bt) cancelDisconnectConfirm()
            return
        }

        if (wasBt && !bt) {
            // 先别急着暂停 —— 见 DISCONNECT_CONFIRM_MS 的注释
            scheduleDisconnectConfirm(ctx, why)
            return
        }

        // ---- 蓝牙回来了 ----
        cancelDisconnectConfirm()
        lastBluetoothActive = true
        if (Prefs.resumeOnBtReconnect && pausedByRouteLoss && player.mediaItemCount > 0) {
            if (player.playbackState == Player.STATE_IDLE) runCatching { player.prepare() }
            runCatching { player.play() }
            pausedByRouteLoss = false
            lastEvent = "$why：蓝牙回来，继续播放"
            NotificationDiag.recordEvent(ctx, "蓝牙/车机重新连接，已继续播放")
        } else {
            lastEvent = "$why：蓝牙回来(未自动播放)"
        }
    }

    private fun scheduleDisconnectConfirm(ctx: Context, why: String) {
        cancelDisconnectConfirm()
        val task = Runnable {
            disconnectJob = null
            val player = PlayerHolder.playerOrNull ?: return@Runnable
            // 1.5 秒后再确认一次：抖动自己恢复了就当作什么都没发生
            if (bluetoothRouteActive(ctx)) {
                lastEvent = "$why：蓝牙短暂抖动，未暂停"
                return@Runnable
            }
            lastBluetoothActive = false
            if (player.isPlaying && Prefs.pauseOnBtDisconnect) {
                runCatching {
                    CrossfadeEngine.cancel()
                    player.pause()
                }
                pausedByRouteLoss = true
                SessionState.save(player, force = true)
                lastEvent = "$why：蓝牙输出消失，已暂停"
                NotificationDiag.recordEvent(ctx, "蓝牙/车机断开，已自动暂停")
            } else {
                lastEvent = "$why：蓝牙输出消失(未在播放，无动作)"
            }
        }
        disconnectJob = task
        mainHandler.postDelayed(task, DISCONNECT_CONFIRM_MS)
    }

    private fun cancelDisconnectConfirm() {
        disconnectJob?.let { mainHandler.removeCallbacks(it) }
        disconnectJob = null
    }

    /**
     * 按设备音效档案切换：路由变化后等 400ms 再确认实际输出设备，
     * 避免蓝牙协议协商期间反复跳变。混音交接中再多等一会儿，不打断换手。
     */
    private fun scheduleDeviceEffectCheck(ctx: Context) {
        deviceCheckJob?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            deviceCheckJob = null
            if (CrossfadeEngine.isTransitioning()) {
                scheduleDeviceEffectCheck(ctx)
                return@Runnable
            }
            val device = currentOutputDevice(ctx) ?: return@Runnable
            val key = DeviceEffectProfile.key(device.type, device.productName?.toString() ?: "")
            val label = DeviceEffectProfile.label(device.type, device.productName?.toString() ?: "")
            PlayerHolder.effects.onDeviceChanged(key, label)
        }
        deviceCheckJob = task
        mainHandler.postDelayed(task, 400L)
    }

    /** 当前媒体实际路由的输出设备（API33+ 按 attributes 查，低版本取输出列表首选）。 */
    private fun currentOutputDevice(ctx: Context): AudioDeviceInfo? {
        val am = runCatching { ctx.getSystemService(AudioManager::class.java) }.getOrNull()
            ?: return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                am.getAudioDevicesForAttributes(attrs).firstOrNull()
            } else {
                val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
                outputs.firstOrNull { isBluetoothType(it.type) }
                    ?: outputs.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                    ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?: outputs.firstOrNull()
            }
        }.getOrNull()
    }

    /** 当前媒体音频实际走的是不是蓝牙 */
    fun bluetoothRouteActive(context: Context): Boolean {
        val am = runCatching { context.getSystemService(AudioManager::class.java) }.getOrNull()
            ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                am.getAudioDevicesForAttributes(attrs).any { isBluetoothType(it.type) }
            } else {
                @Suppress("DEPRECATION")
                am.isBluetoothA2dpOn
            }
        }.getOrDefault(false)
    }

    private fun isBluetoothType(type: Int): Boolean = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_HEARING_AID,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        -> true
        else -> false
    }

    fun status(): String = buildString {
        append("最近：$lastEvent")
        append("，当前蓝牙${if (lastBluetoothActive) "在用" else "未用"}")
        append("，断开暂停${if (Prefs.pauseOnBtDisconnect) "开" else "关"}")
        append("，重连继续${if (Prefs.resumeOnBtReconnect) "开" else "关"}")
    }

    /** 给自检用：临时读一次，不依赖回调状态 */
    fun describeRouteNow(context: Context): String {
        val am = runCatching { context.getSystemService(AudioManager::class.java) }.getOrNull()
            ?: return "音频服务不可用"
        val bt = bluetoothRouteActive(context)
        val wired = runCatching {
            @Suppress("DEPRECATION")
            am.isWiredHeadsetOn
        }.getOrDefault(false)
        return "蓝牙${if (bt) "在用" else "未用"}，有线耳机${if (wired) "已插" else "未插"}"
    }

    /** 服务重建 / 换播放器时清掉标记 */
    fun reset() {
        pausedByRouteLoss = false
    }
}
