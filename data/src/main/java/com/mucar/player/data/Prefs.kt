package com.mucar.player.data

import android.content.Context
import android.content.SharedPreferences
import com.mucar.player.audio.EffectProfile
import com.mucar.player.audio.EffectProfileJson
import com.mucar.player.audio.EffectPresets
import com.mucar.player.audio.EffectState
import org.json.JSONObject

/**
 * 轻量持久化：收藏、排序、主题、音效参数。
 * 数据量小，SharedPreferences + org.json 足够，不引入额外依赖。
 */
object Prefs {

    const val SORT_TITLE = 0
    const val SORT_ARTIST = 1
    const val SORT_DURATION = 2
    const val SORT_RECENT = 3

    private lateinit var sp: SharedPreferences
    val ready: Boolean get() = this::sp.isInitialized

    fun init(context: Context) {
        if (!ready) {
            sp = context.applicationContext
                .getSharedPreferences("mucar", Context.MODE_PRIVATE)
            // 1.4.5：智能混音默认交叉 3s 太短听不出效果。旧默认值 3 一次性升到 6，
            // 之后用户自己调的值不再动（迁移标记保证只跑一次）。
            if (!sp.contains("crossfadeDefaultV2")) {
                val e = sp.edit().putBoolean("crossfadeDefaultV2", true)
                if (sp.getInt("crossfadeSeconds", 3) == 3) e.putInt("crossfadeSeconds", 6)
                e.apply()
            }
        }
    }

    // ---------- 通用原始键值（WebDAV 配置等自足 JSON 用） ----------
    fun rawString(key: String): String? = if (ready) sp.getString(key, null) else null
    fun setRawString(key: String, value: String) {
        if (ready) sp.edit().putString(key, value).apply()
    }

    fun removeRaw(key: String) {
        if (ready) sp.edit().remove(key).apply()
    }

    // ---------- 收藏 ----------

    fun favoriteIds(): Set<Long> {
        if (!ready) return emptySet()
        return sp.getStringSet(AccountStore.scopedKey("favorites"), emptySet())
            ?.mapNotNull { it.toLongOrNull() }
            ?.toSet()
            ?: emptySet()
    }

    fun toggleFavorite(id: Long): Set<Long> {
        if (!ready) return favoriteIds()
        val next = run {
            val cur = favoriteIds()
            if (id in cur) cur - id else cur + id
        }
        sp.edit().putStringSet(AccountStore.scopedKey("favorites"), next.map { it.toString() }.toSet()).apply()
        return next
    }

    // ---------- 搜索历史（按本地档案隔离，见 SearchHistoryLogic） ----------

    fun searchHistory(): List<String> {
        if (!ready) return emptyList()
        return SearchHistoryLogic.decode(
            sp.getString(AccountStore.scopedKey("searchHistory"), null),
        )
    }

    fun recordSearchHistory(term: String): List<String> {
        val next = SearchHistoryLogic.add(searchHistory(), term)
        if (ready) sp.edit()
            .putString(AccountStore.scopedKey("searchHistory"), SearchHistoryLogic.encode(next))
            .apply()
        return next
    }

    fun removeSearchHistory(term: String): List<String> {
        val next = SearchHistoryLogic.remove(searchHistory(), term)
        if (ready) sp.edit()
            .putString(AccountStore.scopedKey("searchHistory"), SearchHistoryLogic.encode(next))
            .apply()
        return next
    }

    fun clearSearchHistory(): List<String> {
        if (ready) sp.edit().remove(AccountStore.scopedKey("searchHistory")).apply()
        return emptyList()
    }

    // ---------- 排序 ----------

    var sortMode: Int
        get() = if (ready) sp.getInt("sortMode", SORT_TITLE) else SORT_TITLE
        set(value) { if (ready) sp.edit().putInt("sortMode", value).apply() }

    /** 歌单内排序模式（见 PlaylistSort；只作用于自建歌单详情） */
    var playlistSortMode: Int
        get() = PlaylistSort.normalize(
            if (ready) sp.getInt("playlistSortMode", PlaylistSort.ADDED_ORDER)
            else PlaylistSort.ADDED_ORDER,
        )
        set(value) {
            if (ready) sp.edit()
                .putInt("playlistSortMode", PlaylistSort.normalize(value)).apply()
        }

    // ---------- 主题 ----------

    var dynamicColor: Boolean
        get() = if (ready) sp.getBoolean("dynamicColor", true) else true   // 3.0 封面动态取色默认开
        set(value) { if (ready) sp.edit().putBoolean("dynamicColor", value).apply() }

