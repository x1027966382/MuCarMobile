package com.mucar.player.ui

import com.mucar.player.audio.AutoMixStrength
import com.mucar.player.data.PlaybackDefaults

/**
 * 设置页打磨的纯逻辑（无 Android 依赖，可单测）：
 * 最近使用、列表行当前值、各分区默认值判定、版本比较与更新日志、
 * GitHub Release JSON 解析、下载批量选择。
 * 实际持久化/联网/删文件在 Prefs / SettingsAbout / OnlineDownloader。
 */

// ---------- 最近使用 ----------

/**
 * 最近改动/打开过的设置项（anchor 列表，最近在前）。
 * 只保留仍存在于搜索索引的 anchor，旧版本残留或手改数据自动过滤。
 */
object SettingsRecent {

    const val MAX = 5

    fun parse(raw: String?, validAnchors: Set<String>): List<String> =
        raw.orEmpty().split(",")
            .map { it.trim() }
            .filter { it in validAnchors }
            .distinct()
            .take(MAX)

    fun serialize(anchors: List<String>): String = anchors.joinToString(",")

    /** 记录一次使用：移到最前、去重、截断；未知 anchor 原样返回。 */
    fun push(current: List<String>, anchor: String, validAnchors: Set<String>): List<String> {
        if (anchor !in validAnchors) return current
        return (listOf(anchor) + current.filter { it != anchor }).take(MAX)
    }
}

// ---------- 列表行当前值 ----------

/**
 * 设置列表行右侧的当前值文本（iOS 设置风格：灰字值 + 箭头）。
 * 返回 null 表示该行没有可展示的当前值（如动作型入口）。
 * glass/js/version 不在 SettingsState 里，由调用方读好传入。
 */
object SettingsValues {

    private fun onOff(v: Boolean): String = if (v) "开" else "关"

    /** 歌词填色名，与 LyricsView.LyricAccentColors 顺序一致。 */
    val LYRIC_COLOR_NAMES = listOf("紫", "青", "粉", "橙", "蓝", "绿", "白")

    fun lyricColorName(index: Int): String =
        LYRIC_COLOR_NAMES.getOrElse(index) { "第 ${index + 1} 种" }

    fun transitionLabel(state: SettingsState): String = when (state.transitionMode) {
        0 -> "直接切换"
        1 -> "淡出淡入 · ${state.crossfadeSeconds}s"
        else -> if (state.autoMix) {
            "混音衔接 · ${AutoMixStrength.label(state.autoMixStrength)} · ${state.crossfadeSeconds}s"
        } else {
            "混音衔接 · ${state.crossfadeSeconds}s"
        }
    }

    fun effectPresetLabel(state: SettingsState): String =
        if (state.effectEnabled) state.effectPresetName
        else "已关闭 · ${state.effectPresetName}"

    fun subsonicPageSizeLabel(size: Int): String =
        if (size <= 0) "自动" else "每页 $size 首"

    // 设置首页分类行右侧摘要
    fun appearanceSummary(state: SettingsState, glassEnabled: Boolean): String =
        "纯黑 · 取色${onOff(state.dynamicColor)} · 玻璃${onOff(glassEnabled)}"

    fun playbackSummary(state: SettingsState): String = transitionLabel(state)

    fun lyricsSummary(state: SettingsState): String =
        "锁屏歌词${onOff(state.lyricReplaceArtist)} · 浮动${onOff(state.floatingLyrics)}"

    fun librarySummary(state: SettingsState, jsEnabled: Boolean): String =
        "在线补全${onOff(state.onlineEnabled)} · JS 音源${onOff(jsEnabled)}"

    fun networkSummary(state: SettingsState): String =
        if (state.subsonicServers.isEmpty()) "未添加服务器"
        else "${state.subsonicServers.size} 台服务器"

