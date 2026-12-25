package com.mucar.player.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import com.mucar.player.data.Prefs

/**
 * 把当前歌词行送进「系统媒体界面」。
 *
 * 三条通道，各自读的字段不一样，必须同时喂：
 *
 * 1. **通知栏卡片**：由我们自己的 [MuCarNotificationProvider] 画，直接读 [line] 当第二行，
 *    这条最可控，一定生效。
 * 2. **锁屏**：Android 12 及以下是通知的镜像，跟着第 1 条走；
 *    Android 13+ 锁屏那块是 SystemUI 用 MediaSession 的元数据自己渲染的，
 *    只认 `title` / `artist`，所以只能改元数据——`artist` 被替换成歌词才行（可开关）。
 * 3. **蓝牙 / 车机 / 手环**：AVRCP 传的是元数据里的 title / artist / album，
 *    没有「歌词」这个字段。做法是把当前歌词行写进 `albumTitle`，车机屏幕上那行专辑名就变成歌词。
 *
 * ## 为什么连蓝牙时会「让出」歌手那一行（重要）
 *
 * AOSP 的 AVRCP 栈在推送元数据前有一道一致性检查 `MediaPlayerWrapper.isMetadataSynced()`：
 *
 * ```java
 * if (queue != null && getActiveQueueID() != -1) {
 *     Metadata qitem = Util.toMetadata(mContext, currItem);   // 队列里当前项
 *     Metadata mdata = Util.toMetadata(mContext, getMetadata()); // 会话元数据
 *     if (currItem == null || !qitem.equals(mdata)) {
 *         // 兜底：只有标题和歌手都一致才放行
 *         if (Objects.equals(qitem.title, mdata.title) && Objects.equals(qitem.artist, mdata.artist)) return true;
 *         return false;   // ← 元数据更新被丢弃
 *     }
 * }
 * ```
 *
 * 也就是说：**标题和歌手必须与队列里的那一项保持一致，元数据更新才会真正发给车机**。
 * 不一致时只挂一个 2 秒兜底超时，而播放中每 250ms 一次的进度刷新会不断把它重置——
 * 结果是车机永远收不到新歌词（暂停两秒才偶尔收到一次）。这正是「车机歌词不刷新」的根因。
 *
     * 默认检测到蓝牙音频在用时只改专辑字段，不动歌手，以尽量兼容 AVRCP。
     * 用户可选择锁屏歌词优先；此时歌手字段也更新，但部分蓝牙设备可能不刷新。
 *
 * 改元数据用的 `Player.replaceMediaItem()`：官方文档和 androidx/media #2468 里维护者实测确认，
 * 同一个 URI 替换只会更新元数据，**不会中断播放**。
 *
 * 原始歌手 / 专辑名在两个字段被歌词顶替时会被备份进 extras（[KEY_ORIG_ARTIST] / [KEY_ORIG_ALBUM]），
 * 这样关掉开关、切到没有歌词的歌时能原样还原，也不会污染列表里显示的信息。
 */
@UnstableApi
object SystemLyrics {

    const val KEY_ORIG_ARTIST = "mucar.origArtist"
    const val KEY_ORIG_ALBUM = "mucar.origAlbum"
    const val KEY_LYRIC_LINE = "mucar.lyricLine"
    const val KEY_LYRIC_PROGRESS = "mucar.lyricProgress"
    const val KEY_LYRIC_NEXT = "mucar.lyricNext"

    /** 当前歌词行；null 表示没有可显示的歌词 */
    @Volatile
    var line: String? = null
        private set

    /** 当前行逐字/行内进度 0..1，通知栏进度条与超级岛文案用 */
    @Volatile
    var progress: Float = 0f
        private set

    @Volatile
    var nextLine: String? = null
        private set

    private var lastApplyAt = 0L
    private var lastAppliedLine: String? = null

    /**
     * 有一句新歌词还没写进元数据。
     * 切歌衔接（交叉淡化）前后要动播放器进度，这时候 replaceMediaItem 撞上去会让接缝更明显，
     * 所以先记下来，等 [CrossfadeEngine] 那边消停了再补写（ViewModel 每 200ms 会再来一次）。
     */
    @Volatile
    private var pendingApply = false

    /** 当前是否处于「车机优先」模式（连了蓝牙音频，暂时不改歌手字段） */
    @Volatile
    var carPriorityMode: Boolean = false
        private set

    private var appContext: Context? = null
    private var lastBtCheckAt = 0L
    private var lastBtResult = false

    /** 由 PlaybackService 在 onCreate 里塞进来，用来判断蓝牙设备是否在用 */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    /** 供通知栏读取：当前要不要把歌词显示在系统播放界面 */
    val showInNotification: Boolean
        get() = Prefs.lyricInNotification && !line.isNullOrBlank()

    /**
     * 歌词行变化时调用（ViewModel 的 100ms 循环里，行不变会自动跳过）。
     * [context] 用来顺手刷新通知，可为空。
     */
    fun update(context: Context?, text: String?) =
        updateState(context, text, 0f, null)