    // ---------- 歌词 ----------

    /** 歌词填色索引，对应 ui.LyricsView.LyricAccentColors */
    var lyricsColor: Int
        get() = if (ready) sp.getInt("lyricsColor", 0) else 0
        set(value) { if (ready) sp.edit().putInt("lyricsColor", value).apply() }

    // ---------- 桌面浮动歌词 ----------

    var floatingLyrics: Boolean
        get() = if (ready) sp.getBoolean("floatingLyrics", false) else false
        set(value) { if (ready) sp.edit().putBoolean("floatingLyrics", value).apply() }

    /** 悬浮歌词形态：0 桌面卡 / 1 状态栏条（见 FloatingLyricLogic） */
    var floatingMode: Int
        get() = if (ready) sp.getInt("floatingMode", 0).coerceIn(0, 1) else 0
        set(value) { if (ready) sp.edit().putInt("floatingMode", value.coerceIn(0, 1)).apply() }
    var floatingCardLocked: Boolean
        get() = if (ready) sp.getBoolean("floatingCardLocked", false) else false
        set(value) { if (ready) sp.edit().putBoolean("floatingCardLocked", value).apply() }
    var floatingCardTouchThrough: Boolean
        get() = if (ready) sp.getBoolean("floatingCardTouchThrough", false) else false
        set(value) { if (ready) sp.edit().putBoolean("floatingCardTouchThrough", value).apply() }
    var floatingCardFontSp: Int
        get() = if (ready) sp.getInt("floatingCardFontSp", 15).coerceIn(11, 26) else 15
        set(value) { if (ready) sp.edit().putInt("floatingCardFontSp", value.coerceIn(11, 26)).apply() }
    var floatingCardBg: Int
        get() = if (ready) sp.getInt("floatingCardBg", 0).coerceIn(0, 2) else 0
        set(value) { if (ready) sp.edit().putInt("floatingCardBg", value.coerceIn(0, 2)).apply() }
    var floatingCardBgAlpha: Int
        get() = if (ready) sp.getInt("floatingCardBgAlpha", 70).coerceIn(0, 100) else 70
        set(value) { if (ready) sp.edit().putInt("floatingCardBgAlpha", value.coerceIn(0, 100)).apply() }
    var floatingShowTitle: Boolean
        get() = if (ready) sp.getBoolean("floatingShowTitle", true) else true
        set(value) { if (ready) sp.edit().putBoolean("floatingShowTitle", value).apply() }
    var floatingCardX: Int
        get() = if (ready) sp.getInt("floatingCardX", 48) else 48
        set(value) { if (ready) sp.edit().putInt("floatingCardX", value).apply() }
    var floatingCardY: Int
        get() = if (ready) sp.getInt("floatingCardY", 240) else 240
        set(value) { if (ready) sp.edit().putInt("floatingCardY", value).apply() }
    /** 状态栏条：距顶偏移 dp / 对齐 0左1中2右 / 字号 / 阴影 / 底色与透明度 */
    var floatingBarTopDp: Int
        get() = if (ready) sp.getInt("floatingBarTopDp", 0).coerceIn(0, 160) else 0
        set(value) { if (ready) sp.edit().putInt("floatingBarTopDp", value.coerceIn(0, 160)).apply() }
    var floatingBarAlign: Int
        get() = if (ready) sp.getInt("floatingBarAlign", 1).coerceIn(0, 2) else 1
        set(value) { if (ready) sp.edit().putInt("floatingBarAlign", value.coerceIn(0, 2)).apply() }
    var floatingBarFontSp: Int
        get() = if (ready) sp.getInt("floatingBarFontSp", 13).coerceIn(11, 26) else 13
        set(value) { if (ready) sp.edit().putInt("floatingBarFontSp", value.coerceIn(11, 26)).apply() }
    var floatingBarShadow: Boolean
        get() = if (ready) sp.getBoolean("floatingBarShadow", true) else true
        set(value) { if (ready) sp.edit().putBoolean("floatingBarShadow", value).apply() }
    var floatingBarBg: Int
        get() = if (ready) sp.getInt("floatingBarBg", 2).coerceIn(0, 2) else 2
        set(value) { if (ready) sp.edit().putInt("floatingBarBg", value.coerceIn(0, 2)).apply() }
    var floatingBarBgAlpha: Int
        get() = if (ready) sp.getInt("floatingBarBgAlpha", 55).coerceIn(0, 100) else 55
        set(value) { if (ready) sp.edit().putInt("floatingBarBgAlpha", value.coerceIn(0, 100)).apply() }