    /** 单个设置项的当前值（搜索结果 / 最近使用行右侧）。 */
    fun valueFor(
        anchor: String,
        state: SettingsState,
        glassEnabled: Boolean,
        jsEnabled: Boolean,
        versionName: String,
    ): String? = when (anchor) {
        "appearance.dynamicColor" -> onOff(state.dynamicColor)
        "appearance.glass" -> onOff(glassEnabled)
        "appearance.lyricsColor" -> lyricColorName(state.lyricsColor)
        "appearance.weather" -> onOff(state.weatherEnabled)
        "playback.restore" -> onOff(state.restoreLastSession)
        "playback.headset" -> onOff(state.headsetButtons)
        "playback.btDisconnect" -> onOff(state.pauseOnBtDisconnect)
        "playback.btReconnect" -> onOff(state.resumeOnBtReconnect)
        "playback.transition" -> transitionLabel(state)
        "playback.albumGapless" -> onOff(state.albumGapless)
        "playback.autoMix" -> onOff(state.autoMix)
        "playback.autoMixStrength" ->
            if (state.autoMix) AutoMixStrength.label(state.autoMixStrength) else "智能混音已关"
        "playback.effectPreset" -> effectPresetLabel(state)
        "playback.sleepDefault" ->
            if (state.sleepTimerDefault == 0) "关" else "${state.sleepTimerDefault} 分钟"
        "playback.speedDefault" -> PlaybackDefaults.speedLabel(state.playbackSpeedDefault)
        "lyrics.floating" -> onOff(state.floatingLyrics)
        "lyrics.lockscreenNav" -> "锁屏${onOff(state.lyricReplaceArtist)}"
        "lyrics.notificationNav" -> "超级岛${onOff(state.focusNotification)}"
        "lockscreen.inNotification" -> onOff(state.lyricInNotification)
        "lockscreen.replaceArtist" -> onOff(state.lyricReplaceArtist)
        "lockscreen.toBluetooth" -> onOff(state.lyricToBluetooth)
        "lockscreen.btPriority" -> onOff(state.lyricLockscreenPriorityOnBluetooth)
        "notification.focus" -> onOff(state.focusNotification)
        "library.onlineNav" -> onOff(state.onlineEnabled)
        "library.jsNav" -> onOff(jsEnabled)
        "online.enabled" -> onOff(state.onlineEnabled)
        "online.autoLyrics" -> onOff(state.onlineAutoLyrics)
        "online.autoCover" -> onOff(state.onlineAutoCover)
        "js.enabled" -> onOff(jsEnabled)
        "network.navidrome" -> networkSummary(state)
        "network.pageSize" -> subsonicPageSizeLabel(state.subsonicPageSize)
        "about.version", "about.update" -> "v$versionName"
        else -> null
    }
}

// ---------- 分区重置默认值 ----------

/**
 * 可重置的设置分区。重置只恢复偏好开关/数值，绝不删数据：
 * 歌曲、歌单、收藏、下载、服务器、JS 脚本、缓存、音效自定义档案都不动。
 * 默认值与 Prefs 各属性的默认值保持一致，改默认时两边一起改。
 */
enum class SettingsResetSection(
    val title: String,
    val anchor: String,
    val retainedNote: String,
) {
    Appearance(
        "外观", "reset.appearance",
        "封面动态取色、玻璃质感、歌词填色、首页天气恢复默认。",
    ),
    Playback(
        "播放", "reset.playback",
        "恢复播放、耳机蓝牙、衔接与智能混音、睡眠与倍速默认恢复默认；音效预设不重置。",
    ),
    Lyrics(
        "歌词与通知", "reset.lyrics",
        "浮动歌词、锁屏/通知/蓝牙歌词、超级岛恢复默认；歌词文件与偏移不动。",
    ),
    Library(
        "媒体库", "reset.library",
        "在线补全三个开关恢复默认；JS 音源脚本与启用状态、曲库数据不动。",
    ),
    Network(
        "网络与存储", "reset.network",
        "Navidrome 每页条数恢复自动；服务器、缓存与已下载歌曲不动。",
    ),
}

object SettingsDefaults {

    // 与 Prefs 默认值一致
    const val DYNAMIC_COLOR = true
    const val GLASS = true
    const val LYRICS_COLOR = 0
    const val WEATHER = true

    const val RESTORE_LAST_SESSION = true
    const val HEADSET_BUTTONS = true
    const val PAUSE_ON_BT_DISCONNECT = true
    const val RESUME_ON_BT_RECONNECT = true
    const val TRANSITION_MODE = 2 // 混音衔接
    const val CROSSFADE_SECONDS = 6
    const val ALBUM_GAPLESS = true
    const val AUTO_MIX = true
    const val AUTO_MIX_STRENGTH = 1 // 标准
    const val SLEEP_TIMER_DEFAULT = 0
    const val PLAYBACK_SPEED_DEFAULT = 1f

    const val FLOATING_LYRICS = false
    const val LYRIC_IN_NOTIFICATION = true
    const val LYRIC_REPLACE_ARTIST = true
    const val LYRIC_TO_BLUETOOTH = true
    const val LYRIC_LOCKSCREEN_PRIORITY_BT = false
    const val FOCUS_NOTIFICATION = false