    /**
     * 歌词状态更新（行 + 逐字进度）。
     * 节流策略：换行立刻写元数据+刷通知；同行只更新进度，
     * 元数据最多 1s 写一次、通知刷新走 PlaybackService 的 400ms 节流，防刷。
     */
    fun updateState(context: Context?, text: String?, progressValue: Float, next: String?) {
        val clean = text?.trim()?.takeIf { it.isNotEmpty() }
        val lineChanged = clean != line
        line = clean
        progress = progressValue.coerceIn(0f, 1f)
        nextLine = next?.trim()?.takeIf { it.isNotEmpty() }
        if (lineChanged) pendingApply = true
        if (CrossfadeEngine.isFading || CrossfadeEngine.isMetadataQuietPeriod()) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (pendingApply) {
            pendingApply = false
            lastApplyAt = now
            lastAppliedLine = clean
            applyToMetadata()
            PlaybackService.refreshNotification(context)
        } else if (clean != null && now - lastApplyAt >= 1_000L) {
            // 同行进度推进：低频同步 extras/通知进度，不每帧 replaceMediaItem
            lastApplyAt = now
            applyToMetadata()
            PlaybackService.refreshNotification(context)
        }
    }

    /** 设置开关变化后重新应用一次（不改变当前歌词行） */
    fun reapply(context: Context?) {
        applyToMetadata()
        PlaybackService.refreshNotification(context)
    }

    /** 切歌前清空，避免上一首的歌词残留在新歌的锁屏上 */
    fun clear(context: Context?) {
        update(context, null)
    }

    /** 清空歌词并强制还原当前项元数据（回播曾被歌词污染的队列项时用）。 */
    fun clearAndRestore(context: Context?) {
        line = null
        progress = 0f
        nextLine = null
        pendingApply = false
        lastAppliedLine = null
        restore()
        PlaybackService.refreshNotification(context)
    }