    // ---------- 系统播放界面歌词（通知栏 / 锁屏 / 蓝牙） ----------

    /** 通知栏卡片第二行显示当前歌词，并把歌词写进副标题 */
    /** 歌词译文行显示（在线源译文，默认开） */
    var showLyricTranslation: Boolean
        get() = if (ready) sp.getBoolean("showLyricTranslation", true) else true
        set(value) { if (ready) sp.edit().putBoolean("showLyricTranslation", value).apply() }

    var lyricInNotification: Boolean
        get() = if (ready) sp.getBoolean("lyricInNotification", true) else true
        set(value) { if (ready) sp.edit().putBoolean("lyricInNotification", value).apply() }

    /**
     * 锁屏歌词「借用」歌手那一行。
     * Android 13+ 的锁屏播放器由 SystemUI 渲染，只显示 title / artist 两行，
     * 不认副标题字段，所以要把歌词塞进 artist 才能在锁屏上看到（代价是那一行不再是歌手名）。
     */
    var lyricReplaceArtist: Boolean
        get() = if (ready) sp.getBoolean("lyricReplaceArtist", true) else true
        set(value) { if (ready) sp.edit().putBoolean("lyricReplaceArtist", value).apply() }

    /** 蓝牙音频播放时仍用歌手行显示锁屏歌词；部分 AVRCP 设备可能因此忽略更新。 */
    var lyricLockscreenPriorityOnBluetooth: Boolean
        get() = if (ready) sp.getBoolean("lyricLockscreenPriorityOnBluetooth", false) else false
        set(value) { if (ready) sp.edit().putBoolean("lyricLockscreenPriorityOnBluetooth", value).apply() }

    /** 把歌词写进专辑字段，让车机 / 蓝牙设备的 AVRCP 能读到（会占用「专辑」那一行） */
    var lyricToBluetooth: Boolean
        get() = if (ready) sp.getBoolean("lyricToBluetooth", true) else true
        set(value) { if (ready) sp.edit().putBoolean("lyricToBluetooth", value).apply() }

    // ---------- 歌词时间轴偏移 ----------

    private fun offsetKey(songId: Long) = "lyricOffset_$songId"

    /** 全局默认偏移（ms）：正值 = 歌词提前显示，负值 = 延后 */
    var lyricOffsetDefault: Long
        get() = if (ready) sp.getLong("lyricOffsetDefault", 0L) else 0L
        set(value) {
            if (ready) sp.edit().putLong("lyricOffsetDefault", value.coerceIn(-10_000L, 10_000L)).apply()
        }

    /** 单曲偏移，没单独调过就用全局默认 */
    fun lyricOffset(songId: Long): Long {
        if (!ready || songId == 0L) return 0L
        val key = offsetKey(songId)
        return if (sp.contains(key)) sp.getLong(key, 0L) else lyricOffsetDefault
    }

    fun setLyricOffset(songId: Long, ms: Long) {
        if (!ready || songId == 0L) return
        sp.edit().putLong(offsetKey(songId), ms.coerceIn(-10_000L, 10_000L)).apply()
    }

    fun clearLyricOffset(songId: Long) {
        if (!ready || songId == 0L) return
        sp.edit().remove(offsetKey(songId)).apply()
    }

    // ---------- 上次播放（退出后恢复） ----------

    /** 上次播放的队列 / 进度快照 */
    data class SavedSession(
        val ids: List<Long>,
        val index: Int,
        val position: Long,
        val playing: Boolean,
        /** 3.4.9：退出前正在播放的歌曲 id。恢复时按 id 定位，不再只靠 index。 */
        val currentId: Long = 0L,
        /** 3.4.13：退出前的随机播放开关。 */
        val shuffle: Boolean = false,
        /** 3.4.13：退出前的循环模式（Player.REPEAT_MODE_*）。 */
        val repeat: Int = 0,
    )

    /** 启动时恢复上次播放的歌曲（暂停态，不自动出声） */
    var restoreLastSession: Boolean
        get() = if (ready) sp.getBoolean("restoreLastSession", true) else true
        set(value) { if (ready) sp.edit().putBoolean("restoreLastSession", value).apply() }