    const val ONLINE_ENABLED = true
    const val ONLINE_AUTO_LYRICS = true
    const val ONLINE_AUTO_COVER = true

    const val SUBSONIC_PAGE_SIZE = 0 // 自动

    /** 本分区是否已经全是默认值（重置行据此显示「已是默认」）。 */
    fun isAtDefaults(
        section: SettingsResetSection,
        state: SettingsState,
        glassEnabled: Boolean,
    ): Boolean = when (section) {
        SettingsResetSection.Appearance ->
            state.dynamicColor == DYNAMIC_COLOR &&
                glassEnabled == GLASS &&
                state.lyricsColor == LYRICS_COLOR &&
                state.weatherEnabled == WEATHER
        SettingsResetSection.Playback ->
            state.restoreLastSession == RESTORE_LAST_SESSION &&
                state.headsetButtons == HEADSET_BUTTONS &&
                state.pauseOnBtDisconnect == PAUSE_ON_BT_DISCONNECT &&
                state.resumeOnBtReconnect == RESUME_ON_BT_RECONNECT &&
                state.transitionMode == TRANSITION_MODE &&
                state.crossfadeSeconds == CROSSFADE_SECONDS &&
                state.albumGapless == ALBUM_GAPLESS &&
                state.autoMix == AUTO_MIX &&
                state.autoMixStrength == AUTO_MIX_STRENGTH &&
                state.sleepTimerDefault == SLEEP_TIMER_DEFAULT &&
                state.playbackSpeedDefault == PLAYBACK_SPEED_DEFAULT
        SettingsResetSection.Lyrics ->
            state.floatingLyrics == FLOATING_LYRICS &&
                state.lyricInNotification == LYRIC_IN_NOTIFICATION &&
                state.lyricReplaceArtist == LYRIC_REPLACE_ARTIST &&
                state.lyricToBluetooth == LYRIC_TO_BLUETOOTH &&
                state.lyricLockscreenPriorityOnBluetooth == LYRIC_LOCKSCREEN_PRIORITY_BT &&
                state.focusNotification == FOCUS_NOTIFICATION
        SettingsResetSection.Library ->
            state.onlineEnabled == ONLINE_ENABLED &&
                state.onlineAutoLyrics == ONLINE_AUTO_LYRICS &&
                state.onlineAutoCover == ONLINE_AUTO_COVER
        SettingsResetSection.Network ->
            state.subsonicPageSize == SUBSONIC_PAGE_SIZE
    }
}

// ---------- 版本比较 / 检查更新 ----------

enum class UpdateStatus { UPDATE_AVAILABLE, UP_TO_DATE, LOCAL_AHEAD, UNKNOWN }

object VersionCompare {

    /**
     * 解析版本号：剥掉 v 前缀与 -buildNN 后缀，只比数字段。
     * CI 的 tag 是 v1.4.6-build31，versionName 是 1.4.6——同版本不同 build
     * 不算更新，避免已装正式版还反复提示。解析失败返回 null。
     */
    fun parse(raw: String?): List<Int>? {
        val core = raw?.trim()?.removePrefix("v")?.removePrefix("V")
            ?.substringBefore('-')?.substringBefore('+')
            ?.takeIf { it.isNotBlank() } ?: return null
        val parts = core.split('.')
        if (parts.isEmpty() || parts.size > 4) return null
        val nums = parts.map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
        return nums
    }

    /** -1 / 0 / 1；任一解析失败返回 null。缺位补 0（1.4 == 1.4.0）。 */
    fun compare(a: String?, b: String?): Int? {
        val pa = parse(a) ?: return null
        val pb = parse(b) ?: return null
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x < y) -1 else 1
        }
        return 0
    }

    fun status(currentVersion: String, latestTag: String?): UpdateStatus =
        when (compare(latestTag, currentVersion)) {
            null -> UpdateStatus.UNKNOWN
            1 -> UpdateStatus.UPDATE_AVAILABLE
            0 -> UpdateStatus.UP_TO_DATE
            else -> UpdateStatus.LOCAL_AHEAD
        }
}

data class GithubRelease(
    val tag: String,
    val name: String,
    val htmlUrl: String,
    val publishedAt: String,
    val body: String,
)

object GithubReleaseParser {

    const val REPO = "x1027966382/MuMusic"
    const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"

