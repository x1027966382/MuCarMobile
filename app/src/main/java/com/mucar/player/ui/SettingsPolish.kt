package com.mucar.player.ui

import com.mucar.player.audio.AutoMixStrength
import com.mucar.player.data.PlaybackDefaults

/**
 * 设置页纯逻辑（无 Android 依赖，可单测）：
 * 搜索结果当前值、默认值判定、版本比较与更新日志、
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
        "about.version", "about.update" -> "v$versionName"
        else -> null
    }
}

// ---------- 分区重置默认值 ----------

/**
 * 统一重置覆盖的设置分区。重置只恢复偏好开关/数值，绝不删数据：
 * 歌曲、歌单、收藏、下载、服务器、JS 脚本、缓存、音效自定义档案都不动。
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
            "1.4.16", "播放模式恢复修复",
            listOf(
                "修复每次重开/覆盖安装后变成单曲循环：恢复会话时列表循环被误压成单曲循环，现正确保持上次选择的播放模式",
                "修复每次点随机播放都是第一首歌：起始曲改为真随机，连点避开同一首",
            ),
        ),
        ChangelogEntry(
            "1.4.15", "竞速跨平台交错",
            listOf(
                "健康记录细化到脚本+平台：安妮酷我能播、QQ 不能播时，酷我尝试直接排进第一批，不再先把所有脚本的 QQ 试一遍耗光预算",
                "竞速尝试跨平台交错：同档内不同平台轮流试，前几批就覆盖各平台",
                "歌词/封面补全只调声明了对应能力的脚本，不再对不支持的脚本反复报错刷日志",
                "错误日志过滤降噪：正常的脚本请求行不再刷满错误档",
                "修复切歌闪退嫌疑：JS 引擎超时后不再与仍在执行的脚本并发关闭，并发实例上限 6",
                "诊断日志包含崩溃段，启动记录上次退出原因（native 崩溃/被系统杀/ANR）",
                "新增清除调试日志：历史日志、崩溃记录与分享导出的日志文件一并删净，旧日志自动只留最近几天",
                "日志集中脱敏：密钥、账号密码、token、cookie 类信息不再出现在日志里，导出旧日志也会自动遮掉",
            ),
        ),
        ChangelogEntry(
            "1.4.14", "竞速硬超时与健康排序",
            listOf(
                "修复慢脚本占死竞速：单路 12 秒硬超时，超时直接跳下一路不再等脚本阻塞结束；整轮竞速 40 秒封顶，窗口恢复 4 路",
                "脚本健康排序：近期成功过的音源优先、连续失败的自动靠后，能播的脚本先试",
                "切歌取消上一首未完成的解析，多首歌竞速不再互相抢资源",
            ),
        ),
        ChangelogEntry(
            "1.4.13", "直链探活修复",
            listOf(
                "修复解析成功却播不了：竞速每路直链先探活（Range 请求验状态码），被 CDN 拒绝的直链不再赢下竞速，自动继续试下一路能播的",
                "脚本再多也不失控：同名脚本去重，竞速尝试上限 48 路",
                "音源测试加探活与硬超时：直链不可用会显示 HTTP 状态码，单平台最多等 15 秒",
                "脚本请求日志节流：同一地址 60 秒只记一次，诊断日志不再被刷屏",
            ),
        ),
        ChangelogEntry(
            "1.4.12", "导入卡进度修复",
            listOf(
                "修复音源多选导入卡进度：改为并行导入（同时最多 4 个），进度按已完成数推进，单个脚本验证超时不再拖住全部",
                "脚本验证收到 inited 即返回，不再等脚本后台任务跑完；在线导入多链接同样并行",
                "修复聚合搜索没效果、音源测试通过却不播放：竞速超时与测试对齐、并发降到 2 路防限流、预热等当前解析完、分组归一歌手写法与歌名后缀，失败原因进日志与状态文案",
                "诊断日志加过滤：全部/在线播放/错误三档，复制或分享只带相关段落",
                "修复分享日志点不开：改为以文件附件分享完整日志，不再把全文塞进分享文本",
            ),
        ),
        ChangelogEntry(
            "1.4.11", "聚合搜索与音源测试",
            listOf(
                "搜索改聚合展示：同一首歌多平台合并一行，播放四平台同时竞速，哪个能播用哪个；时长差太大的不同版本不再误合并",
                "JS 音源可逐脚本测试：逐平台实测能否解析直链并显示延迟（会消耗脚本额度）",
                "JS 音源导入多选：文件一次选多个脚本批量导入；新增在线导入，粘贴链接（可多行多个）下载验证后确认导入",
                "下载入口补齐：播放页歌名行与更多菜单可下载在线歌曲，搜索行下载中显示进度",
            ),
        ),
        ChangelogEntry(
            "1.4.10", "在线播放修复",
            listOf(
                "修复在线歌曲能搜到却播不了：旧 JS 引擎不推进 Promise 任务，音源脚本解析必然超时，已换引擎",
                "脚本请求日志脱敏，不再记录音源密钥等参数",
            ),
        ),
        ChangelogEntry(
            "1.4.9", "JS 音源兼容修复",
            listOf(
                "修复酷我在线歌曲给 JS 音源传错 ID（误传封面路径）导致解析失败",
                "给脚本的 musicInfo 补齐 hash/rid/copyrightId 惯用字段",
                "修复搜索后无法返回首页：返回目标不再被搜索页覆盖，搜索页加返回与清除按钮",
            ),
        ),
        ChangelogEntry(
            "1.4.8", "设置页重排",
            listOf(
                "设置收拢为六个分类，删掉最近使用与冗长摘要，功能一个不删",
                "锁屏、通知、超级岛与在线补全改为同页分区，不再层层点进去",
                "音效行直达音效页，Navidrome 每页条数可在设置里直接选",
                "恢复默认合并为一个统一入口，静态说明行与选项挤屏一并清理",
            ),
        ),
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