    /**
     * 歌曲之间的交叉淡入淡出时长（秒），0 = 关闭（退化成 gapless 无缝直切）。
     * 上限 12 秒是 Apple Music 的设置范围，超过这个值一首 3 分钟的歌会显得很怪。
     */
    var crossfadeSeconds: Int
        get() = if (ready) sp.getInt("crossfadeSeconds", 6).coerceIn(0, 12) else 6
        set(value) {
            if (ready) sp.edit().putInt("crossfadeSeconds", value.coerceIn(0, 12)).apply()
        }

    /**
     * 切歌过渡方式：
     * - [TRANSITION_CUT] 直接切换（gapless，无损格式本身无缝）
     * - [TRANSITION_FADE] 淡出淡入（上一首自己淡出，下一首从头淡入，中间极短静音）
     * - [TRANSITION_MIX] 混音衔接（上一首尾与下一首头真正叠在一起，双播放器交叉淡化）
     */
    var transitionMode: Int
        get() = if (ready) sp.getInt("transitionMode", TRANSITION_MIX).coerceIn(0, 2) else TRANSITION_MIX
        set(value) {
            if (ready) sp.edit().putInt("transitionMode", value.coerceIn(0, 2)).apply()
        }

    const val TRANSITION_CUT = 0
    const val TRANSITION_FADE = 1
    const val TRANSITION_MIX = 2

    /**
     * 同一张专辑里的连续曲目不做交叉。
     *
     * 这是照搬 Apple Music 的行为（官方说明：连续播放同一张专辑的曲目时会自动关闭 crossfade），
     * 因为专辑是一个完整的作品，曲目之间的接缝本来就是作者排好的（尤其古典、概念专辑、
     * 现场录音，很多是首尾相连的）。默认开着。
     */
    /**
     * 智能混音（AutoMix）：混音衔接时先分析两首歌的节拍，
     * 让下一首的强拍落在当前曲的小节边界上，低频先换、高频后换。
     * 分析不稳（古典/现场/在线流）自动回退普通交叉淡化。默认开。
     */
    var autoMix: Boolean
        get() = if (ready) sp.getBoolean("autoMix", true) else true
        set(value) { if (ready) sp.edit().putBoolean("autoMix", value).apply() }

    /**
     * 智能混音强度档（0 轻柔 / 1 标准 / 2 强劲，见 AutoMixStrength）：
     * 选档时交叉时长同步到该档默认值，之后高级滑杆改时长不影响曲线与节拍门槛。
     */
    var autoMixStrength: Int
        get() = if (ready) sp.getInt("autoMixStrength", 1).coerceIn(0, 2) else 1
        set(value) { if (ready) sp.edit().putInt("autoMixStrength", value.coerceIn(0, 2)).apply() }

    var albumGapless: Boolean
        get() = if (ready) sp.getBoolean("albumGapless", true) else true
        set(value) { if (ready) sp.edit().putBoolean("albumGapless", value).apply() }

    // ---------- 首页天气 / 睡眠定时 / 倍速默认 ----------

    /** 首页问候天气总开关：关掉不定位、不请求、不显示天气行，场景歌单退化为纯时段。 */
    var weatherEnabled: Boolean
        get() = if (ready) sp.getBoolean("weatherEnabled", true) else true
        set(value) { if (ready) sp.edit().putBoolean("weatherEnabled", value).apply() }

    /**
     * 睡眠定时默认分钟数（0 = 不自动）。>0 时每次打开 App 首次开始播放
     * 自动开启一次该时长的睡眠定时，之后手动取消/重设不受影响。
     */
    var sleepTimerDefaultMinutes: Int
        get() = PlaybackDefaults.normalizeSleepMinutes(
            if (ready) sp.getInt("sleepTimerDefaultMinutes", 0) else 0,
        )
        set(value) {
            if (ready) sp.edit()
                .putInt("sleepTimerDefaultMinutes", PlaybackDefaults.normalizeSleepMinutes(value))
                .apply()
        }

    /** 睡眠定时到点等当前曲放完再停（关 = 到点立刻暂停） */
    var sleepWaitTrackEnd: Boolean
        get() = if (ready) sp.getBoolean("sleepWaitTrackEnd", false) else false
        set(value) { if (ready) sp.edit().putBoolean("sleepWaitTrackEnd", value).apply() }

    /**
     * 同时播放：开 = 不抢占音频焦点（handleAudioFocus=false），
     * 可与其他应用同时出声；关 = 标准行为（来电/其它 App 播放时让出）。
     */
    var allowSimultaneousPlay: Boolean
        get() = if (ready) sp.getBoolean("allowSimultaneousPlay", false) else false
        set(value) {
            if (ready) sp.edit().putBoolean("allowSimultaneousPlay", value).apply()
        }