    /**
     * 当前是否真的在用蓝牙音频**输出**。
     *
     * 这里踩过一个坑：以前用 `getDevices(GET_DEVICES_OUTPUTS)` 判断，
     * 它返回的是「所有已连接的输出设备」——手表、车机只要连着蓝牙就一直躺在列表里，
     * 哪怕音频实际走的是手机扬声器。结果 carPriorityMode 长期为 true，
     * 锁屏歌词（写 artist 那条路）被一直让出去，看起来就是「锁屏歌词没了」。
     *
     * 正确做法是问系统「按当前音频属性实际会走哪个设备」：
     * API 33+ 用 `getAudioDevicesForAttributes`，低版本退化成 isBluetoothA2dpOn。
     * 3 秒缓存一次，避免每句歌词都跨进程查。
     */
    private fun bluetoothAudioConnected(): Boolean {
        val ctx = appContext ?: return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastBtCheckAt < 3_000L) return lastBtResult
        lastBtCheckAt = now
        lastBtResult = runCatching {
            val am = ctx.getSystemService(AudioManager::class.java) ?: return@runCatching false
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                am.getAudioDevicesForAttributes(attrs).any { it.isBluetoothOutput() }
            } else {
                @Suppress("DEPRECATION")
                am.isBluetoothA2dpOn || am.isBluetoothScoOn
            }
        }.getOrDefault(false)
        return lastBtResult
    }

    private fun AudioDeviceInfo.isBluetoothOutput(): Boolean = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_HEARING_AID,
        -> true
        else -> false
    }

    private fun applyToMetadata() {
        if (!Prefs.lyricInNotification && !Prefs.lyricToBluetooth && !Prefs.lyricReplaceArtist) {
            // 三个开关全关：把之前写进元数据的歌词还原成原始歌手 / 专辑
            restore()
            return
        }
        val player = PlayerHolder.playerOrNull ?: return
        // 暂停时只在换行时写一次（seek 到另一句时锁屏也要跟上），
        // 同行进度推进不写，避免暂停态反复 replaceMediaItem。
        if (!player.isPlaying && line != null && line == lastAppliedLine) return
        val index = player.currentMediaItemIndex
        if (index < 0 || index >= player.mediaItemCount) return
        val item = player.currentMediaItem ?: return

        val base = item.mediaMetadata
        val extras = base.extras
        // 首次改写时把原始值备份下来；已被改写过的就用备份值，避免二次覆盖后歌手名丢成歌词
        val origArtist = extras?.getString(KEY_ORIG_ARTIST)
            ?: base.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: ""
        val origAlbum = extras?.getString(KEY_ORIG_ALBUM)
            ?: base.albumTitle?.toString()?.takeIf { it.isNotBlank() }
            ?: ""

        // 连了蓝牙音频就进入「车机优先」：歌手字段保持原样，只把歌词写进专辑，
        // 这样 AVRCP 的一致性检查才放行（见类注释）。
        carPriorityMode = Prefs.lyricToBluetooth && bluetoothAudioConnected()
        val allowArtistOverride = Prefs.lyricReplaceArtist &&
            (!carPriorityMode || Prefs.lyricLockscreenPriorityOnBluetooth)

        val lyric = line
        val builder = base.buildUpon()
        builder.setArtist(
            if (allowArtistOverride && lyric != null) lyric else origArtist
        )
        builder.setAlbumTitle(
            if (Prefs.lyricToBluetooth && lyric != null) lyric else origAlbum
        )
        // 副标题 / 描述：部分 ROM 与 Android Auto 会读这两个字段作为附加信息行
        builder.setSubtitle(if (Prefs.lyricInNotification) lyric else null)
        builder.setDescription(if (Prefs.lyricInNotification) lyric else null)

        val newExtras = android.os.Bundle(extras ?: android.os.Bundle()).apply {
            putString(KEY_ORIG_ARTIST, origArtist)
            putString(KEY_ORIG_ALBUM, origAlbum)
            putString(KEY_LYRIC_LINE, lyric)
            putFloat(KEY_LYRIC_PROGRESS, progress)
            putString(KEY_LYRIC_NEXT, nextLine)
        }
        builder.setExtras(newExtras)

        runCatching {
            player.replaceMediaItem(
                index,
                item.buildUpon().setMediaMetadata(builder.build()).build(),
            )
        }.onFailure {
            // 写失败意味着锁屏/车机上会一直是旧歌词，必须留痕，否则用户只能说「没反应」
            NotificationDiag.recordError(
                appContext ?: return@onFailure,
                "歌词写入元数据失败: ${it.javaClass.simpleName}: ${it.message}",
            )
        }
    }

    /** 关掉歌词功能后把元数据还原成原始歌手 / 专辑 */
    private fun restore() {
        val player = PlayerHolder.playerOrNull ?: return
        val index = player.currentMediaItemIndex
        if (index < 0 || index >= player.mediaItemCount) return
        val item = player.currentMediaItem ?: return
        val base = item.mediaMetadata
        val extras = base.extras ?: return
        val origArtist = extras.getString(KEY_ORIG_ARTIST) ?: return
        val origAlbum = extras.getString(KEY_ORIG_ALBUM).orEmpty()
        val polluted = base.artist?.toString() != origArtist ||
            base.albumTitle?.toString() != origAlbum ||
            base.subtitle != null || base.description != null
        if (!polluted) return
        val cleanExtras = android.os.Bundle(extras).apply {
            remove(KEY_ORIG_ARTIST); remove(KEY_ORIG_ALBUM)
            remove(KEY_LYRIC_LINE); remove(KEY_LYRIC_PROGRESS); remove(KEY_LYRIC_NEXT)
        }
        val meta = base.buildUpon()
            .setArtist(origArtist)
            .setAlbumTitle(origAlbum)
            .setSubtitle(null)
            .setDescription(null)
            .setExtras(cleanExtras)
            .build()
        runCatching { player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(meta).build()) }
    }

    /** 从元数据里还原「真正的歌手」，通知栏显示用 */
    fun realArtist(metadata: MediaMetadata): String =
        metadata.extras?.getString(KEY_ORIG_ARTIST)
            ?: metadata.artist?.toString().orEmpty()

    /** 从元数据里还原「真正的专辑名」 */
    fun realAlbum(metadata: MediaMetadata): String =
        metadata.extras?.getString(KEY_ORIG_ALBUM)
            ?: metadata.albumTitle?.toString().orEmpty()

    /**
     * 设置页「歌词状态」用的实时快照。
     *
     * 三条通道（通知栏 / 锁屏 / 车机）各自依赖的东西不一样，出问题时看这一段就能分清
     * 是「没读到歌词」「开关没开」「蓝牙让位模式」还是「会话根本没起来」。
     */
    fun debugState(): String = buildString {
        appendLine("当前歌词行: ${line ?: "（无）"}")
        appendLine("逐字进度: ${(progress * 100).toInt()}% 下一句: ${nextLine ?: "（无）"}")
        appendLine("通知栏显示歌词: ${Prefs.lyricInNotification}")
        appendLine("锁屏显示歌词(占用歌手行): ${Prefs.lyricReplaceArtist}")
        appendLine("蓝牙/车机显示歌词(占用专辑行): ${Prefs.lyricToBluetooth}")
        appendLine("蓝牙音频在用: ${bluetoothAudioConnected()}")
        appendLine(
            "车机优先模式: $carPriorityMode" +
                if (carPriorityMode && !Prefs.lyricLockscreenPriorityOnBluetooth)
                    " < 正在让出歌手行给蓝牙，锁屏那行不显示歌词"
                else if (carPriorityMode) " < 已选择锁屏优先，部分蓝牙设备可能忽略歌词更新"
                else ""
        )
        appendLine("媒体会话: ${if (PlayerHolder.session != null) "在" else "不在 ← 播放服务没起来，三条通道都会空"}")
        val p = PlayerHolder.playerOrNull
        if (p == null) {
            appendLine("播放器: 未初始化")
        } else {
            val meta = p.mediaMetadata
            appendLine("会话标题: ${meta.title}")
            appendLine("会话歌手: ${meta.artist}")
            appendLine("会话专辑: ${meta.albumTitle}")
            appendLine("封面 URI: ${meta.artworkUri ?: "（无）"}")
            appendLine("蓝牙播放时锁屏优先: ${Prefs.lyricLockscreenPriorityOnBluetooth}")
        }
    }
}
