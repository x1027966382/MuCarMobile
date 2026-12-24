package com.mucar.player.ui

import com.mucar.player.audio.AutoMixStrength
import com.mucar.player.data.PlaybackDefaults

/**
 * 设置页纯逻辑（无 Android 依赖，可单测）：
 * 搜索结果当前值、默认值判定、版本比较、
 * GitHub Release JSON 解析、下载批量选择。
 * 实际持久化/联网/删文件在 Prefs / SettingsAbout / OnlineDownloader。
 */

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

    private fun networkSummary(state: SettingsState): String =
        if (state.subsonicServers.isEmpty()) "未添加服务器"
        else "${state.subsonicServers.size} 台服务器"

    /** 单个设置项的当前值（搜索结果行右侧）。 */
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
        "playback.sleepWaitTrackEnd" -> onOff(state.sleepWaitTrackEnd)
        "playback.simultaneous" -> onOff(state.allowSimultaneousPlay)
        "lyrics.floating" -> onOff(state.floatingLyrics)
        "lockscreen.inNotification" -> onOff(state.lyricInNotification)
        "lockscreen.replaceArtist" -> onOff(state.lyricReplaceArtist)
        "lockscreen.toBluetooth" -> onOff(state.lyricToBluetooth)
        "lockscreen.btPriority" -> onOff(state.lyricLockscreenPriorityOnBluetooth)
        "notification.focus" -> onOff(state.focusNotification)
        "library.jsNav" -> onOff(jsEnabled)
        "online.enabled" -> onOff(state.onlineEnabled)
        "online.autoLyrics" -> onOff(state.onlineAutoLyrics)
        "online.autoCover" -> onOff(state.onlineAutoCover)
        "js.enabled" -> onOff(jsEnabled)
        "network.navidrome" -> networkSummary(state)
        "network.pageSize" -> subsonicPageSizeLabel(state.subsonicPageSize)
        "network.cellularPlay" -> onOff(state.cellularPlayAllowed)
        "network.cellularDownload" -> onOff(state.cellularDownloadAllowed)
        "about.version", "about.update" -> "v$versionName"
        else -> null
    }
}

// ---------- 分区重置默认值 ----------

/**
 * 统一重置覆盖的设置分区。重置只恢复偏好开关/数值，绝不删数据：
 * 歌曲、歌单、收藏、下载、服务器、插件、缓存、音效自定义档案都不动。
 * 默认值与 Prefs 各属性的默认值保持一致，改默认时两边一起改。
 */
enum class SettingsResetSection(val title: String) {
    Appearance("外观与首页"),
    Playback("播放与音效"),
    Lyrics("歌词与通知"),
    Library("媒体库与在线"),
    Network("网络与存储"),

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
    const val SLEEP_WAIT_TRACK_END = false
    const val ALLOW_SIMULTANEOUS_PLAY = false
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
    const val CELLULAR_PLAY_ALLOWED = true
    const val CELLULAR_DOWNLOAD_ALLOWED = true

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
                state.sleepWaitTrackEnd == SLEEP_WAIT_TRACK_END &&
                state.allowSimultaneousPlay == ALLOW_SIMULTANEOUS_PLAY &&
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
            state.subsonicPageSize == SUBSONIC_PAGE_SIZE &&
                state.cellularPlayAllowed == CELLULAR_PLAY_ALLOWED &&
                state.cellularDownloadAllowed == CELLULAR_DOWNLOAD_ALLOWED
    }
    /** 全部设置是否已经都是默认值（统一重置行据此显示「已是默认」）。 */
    fun isAllAtDefaults(state: SettingsState, glassEnabled: Boolean): Boolean =
        SettingsResetSection.entries.all { isAtDefaults(it, state, glassEnabled) }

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
    val apkUrl: String = "",
)

object GithubReleaseParser {

    const val REPO = "x1027966382/MuMusic"
    const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"
    const val LATEST_PAGE = "https://github.com/$REPO/releases/latest"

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
            apkUrl = apkAssetUrl(json) ?: apkUrlForTag(tag),
        )
    }


    /** CI 资产命名约定 MuMusic-<tag>.apk；API 拿不到资产时按约定构造直链。 */
    fun apkUrlForTag(tag: String): String =
        "https://github.com/$REPO/releases/download/$tag/MuMusic-$tag.apk"

    /** 从 assets 里找本仓库 .apk 的 browser_download_url，其余一律不认。 */
    private fun apkAssetUrl(json: String): String? =
        Regex(""""browser_download_url"\s*:\s*"((?:\\.|[^"\\])*)"""")
            .findAll(json)
            .map { unescape(it.groupValues[1]) }
            .firstOrNull {
                it.startsWith("https://github.com/$REPO/releases/download/") &&
                    it.endsWith(".apk")
            }

    /**
     * 403 兜底：API 未认证限流时 releases/latest 重定向到 tag 页，
     * 解析 Location 得 tag 并按命名约定构造 APK 直链（不走 API 不受限流）。
     */
    fun parseLatestRedirect(location: String?): GithubRelease? {
        val loc = location?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val marker = "/releases/tag/"
        val idx = loc.indexOf(marker)
        if (idx < 0) return null
        if (!loc.startsWith("/") &&
            !loc.startsWith("https://github.com/$REPO/")
        ) return null
        val tag = loc.substring(idx + marker.length)
            .substringBefore('/').substringBefore('?').substringBefore('#')
            .takeIf { VersionCompare.parse(it) != null } ?: return null
        return GithubRelease(
            tag = tag, name = "",
            htmlUrl = "https://github.com/$REPO/releases/tag/$tag",
            publishedAt = "", body = "", apkUrl = apkUrlForTag(tag),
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

// ---------- 下载批量选择 ----------

/**
 * 已下载歌曲批量删除的选择状态（纯逻辑）。
 * selected 是已选 path 集合，allPaths 是当前清单全部 path。
 */
object DownloadSelection {

    /** 点一行/勾选框：已选则取消，未选则选中。 */
    fun toggle(selected: Set<String>, path: String): Set<String> =
        if (path in selected) selected - path else selected + path

    /** 是否已全选；清单为空时不算全选（全选框不勾）。 */
    fun isAllSelected(selected: Set<String>, allPaths: List<String>): Boolean =
        allPaths.isNotEmpty() && selected.containsAll(allPaths)

    /** 全选框：已全选则取消全选，否则选中全部（部分选中时补齐）。 */
    fun toggleAll(selected: Set<String>, allPaths: List<String>): Set<String> =
        if (isAllSelected(selected, allPaths)) selected - allPaths.toSet()
        else selected + allPaths

    /** 清单刷新/删除后剔除已不存在的 path，避免选中计数虚高。 */
    fun retainExisting(selected: Set<String>, existingPaths: List<String>): Set<String> =
        selected.intersect(existingPaths.toSet())
}