    /** 播放倍速默认值：启动时应用，设置里改动立即生效。 */
    var playbackSpeedDefault: Float
        get() = PlaybackDefaults.normalizeSpeed(
            if (ready) sp.getFloat("playbackSpeedDefault", 1f) else 1f,
        )
        set(value) {
            if (ready) sp.edit()
                .putFloat("playbackSpeedDefault", PlaybackDefaults.normalizeSpeed(value))
                .apply()
        }

    // ---------- 在线补全 ----------

    /** 总开关：允许联网补封面 / 歌词 / 歌曲详情 */
    var onlineEnabled: Boolean
        get() = if (ready) sp.getBoolean("onlineEnabled", true) else true
        set(value) { if (ready) sp.edit().putBoolean("onlineEnabled", value).apply() }

    /** 本地找不到歌词时自动去 QQ音乐 / 网易云查一次 */
    var onlineAutoLyrics: Boolean
        get() = if (ready) sp.getBoolean("onlineAutoLyrics", true) else true
        set(value) { if (ready) sp.edit().putBoolean("onlineAutoLyrics", value).apply() }

    /** 没有内嵌封面时自动去 QQ音乐 / 网易云找封面并缓存 */
    var onlineAutoCover: Boolean
        get() = if (ready) sp.getBoolean("onlineAutoCover", true) else true
        set(value) { if (ready) sp.edit().putBoolean("onlineAutoCover", value).apply() }

    /**
     * Navidrome 根目录「全部歌曲」每页条数。0 = 自动按网络快慢动态调整（50~200），
     * 其它值为用户手动指定的固定条数（20~200）。
     */
    var subsonicPageSize: Int
        get() = if (ready) sp.getInt("subsonicPageSize", 0) else 0
        set(value) { if (ready) sp.edit().putInt("subsonicPageSize", value.coerceIn(0, 200)).apply() }
    // ---------- 耳机 / 蓝牙 ----------

    /**
     * 由 App 接管耳机线控与蓝牙（AVRCP）按键：
     * 单击播放暂停、双击下一首、三击上一首。关掉就交回系统默认（只有单击，没有三击）。
     */
    var headsetButtons: Boolean
        get() = if (ready) sp.getBoolean("headsetButtons", true) else true
        set(value) { if (ready) sp.edit().putBoolean("headsetButtons", value).apply() }

    /** 蓝牙 / 车机断开时自动暂停（部分车机熄火不发 becoming-noisy，靠设备回调兜底） */
    var pauseOnBtDisconnect: Boolean
        get() = if (ready) sp.getBoolean("pauseOnBtDisconnect", true) else true
        set(value) { if (ready) sp.edit().putBoolean("pauseOnBtDisconnect", value).apply() }

    /** 同一个蓝牙回来时，只有「上次是因为断开才停的」才自动继续，其它情况绝不主动出声 */
    var resumeOnBtReconnect: Boolean
        get() = if (ready) sp.getBoolean("resumeOnBtReconnect", true) else true
        set(value) { if (ready) sp.edit().putBoolean("resumeOnBtReconnect", value).apply() }

    fun transitionModeName(mode: Int): String = when (mode) {
        TRANSITION_CUT -> "直接切换"
        TRANSITION_FADE -> "淡出淡入"
        else -> "混音衔接"
    }

    /**
     * 记下当前队列。只存歌曲 id（MediaStore 的 _ID），
     * 恢复时再到曲库里换成 Song/MediaItem，这样歌曲信息变了也不会错位。
     *
     * 3.4.9：
     * - 不再截断到 600 首——用户曲库可能有几千首，截断会让第 600 首之后的歌
     *   恢复成错误的歌，播放列表也只剩 600 首（GitHub Musify #956 / Finamp #1785
     *   同样指出按上限截断队列会丢歌）。
     * - 队列 id 串只在「队列或当前下标变化」时写；播放中每 5 秒只更新进度，
     *   几千首的 id 串不会反复落盘。
     * - 额外保存当前歌曲 id，恢复时按 id 定位，避免歌曲被删后 index 错位。
     */
    fun saveSession(
        ids: List<Long>,
        index: Int,
        position: Long,
        playing: Boolean,
        shuffle: Boolean = false,
        repeat: Int = 0,
    ) {
        if (!ready || ids.isEmpty()) return
        runCatching {
            val raw = ids.joinToString(",")
            val idx = index.coerceIn(0, ids.lastIndex)
            val currentId = ids[idx]
            val queueChanged = sp.getString("lastSessionIds", null) != raw ||
                sp.getInt("lastSessionIndex", -1) != idx
            val editor = sp.edit()
            if (queueChanged) {
                editor.putString("lastSessionIds", raw)
                    .putInt("lastSessionIndex", idx)
                    .putLong("lastSessionCurrentId", currentId)
            }
            editor.putLong("lastSessionPosition", position.coerceAtLeast(0L))
                .putBoolean("lastSessionPlaying", playing)
                // 3.4.13：随机/循环模式每次都写（切换时切歌/暂停不一定发生），
                // 且不受 queueChanged 节流影响，否则开着随机退出会存成关。
                .putBoolean("lastSessionShuffle", shuffle)
                .putInt("lastSessionRepeat", repeat)
                .apply()
        }
    }

