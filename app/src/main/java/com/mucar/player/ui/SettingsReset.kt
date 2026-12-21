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
 * 分区重置：每个分类页底部一张「恢复默认」卡。
 * 只通过现有 events 把偏好写回 SettingsDefaults，不清任何数据
 * （歌曲/歌单/收藏/下载/服务器/脚本/缓存/音效档案都不动）。
 * glassEnabled/onResetGlass 仅外观页需要（玻璃开关不在 SettingsState 里）。
 */
@Composable
internal fun SettingsResetCard(
    section: SettingsResetSection,
    state: SettingsState,
    events: SettingsEvents,
    glassEnabled: Boolean = SettingsDefaults.GLASS,
    onResetGlass: ((Boolean) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    var confirm by remember(section) { mutableStateOf(false) }
    val atDefaults = SettingsDefaults.isAtDefaults(section, state, glassEnabled)

    SectionHeader("恢复默认")
    SettingsCard(cardColor = card) {
        ActionRow(
            icon = Icons.Rounded.Restore,
            title = "恢复${section.title}默认设置",
            subtitle = section.retainedNote,
            value = if (atDefaults) "已是默认" else null,
            anchor = section.anchor,
        ) { confirm = true }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("恢复${section.title}默认设置？") },
            text = {
                Text(
                    section.retainedNote +
                        "\n只改设置本身，不会删除歌曲、歌单、收藏、下载或任何数据。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    applySettingsReset(section, events, onResetGlass)
                    Toast.makeText(ctx, "${section.title}已恢复默认", Toast.LENGTH_SHORT).show()
                }) { Text("恢复默认") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text("取消") }
            },
        )
    }
}

/** 把某分区偏好逐项写回默认（走现有 events，VM 侧副作用与手动改一致）。 */
internal fun applySettingsReset(
    section: SettingsResetSection,
    events: SettingsEvents,
    onResetGlass: ((Boolean) -> Unit)? = null,
) {
    when (section) {
        SettingsResetSection.Appearance -> {
            events.onDynamicColor(SettingsDefaults.DYNAMIC_COLOR)
            onResetGlass?.invoke(SettingsDefaults.GLASS)
            events.onLyricsColor(SettingsDefaults.LYRICS_COLOR)
            events.onWeatherEnabled(SettingsDefaults.WEATHER)
        }
        SettingsResetSection.Playback -> {
            events.onRestoreLastSession(SettingsDefaults.RESTORE_LAST_SESSION)
            events.onHeadsetButtons(SettingsDefaults.HEADSET_BUTTONS)
            events.onPauseOnBtDisconnect(SettingsDefaults.PAUSE_ON_BT_DISCONNECT)
            events.onResumeOnBtReconnect(SettingsDefaults.RESUME_ON_BT_RECONNECT)
            // 先切衔接方式再写强度/时长：选强度档会同步交叉时长到档位默认，
            // 顺序反了会被强度档覆盖（结果同为 6s，但保持语义清晰）
            events.onTransitionMode(SettingsDefaults.TRANSITION_MODE)
            events.onAutoMix(SettingsDefaults.AUTO_MIX)
            events.onAutoMixStrength(SettingsDefaults.AUTO_MIX_STRENGTH)
            events.onCrossfadeSeconds(SettingsDefaults.CROSSFADE_SECONDS)
            events.onAlbumGapless(SettingsDefaults.ALBUM_GAPLESS)
            events.onSleepTimerDefault(SettingsDefaults.SLEEP_TIMER_DEFAULT)
            events.onPlaybackSpeedDefault(SettingsDefaults.PLAYBACK_SPEED_DEFAULT)
        }
        SettingsResetSection.Lyrics -> {
            events.onFloatingLyrics(SettingsDefaults.FLOATING_LYRICS)
            events.onLyricInNotification(SettingsDefaults.LYRIC_IN_NOTIFICATION)
            events.onLyricReplaceArtist(SettingsDefaults.LYRIC_REPLACE_ARTIST)
            events.onLyricToBluetooth(SettingsDefaults.LYRIC_TO_BLUETOOTH)
            events.onLyricLockscreenPriorityOnBluetooth(
                SettingsDefaults.LYRIC_LOCKSCREEN_PRIORITY_BT,
            )
            events.onFocusNotification(SettingsDefaults.FOCUS_NOTIFICATION)
        }
        SettingsResetSection.Library -> {
            events.onOnlineEnabled(SettingsDefaults.ONLINE_ENABLED)
            events.onOnlineAutoLyrics(SettingsDefaults.ONLINE_AUTO_LYRICS)
            events.onOnlineAutoCover(SettingsDefaults.ONLINE_AUTO_COVER)
        }
        SettingsResetSection.Network -> {
            events.onSubsonicPageSize(SettingsDefaults.SUBSONIC_PAGE_SIZE)
        }
    }
}
