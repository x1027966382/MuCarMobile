package com.mucar.player.ui

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * 统一恢复默认：只在「数据与关于」保留一个入口。
 * 恢复外观、播放、歌词通知、在线补全与 Navidrome 页数；
 * 不删歌曲、歌单、收藏、下载、服务器、插件、缓存或音效档案。
 * 音效预设与 MusicFree 插件启用状态也不重置。
 */
@Composable
internal fun SettingsResetCard(
    state: SettingsState,
    events: SettingsEvents,
) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    var confirm by remember { mutableStateOf(false) }
    val glassEnabled = com.mucar.player.ui.glass.GlassConfig.enabled(ctx)
    val atDefaults = SettingsDefaults.isAllAtDefaults(state, glassEnabled)

    SectionHeader("恢复默认")
    SettingsCard(cardColor = card) {
        ActionRow(
            icon = Icons.Rounded.Restore,
            title = "恢复全部默认设置",
            subtitle = "外观、播放、歌词通知、在线补全与每页条数恢复默认",
            value = if (atDefaults) "已是默认" else null,
            anchor = "reset.all",
        ) { confirm = true }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("恢复全部默认设置？") },
            text = {
                Text(
                    "外观与首页、播放与音效、歌词与通知、媒体库与在线、" +
                        "网络与存储的偏好会恢复默认。\n" +
                        "不会删除歌曲、歌单、收藏、下载、服务器、插件、" +
                        "缓存或音效档案；音效预设与 MusicFree 插件启用状态也不重置。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    applySettingsReset(events) { enabled ->
                        com.mucar.player.ui.glass.GlassConfig.setEnabled(ctx, enabled)
                    }
                    Toast.makeText(ctx, "全部设置已恢复默认", Toast.LENGTH_SHORT).show()
                }) { Text("恢复默认") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text("取消") }
            },
        )
    }
}

/** 把全部偏好逐项写回默认（走现有 events，VM 侧副作用与手动改一致）。 */
internal fun applySettingsReset(
    events: SettingsEvents,
    onResetGlass: (Boolean) -> Unit,
) {
    // 外观与首页
    events.onDynamicColor(SettingsDefaults.DYNAMIC_COLOR)
    onResetGlass(SettingsDefaults.GLASS)
    events.onLyricsColor(SettingsDefaults.LYRICS_COLOR)
    events.onWeatherEnabled(SettingsDefaults.WEATHER)

    // 播放与音效（音效预设不重置）
    events.onRestoreLastSession(SettingsDefaults.RESTORE_LAST_SESSION)
    events.onHeadsetButtons(SettingsDefaults.HEADSET_BUTTONS)
    events.onPauseOnBtDisconnect(SettingsDefaults.PAUSE_ON_BT_DISCONNECT)
    events.onResumeOnBtReconnect(SettingsDefaults.RESUME_ON_BT_RECONNECT)
    // 先切衔接方式再写强度/时长：选强度档会同步交叉时长到档位默认。
    events.onTransitionMode(SettingsDefaults.TRANSITION_MODE)
    events.onAutoMix(SettingsDefaults.AUTO_MIX)
    events.onAutoMixStrength(SettingsDefaults.AUTO_MIX_STRENGTH)
    events.onCrossfadeSeconds(SettingsDefaults.CROSSFADE_SECONDS)
    events.onAlbumGapless(SettingsDefaults.ALBUM_GAPLESS)
    events.onSleepTimerDefault(SettingsDefaults.SLEEP_TIMER_DEFAULT)
    events.onSleepWaitTrackEnd(SettingsDefaults.SLEEP_WAIT_TRACK_END)
    events.onAllowSimultaneousPlay(SettingsDefaults.ALLOW_SIMULTANEOUS_PLAY)
    events.onPlaybackSpeedDefault(SettingsDefaults.PLAYBACK_SPEED_DEFAULT)

    // 歌词与通知
    events.onFloatingLyrics(SettingsDefaults.FLOATING_LYRICS)
    events.onLyricInNotification(SettingsDefaults.LYRIC_IN_NOTIFICATION)
    events.onLyricReplaceArtist(SettingsDefaults.LYRIC_REPLACE_ARTIST)
    events.onLyricToBluetooth(SettingsDefaults.LYRIC_TO_BLUETOOTH)
    events.onLyricLockscreenPriorityOnBluetooth(
        SettingsDefaults.LYRIC_LOCKSCREEN_PRIORITY_BT,
    )
    events.onFocusNotification(SettingsDefaults.FOCUS_NOTIFICATION)

    // 媒体库与在线（插件与启用状态不重置）
    events.onOnlineEnabled(SettingsDefaults.ONLINE_ENABLED)
    events.onOnlineAutoLyrics(SettingsDefaults.ONLINE_AUTO_LYRICS)
    events.onOnlineAutoCover(SettingsDefaults.ONLINE_AUTO_COVER)

    // 网络与存储（服务器、缓存与下载不重置）
    events.onSubsonicPageSize(SettingsDefaults.SUBSONIC_PAGE_SIZE)
    events.onCellularPlayAllowed(SettingsDefaults.CELLULAR_PLAY_ALLOWED)
    events.onCellularDownloadAllowed(SettingsDefaults.CELLULAR_DOWNLOAD_ALLOWED)
}
