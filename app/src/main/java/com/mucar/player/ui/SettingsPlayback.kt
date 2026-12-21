package com.mucar.player.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.CrashReporter
import com.mucar.player.ui.glass.GlassConfig
import com.mucar.player.ui.theme.LocalIsDarkTheme
import com.mucar.player.ui.theme.MToken
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** 设置 · 播放：启动恢复、耳机/蓝牙、歌曲衔接（交叉淡化/智能混音）、音频输出。 */

@Composable
internal fun SettingsPlaybackSection(state: SettingsState, events: SettingsEvents) {
    val card = MaterialTheme.colorScheme.surface
    val recordRecent = LocalSettingsRecentRecorder.current
    SectionHeader("启动")
    SettingsCard(cardColor = card) {
        ToggleRow(
            title = "启动时恢复上次播放",
            subtitle = "退出 App 或被系统回收后再打开，直接显示上次那首歌和进度(暂停态，不会自己出声)",
            checked = state.restoreLastSession,
            anchor = "playback.restore",
            onChange = events.onRestoreLastSession,
        )
    }

    SectionHeader("耳机与蓝牙")
    SettingsCard(cardColor = card) {
        ToggleRow(
            title = "耳机按键控制",
            subtitle = "单击 播放/暂停 · 双击 下一首 · 三击 上一首(有线耳机、蓝牙耳机都适用)",
            checked = state.headsetButtons,
            anchor = "playback.headset",
            onChange = events.onHeadsetButtons,
        )
        Divider()
        ToggleRow(
            title = "蓝牙断开自动暂停",
            subtitle = "蓝牙耳机断开时立刻暂停，避免继续空跑进度",
            checked = state.pauseOnBtDisconnect,
            anchor = "playback.btDisconnect",
            onChange = events.onPauseOnBtDisconnect,
        )
        Divider()
        ToggleRow(
            title = "蓝牙重连后自动继续",
            subtitle = "只有'上次是因为断开才停的'才继续；你自己手动暂停的，不会突然出声",
            checked = state.resumeOnBtReconnect,
            anchor = "playback.btReconnect",
            onChange = events.onResumeOnBtReconnect,
        )
    }

    SectionHeader("歌曲衔接")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("playback.transition")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("衔接方式", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground)
                    Text(
                        text = when (state.transitionMode) {
                            0 -> "上一首播完立刻接下一首，无损文件本身就是无缝的"
                            1 -> "上一首自己淡出，下一首再淡入，中间留一小段安静"
                            else -> "上一首尾巴和下一首开头叠在一起，像 DJ 混音那样过去"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (state.transitionMode == 0) "关" else "${state.crossfadeSeconds}s",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip("直接切换", state.transitionMode == 0) {
                    recordRecent("playback.transition"); events.onTransitionMode(0)
                }
                ModeChip("淡出淡入", state.transitionMode == 1) {
                    recordRecent("playback.transition"); events.onTransitionMode(1)
                }
                ModeChip("混音衔接", state.transitionMode == 2) {
                    recordRecent("playback.transition"); events.onTransitionMode(2)
                }
            }
            if (state.transitionMode != 0) {
                Slider(
                    value = state.crossfadeSeconds.toFloat(),
                    onValueChange = { events.onCrossfadeSeconds(it.roundToInt()) },
                    onValueChangeFinished = { recordRecent("playback.transition") },
                    valueRange = 1f..12f,
                    steps = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (state.transitionMode == 2) {
                Text(
                    text = "混音要同时跑两路解码器，个别机器重叠那几秒会稍费电；" +
                        "觉得接缝明显就把时长调长一些(4~6 秒最自然)。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Divider()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().settingsAnchor("playback.albumGapless").clickable { events.onAlbumGapless(!state.albumGapless) }
                        .padding(top = 12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("整张专辑不交叉", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground)
                        Text(
                            "同一张专辑的连续曲目直接无缝相接(古典、现场、概念专辑的编排本来就是连着的)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    BrandSwitch(checked = state.albumGapless, onCheckedChange = events.onAlbumGapless)
                }
                Divider()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().settingsAnchor("playback.autoMix").clickable { events.onAutoMix(!state.autoMix) }
                        .padding(top = 12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("智能混音", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground)
                        Text(
                            "分析两首歌的节拍，让下一首的强拍落在小节边界上对拍切入，" +
                                "低频先换、高频后换(像 Apple Music 的 AutoMix)。" +
                                "节拍不稳的歌(古典/现场)会自动回退普通混音；" +
                                "首次播放的歌会在后台分析一次并缓存。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    BrandSwitch(checked = state.autoMix, onCheckedChange = events.onAutoMix)
                }
                if (state.autoMix) {
                    Spacer(Modifier.height(12.dp))
                    Column(modifier = Modifier.fillMaxWidth().settingsAnchor("playback.autoMixStrength")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("混音强度", style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f))
                            SettingsValueText(
                                com.mucar.player.audio.AutoMixStrength
                                    .label(state.autoMixStrength),
                            )
                        }
                        Text(
                            text = when (state.autoMixStrength) {
                                0 -> "轻柔：4 秒交叉、曲线平缓，节拍把握不大就回退普通交叉"
                                2 -> "强劲：8 秒交叉、下一首果断顶入，尽量对拍切入"
                                else -> "标准：6 秒交叉，曲线与对拍门槛居中"
                            } + if (com.mucar.player.audio.AutoMixStrength
                                    .isDurationCustomized(state.autoMixStrength, state.crossfadeSeconds)
                                ) "；交叉时长已用上方滑杆手动调整" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ModeChip("轻柔", state.autoMixStrength == 0) {
                                recordRecent("playback.autoMixStrength")
                                events.onAutoMixStrength(0)
                            }
                            ModeChip("标准", state.autoMixStrength == 1) {
                                recordRecent("playback.autoMixStrength")
                                events.onAutoMixStrength(1)
                            }
                            ModeChip("强劲", state.autoMixStrength == 2) {
                                recordRecent("playback.autoMixStrength")
                                events.onAutoMixStrength(2)
                            }
                        }
                    }
                }
            }
        }
    }


    SectionHeader("睡眠与倍速")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("playback.sleepDefault")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("睡眠定时默认", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f))
                SettingsValueText(
                    if (state.sleepTimerDefault == 0) "关"
                    else "${state.sleepTimerDefault} 分钟",
                )
            }
            Text(
                if (state.sleepTimerDefault == 0) "不自动开启，播放页里手动设定"
                else "每次打开 App 首次播放时，自动开启 ${state.sleepTimerDefault} 分钟睡眠定时",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.mucar.player.data.PlaybackDefaults.SLEEP_OPTIONS_MINUTES.forEach { min ->
                    ModeChip(
                        label = if (min == 0) "关" else "${min}分",
                        selected = state.sleepTimerDefault == min,
                    ) {
                        recordRecent("playback.sleepDefault")
                        events.onSleepTimerDefault(min)
                    }
                }
            }
        }
        Divider()
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("playback.speedDefault")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("播放倍速默认", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f))
                SettingsValueText(
                    com.mucar.player.data.PlaybackDefaults
                        .speedLabel(state.playbackSpeedDefault),
                )
            }
            Text(
                "启动时应用此倍速，改动立即生效；智能混音衔接会跟随同一倍速",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.mucar.player.data.PlaybackDefaults.SPEED_OPTIONS.forEach { speed ->
                    ModeChip(
                        label = com.mucar.player.data.PlaybackDefaults.speedLabel(speed),
                        selected = state.playbackSpeedDefault == speed,
                    ) {
                        recordRecent("playback.speedDefault")
                        events.onPlaybackSpeedDefault(speed)
                    }
                }
            }
        }
    }

    SectionHeader("音效")
    SettingsCard(cardColor = card) {
        Row(
            modifier = Modifier.fillMaxWidth().settingsAnchor("playback.effectPreset")
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("音效预设", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground)
                Text("当前预设；在播放页打开音效面板切换与调节",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(10.dp))
            SettingsValueText(SettingsValues.effectPresetLabel(state))
        }
    }

    SectionHeader("音频输出")
    SettingsCard(cardColor = card) {
        Text("音频输出链路：int16 PCM + 应用内处理器链",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        Text(
            "固定关闭 32bit 浮点输出：Media3 1.5.1 在 float 输出下会整条跳过" +
                "应用内音频处理器链，导致渐变对所有 24bit / Hi-Res 曲目失效。" +
                "现在所有曲目统一走 int16 链路，渐变与 192kHz 降采样都能生效。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }

    SettingsResetCard(SettingsResetSection.Playback, state, events)
}