    fun loadSession(): SavedSession? {
        if (!ready) return null
        val raw = sp.getString("lastSessionIds", null) ?: return null
        val ids = raw.split(",").mapNotNull { it.trim().toLongOrNull() }.filter { it != 0L }
        if (ids.isEmpty()) return null
        val idx = sp.getInt("lastSessionIndex", 0).coerceIn(0, ids.lastIndex)
        val savedCurrent = sp.getLong("lastSessionCurrentId", 0L)
        // 兼容旧存档：没有 currentId 时用 index 处的 id 兜底。
        val currentId = if (savedCurrent != 0L && ids.contains(savedCurrent)) savedCurrent else ids[idx]
        return SavedSession(
            ids = ids,
            index = idx,
            position = sp.getLong("lastSessionPosition", 0L).coerceAtLeast(0L),
            playing = sp.getBoolean("lastSessionPlaying", false),
            currentId = currentId,
            shuffle = sp.getBoolean("lastSessionShuffle", false),
            repeat = PlayMode.normalize(sp.getInt("lastSessionRepeat", 0)),
        )
    }

    // ---------- 通知 / 小米焦点通知 ----------

    /** 是否在媒体通知里附带 miui.focus.param（小米焦点通知 / 超级岛） */
    /**
     * 是否给通知附加小米 `miui.focus.param`。
     *
     * 默认关闭：这个参数只有在系统给了焦点通知权限时才被正确解析，
     * 侧载包没权限时带上它，部分 HyperOS 版本会把整条通知吞掉——反而连普通播放条都没了。
     * 想要超级岛的用户自己到设置里打开即可。
     */
    var focusNotification: Boolean
        // key 换了：老版本默认 true，SP 里可能残留 true，会继续把 `miui.focus.param` 塞进通知，
        // 没有焦点通知权限时部分 HyperOS 会直接吞掉整条通知。换 key 让所有老用户回到 false。
        get() = if (ready) sp.getBoolean("focusNotificationV2", false) else false
        set(value) { if (ready) sp.edit().putBoolean("focusNotificationV2", value).apply() }

    /** 通知权限是否已经问过（决定是再弹系统对话框还是直接跳设置页） */
    var notifAsked: Boolean
        get() = if (ready) sp.getBoolean("notifAsked", false) else false
        set(value) { if (ready) sp.edit().putBoolean("notifAsked", value).apply() }

    // ---------- 音效 ----------

    fun saveEffect(state: EffectState) {
        if (!ready) return
        runCatching {
            val json = JSONObject()
                .put("v", 2)
                .put("presetId", state.presetId)
                .put("enabled", state.enabled)
                .put("normalizationEnabled", state.normalizationEnabled)
                .put("bassMaxEnabled", state.bassMaxEnabled)
                .put("profile", EffectProfileJson.encode(state.profile))
                // 旧字段保留：回滚旧版本时设置不丢
                .put("bass", state.bass)
                .put("mid", state.mid)
                .put("treble", state.treble)
                .put("surround", state.surround)
                .put("loudness", state.loudness)
            sp.edit().putString("effect", json.toString()).apply()
        }
    }