    /**
     * 从 GitHub releases/latest JSON 里抽字段（正则，不引 org.json 以便纯单测）。
     * html_url 只接受本仓库 releases 下的 https 链接，否则回退到 releases 列表页，
     * 防止异常响应把用户带去别的站点。
     */
    fun parse(json: String): GithubRelease? {
        val tag = stringField(json, "tag_name")?.takeIf { it.isNotBlank() } ?: return null
        val url = stringField(json, "html_url")
            ?.takeIf { it.startsWith("https://github.com/$REPO/releases/") }
            ?: RELEASES_PAGE
        return GithubRelease(
            tag = tag,
            name = stringField(json, "name").orEmpty(),
            htmlUrl = url,
            publishedAt = stringField(json, "published_at").orEmpty(),
            body = stringField(json, "body").orEmpty(),
        )
    }

    private fun stringField(json: String, key: String): String? {
        val match = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""")
            .find(json) ?: return null
        return unescape(match.groupValues[1])
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val e = s[i + 1]) {
                    'n' -> { out.append('\n'); i += 2 }
                    'r' -> { out.append('\r'); i += 2 }
                    't' -> { out.append('\t'); i += 2 }
                    'u' -> {
                        val hex = s.substring(i + 2, minOf(i + 6, s.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null && hex.length == 4) {
                            out.append(code.toChar()); i += 6
                        } else {
                            out.append(e); i += 2
                        }
                    }
                    else -> { out.append(e); i += 2 }
                }
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }
}

// ---------- 更新日志 ----------

data class ChangelogEntry(
    val version: String,
    val title: String,
    val bullets: List<String>,
)

/** 关于页更新日志：新版本在前，发版时在顶部加一条。 */
object Changelog {

    val entries: List<ChangelogEntry> = listOf(
        ChangelogEntry(
            "1.4.7", "修复内存溢出崩溃",
            listOf(
                "修复响度均衡分析把整首歌样本装进内存导致 OOM 崩溃，改为流式测量",
                "快速切歌时旧响度分析自动取消，失败不再写坏缓存",
                "封面与头像改为限尺寸解码，降低内存峰值",
            ),
        ),
        ChangelogEntry(
            "1.4.6", "在线播放与音效库",
            listOf(
                "在线搜索整队播放、下载入库，JS 音源管理与多源竞速解析",
                "歌词：内嵌标签优先于同名 .lrc 与在线补全，通知栏/锁屏逐字进度",
                "音效库：官方与豪华座舱预设、10 段 EQ 曲线、按设备记忆档案、响度均衡",
                "设置：列表显示当前值、最近使用置顶、分区重置、存储占用与下载批量删除、检查更新",
            ),
        ),
        ChangelogEntry(
            "1.4.5", "智能混音修复与黑白新品牌",
            listOf(
                "修复智能混音从未真正生效与切歌顿一下，混音强度三档",
                "iOS 27.2 黑白单色界面，悬浮玻璃标签栏，播放页音量键实时同步",
                "首页继续播放与场景推荐，设置分类重组、搜索与缓存管理",
            ),
        ),
        ChangelogEntry(
            "1.4.4", "更名 MuMusic",
            listOf(
                "由 MuCarMobile 更名为 MuMusic，包名与签名不变可覆盖升级",
                "歌词四平台竞速补全（QQ / 网易云 / 酷狗 / 酷我），逐字歌词优先",
            ),
        ),
        ChangelogEntry(
            "1.4.3", "固定签名",
            listOf(
                "固定签名密钥，之后版本可直接覆盖升级，不再需要卸载重装",
            ),
        ),
    )
}

// ---------- 下载批量选择 ----------

/** 下载列表多选的纯逻辑（path 集合）。 */
object DownloadSelection {

    fun toggle(selected: Set<String>, path: String): Set<String> =
        if (path in selected) selected - path else selected + path

    /** 全选/取消全选：已全选时清空，否则选中全部。 */
    fun toggleAll(selected: Set<String>, allPaths: List<String>): Set<String> =
        if (allPaths.isNotEmpty() && selected.containsAll(allPaths)) emptySet()
        else allPaths.toSet()

    fun isAllSelected(selected: Set<String>, allPaths: List<String>): Boolean =
        allPaths.isNotEmpty() && selected.containsAll(allPaths)

    /** 删除/刷新后把已不存在的 path 从选择集里剔掉。 */
    fun retainExisting(selected: Set<String>, existingPaths: List<String>): Set<String> =
        selected.intersect(existingPaths.toSet())
}
