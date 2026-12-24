package com.mucar.player.ui

import com.mucar.player.data.subsonic.SubsonicServer

/**
 * 设置页状态收拢：AppRoot 只传 state + events + onBack 三个参数，
 * 不再逐项穿透六十来个开关/回调。各分类文件按需读取。
 */
data class SettingsState(
    val dynamicColor: Boolean = true,
    val lyricsColor: Int = 0,
    val floatingLyrics: Boolean = false,
    val lyricInNotification: Boolean = true,
    val lyricReplaceArtist: Boolean = true,
    val lyricToBluetooth: Boolean = true,
    val lyricLockscreenPriorityOnBluetooth: Boolean = false,
    val restoreLastSession: Boolean = true,
    val onlineEnabled: Boolean = true,
    val onlineAutoLyrics: Boolean = true,
    val onlineAutoCover: Boolean = true,
    val onlineNote: String = "",
    /** 自动刮削状态（在线补全页展示） */
    val scrapeStatus: String = "",
    val headsetButtons: Boolean = true,
    val pauseOnBtDisconnect: Boolean = true,
    val resumeOnBtReconnect: Boolean = true,
    val crossfadeSeconds: Int = 6,
    val transitionMode: Int = 2,
    val albumGapless: Boolean = true,
    val autoMix: Boolean = true,
    val autoMixStrength: Int = 1,
    val focusNotification: Boolean = false,
    val subsonicServers: List<SubsonicServer> = emptyList(),
    val weatherEnabled: Boolean = true,
    val sleepTimerDefault: Int = 0,
    val sleepWaitTrackEnd: Boolean = false,
    val allowSimultaneousPlay: Boolean = false,
    val cellularPlayAllowed: Boolean = true,
    val cellularDownloadAllowed: Boolean = true,
    val playbackSpeedDefault: Float = 1f,
    val libraryHealth: com.mucar.player.data.LibraryHealthUi =
        com.mucar.player.data.LibraryHealthUi(),
    val batchFill: com.mucar.player.data.BatchFillUi =
        com.mucar.player.data.BatchFillUi(),
    /** 当前音效预设名（设置列表行当前值展示；切换在播放页音效面板） */
    val effectPresetName: String = "关闭",
    val effectEnabled: Boolean = true,
    /** Navidrome 每页条数，0 = 自动（网络与存储页展示/重置用） */
    val subsonicPageSize: Int = 0,
)

data class SettingsEvents(
    val onDynamicColor: (Boolean) -> Unit = {},
    val onLyricsColor: (Int) -> Unit = {},
    val onFloatingLyrics: (Boolean) -> Unit = {},
    val onLyricInNotification: (Boolean) -> Unit = {},
    val onLyricReplaceArtist: (Boolean) -> Unit = {},
    val onLyricToBluetooth: (Boolean) -> Unit = {},
    val onLyricLockscreenPriorityOnBluetooth: (Boolean) -> Unit = {},
    val onRestoreLastSession: (Boolean) -> Unit = {},
    val onOnlineEnabled: (Boolean) -> Unit = {},
    val onOnlineAutoLyrics: (Boolean) -> Unit = {},
    val onOnlineAutoCover: (Boolean) -> Unit = {},
    val onRematchOnline: () -> Unit = {},
    val onHeadsetButtons: (Boolean) -> Unit = {},
    val onPauseOnBtDisconnect: (Boolean) -> Unit = {},
    val onResumeOnBtReconnect: (Boolean) -> Unit = {},
    val onCrossfadeSeconds: (Int) -> Unit = {},
    val onTransitionMode: (Int) -> Unit = {},
    val onAlbumGapless: (Boolean) -> Unit = {},
    val onAutoMix: (Boolean) -> Unit = {},
    val onAutoMixStrength: (Int) -> Unit = {},
    val onDiagnostics: () -> String = { "" },
    val onExportLog: () -> String = { "" },
    val onBackupRestored: () -> Unit = {},
    val onLyricsStatus: () -> String = { "" },
    val onFocusNotification: (Boolean) -> Unit = {},
    val onNotificationStatus: () -> String = { "" },
    val onTestNotification: () -> Unit = {},
    val onRefreshLibrary: () -> Unit = {},
    val onAddSubsonicServer: (name: String, url: String, user: String, pass: String, onDone: (String) -> Unit) -> Unit =
        { _, _, _, _, d -> d("未接入") },
    val onRemoveSubsonicServer: (Long) -> Unit = {},
    val onToggleSubsonicServer: (Long, Boolean) -> Unit = { _, _ -> },
    val onTestSubsonicServer: (Long, (Boolean, String) -> Unit) -> Unit = { _, _ -> },
    val onWeatherEnabled: (Boolean) -> Unit = {},
    val onWeatherReauthorized: () -> Unit = {},
    val onSleepTimerDefault: (Int) -> Unit = {},
    val onSleepWaitTrackEnd: (Boolean) -> Unit = {},
    val onAllowSimultaneousPlay: (Boolean) -> Unit = {},
    val onCellularPlayAllowed: (Boolean) -> Unit = {},
    val onCellularDownloadAllowed: (Boolean) -> Unit = {},
    val onPlaybackSpeedDefault: (Float) -> Unit = {},
    val onScanLibraryHealth: () -> Unit = {},
    val onCancelLibraryHealthScan: () -> Unit = {},
    val onBatchFillMissing: () -> Unit = {},
    val onCancelBatchFill: () -> Unit = {},
    val onSubsonicPageSize: (Int) -> Unit = {},
)