    fun loadEffect(): EffectState? {
        if (!ready) return null
        return runCatching {
            val json = JSONObject(sp.getString("effect", null) ?: return null)
            val profileJson = json.optString("profile", "")
            val profile = if (profileJson.isNotBlank()) {
                EffectProfileJson.decode(profileJson, trustCategory = true)
                    ?: EffectPresets.find(json.optString("presetId")) ?: EffectPresets.off
            } else {
                // 旧版三锚点迁移
                EffectPresets.fromLegacy(
                    presetId = json.getString("presetId"),
                    bass = json.getInt("bass"),
                    mid = json.getInt("mid"),
                    treble = json.getInt("treble"),
                    surround = json.getInt("surround"),
                    loudness = json.getInt("loudness"),
                )
            }
            EffectState(
                profile = profile,
                enabled = json.optBoolean("enabled", true),
                normalizationEnabled = json.optBoolean("normalizationEnabled", false),
                bassMaxEnabled = json.optBoolean("bassMaxEnabled", false),
            )
        }.getOrNull()
    }

    fun saveCustomEffectProfiles(profiles: List<EffectProfile>) {
        if (!ready) return
        runCatching {
            sp.edit().putString("effectCustomProfiles", EffectProfileJson.encodeList(profiles)).apply()
        }
    }

    /** 按设备音效档案：key -> (label, EffectState) */
    fun saveDeviceEffect(key: String, label: String, state: EffectState) {
        if (!ready || key.isBlank()) return
        runCatching {
            val root = JSONObject(sp.getString("effectDevices", "{}") ?: "{}")
            root.put(key, JSONObject()
                .put("label", label)
                .put("enabled", state.enabled)
                .put("normalizationEnabled", state.normalizationEnabled)
                .put("bassMaxEnabled", state.bassMaxEnabled)
                .put("profile", EffectProfileJson.encode(state.profile)))
            sp.edit().putString("effectDevices", root.toString()).apply()
        }
    }

    fun loadDeviceEffect(key: String): EffectState? {
        if (!ready || key.isBlank()) return null
        return runCatching {
            val root = JSONObject(sp.getString("effectDevices", "{}") ?: "{}")
            val obj = root.optJSONObject(key) ?: return null
            val profile = EffectProfileJson.decode(
                obj.optString("profile", ""), trustCategory = true) ?: return null
            EffectState(
                profile = profile,
                enabled = obj.optBoolean("enabled", true),
                normalizationEnabled = obj.optBoolean("normalizationEnabled", false),
                bassMaxEnabled = obj.optBoolean("bassMaxEnabled", false),
                deviceKey = key,
                deviceLabel = obj.optString("label", ""),
            )
        }.getOrNull()
    }

    fun loadCustomEffectProfiles(): List<EffectProfile> {
        if (!ready) return emptyList()
        return runCatching {
            EffectProfileJson.decodeList(sp.getString("effectCustomProfiles", "[]") ?: "[]")
        }.getOrDefault(emptyList())
    }

    // ---------- 扫描目录黑白名单 ----------
    /** 0 全部 / 1 白名单只扫所选 / 2 黑名单排除所选（见 ScanFilter） */
    var scanMode: Int
        get() = if (ready) sp.getInt("scanMode", 0).coerceIn(0, 2) else 0
        set(value) { if (ready) sp.edit().putInt("scanMode", value.coerceIn(0, 2)).apply() }
    var scanDirs: Set<String>
        get() = if (ready) sp.getStringSet("scanDirs", emptySet()) ?: emptySet() else emptySet()
        set(value) { if (ready) sp.edit().putStringSet("scanDirs", value).apply() }

    // ---------- 3.4.15：MusicFree 插件 ----------

    /** 是否启用 MusicFree 插件（默认关闭，用户导入插件后自行开启；存储键沿用旧 jsSourceEnabled） */
    var pluginEnabled: Boolean
        get() = if (ready) sp.getBoolean("jsSourceEnabled", false) else false
        set(value) { if (ready) sp.edit().putBoolean("jsSourceEnabled", value).apply() }

    /** 下载默认音质（音质档位 key，见 DownloadQuality） */
    var downloadQuality: String
        get() = if (ready) sp.getString("downloadQuality", "320k") ?: "320k" else "320k"
        set(value) { if (ready) sp.edit().putString("downloadQuality", value).apply() }

    /** 在线播放音质（音质档位 key，默认 320k；解析失败自动降档，能播优先） */
    var playQuality: String
        get() = if (ready) sp.getString("playQuality", "320k") ?: "320k" else "320k"
        set(value) { if (ready) sp.edit().putString("playQuality", value).apply() }

    /** 移动网络（计费网络）下允许播放在线/Navidrome 曲目（默认开，保持原行为） */
    var cellularPlayAllowed: Boolean
        get() = if (ready) sp.getBoolean("cellularPlayAllowed", true) else true
        set(value) {
            if (ready) sp.edit().putBoolean("cellularPlayAllowed", value).apply()
        }

    /** 移动网络（计费网络）下允许下载（默认开；关时排队等非计费网络） */
    var cellularDownloadAllowed: Boolean
        get() = if (ready) sp.getBoolean("cellularDownloadAllowed", true) else true
        set(value) {
            if (ready) sp.edit().putBoolean("cellularDownloadAllowed", value).apply()
        }

    /** 下载队列并发数 1..5（默认 2，改动立即影响调度） */
    var downloadConcurrency: Int
        get() = if (ready) sp.getInt("downloadConcurrency", 2).coerceIn(1, 5) else 2
        set(value) { if (ready) sp.edit().putInt("downloadConcurrency", value.coerceIn(1, 5)).apply() }

    /** 下载目录 SAF tree Uri（空 = App 私有 downloads 目录）；改后只影响新下载 */
    var downloadTreeUri: String
        get() = if (ready) sp.getString("downloadTreeUri", "") ?: "" else ""
        set(value) { if (ready) sp.edit().putString("downloadTreeUri", value).apply() }

    /** 下载目录显示名（SAF 目录名，设置页展示用） */
    var downloadTreeName: String
        get() = if (ready) sp.getString("downloadTreeName", "") ?: "" else ""
        set(value) { if (ready) sp.edit().putString("downloadTreeName", value).apply() }

    /** LrcAPI 自建歌词/封面服务地址（空 = 不启用，补全走四源） */
    var lrcApiBase: String
        get() = if (ready) sp.getString("lrcApiBase", "") ?: "" else ""
        set(value) { if (ready) sp.edit().putString("lrcApiBase", value.trim()).apply() }

    /** LrcAPI 鉴权 key：Keystore AES-GCM 加密落盘，明文只在内存与请求头里，不进日志 */
    var lrcApiAuth: String
        get() = if (ready) SecretBox.decrypt(sp.getString("lrcApiAuthEnc", "")) else ""
        set(value) {
            if (ready) sp.edit().putString("lrcApiAuthEnc", SecretBox.encrypt(value.trim())).apply()
        }

    // ---------- WebDAV 备份 ----------
    var webDavBackupUrl: String
        get() = if (ready) sp.getString("webDavBackupUrl", "") ?: "" else ""
        set(value) { if (ready) sp.edit().putString("webDavBackupUrl", value.trim()).apply() }
    var webDavBackupUser: String
        get() = if (ready) sp.getString("webDavBackupUser", "") ?: "" else ""
        set(value) { if (ready) sp.edit().putString("webDavBackupUser", value.trim()).apply() }
    var webDavBackupFile: String
        get() = if (ready) sp.getString("webDavBackupFile", "mumusic-backup.json") ?: "mumusic-backup.json" else "mumusic-backup.json"
        set(value) { if (ready) sp.edit().putString("webDavBackupFile", value.trim().ifBlank { "mumusic-backup.json" }).apply() }
    /** WebDAV 密码：Keystore AES-GCM 加密落盘，不进备份、不进日志 */
    var webDavBackupPassword: String
        get() = if (ready) SecretBox.decrypt(sp.getString("webDavBackupPasswordEnc", "")) else ""
        set(value) {
            if (ready) sp.edit().putString("webDavBackupPasswordEnc", SecretBox.encrypt(value)).apply()
        }

    /** 插件列表：JSON 数组（存储键沿用旧 jsSources，旧 LX 记录 protocol=lx 保留但不支持） */
    var pluginListJson: String
        get() = if (ready) sp.getString("jsSources", "[]") ?: "[]" else "[]"
        set(value) { if (ready) sp.edit().putString("jsSources", value).apply() }

    /** 插件订阅源列表：JSON 数组（见 PluginSubscriptions，URL 只存本机） */
    var pluginSubscriptionsJson: String
        get() = if (ready) sp.getString("pluginSubscriptions", "[]") ?: "[]" else "[]"
        set(value) {
            if (ready) sp.edit().putString("pluginSubscriptions", value).apply()
        }

    /** 启动时自动更新插件（订阅源 + srcUrl，默认关，用户在设置页开启） */
    var pluginAutoUpdate: Boolean
        get() = if (ready) sp.getBoolean("pluginAutoUpdate", false) else false
        set(value) {
            if (ready) sp.edit().putBoolean("pluginAutoUpdate", value).apply()
        }
}
