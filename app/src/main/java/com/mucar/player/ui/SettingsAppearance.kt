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

/** 设置 · 外观：固定纯黑、封面取色、玻璃质感、歌词填色、首页天气。 */

@Composable
internal fun SettingsAppearanceSection(state: SettingsState, events: SettingsEvents) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    var glassEnabled by remember { mutableStateOf(GlassConfig.enabled(ctx)) }
    val recordRecent = LocalSettingsRecentRecorder.current
    SectionHeader("主题")
    SettingsCard(cardColor = card) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("外观颜色", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground)
                Text("固定纯黑（AMOLED 省电），不再提供其它主题选项",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Text("纯黑", style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
    }

    SectionHeader("界面")
    SettingsCard(cardColor = card) {
        if (dynamicSupported) {
            ToggleRow(
                title = "封面动态取色",
                subtitle = "界面强调色与背景光晕跟随当前专辑封面",
                checked = state.dynamicColor,
                anchor = "appearance.dynamicColor",
                onChange = events.onDynamicColor,
            )
            Divider()
        }
        ToggleRow(
            title = "玻璃质感",
            subtitle = "悬浮条与卡片使用轻微磨砂玻璃；关闭改纯色，重启生效。设置页始终使用纯色卡片",
            checked = glassEnabled,
            anchor = "appearance.glass",
            onChange = {
                glassEnabled = it
                GlassConfig.setEnabled(ctx, it)
            },
        )
        Divider()
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("appearance.lyricsColor")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("歌词填色", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f))
                SettingsValueText(SettingsValues.lyricColorName(state.lyricsColor))
            }
            Text("逐字歌词高亮用的颜色，点色块切换",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LyricAccentColors.forEachIndexed { i, c ->
                    val selected = state.lyricsColor == i
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Brush.radialGradient(listOf(c, c.copy(alpha = 0.75f))))
                            .border(
                                width = if (selected) 2.5f.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.onBackground
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                shape = CircleShape,
                            )
                            .clickable {
                                recordRecent("appearance.lyricsColor")
                                events.onLyricsColor(i)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Text("·", color = Color(0xFF14102B),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    SectionHeader("首页")
    SettingsCard(cardColor = card) {
        ToggleRow(
            title = "首页问候天气",
            subtitle = "问候区显示天气，场景歌单按天气+时段推荐；关掉不定位、不请求",
            checked = state.weatherEnabled,
            anchor = "appearance.weather",
            onChange = events.onWeatherEnabled,
        )
        if (state.weatherEnabled) {
            Divider()
            var locationGranted by remember { mutableStateOf(com.mucar.player.data.WeatherStore.hasPermission(ctx)) }
            val locationLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                if (granted) {
                    locationGranted = true
                    com.mucar.player.data.WeatherStore.markPermissionAsked()
                    events.onWeatherReauthorized()
                    Toast.makeText(ctx, "定位已授权，天气即将更新", Toast.LENGTH_SHORT).show()
                } else {
                    // 系统不再弹框（永久拒绝）时引导去应用设置手动开
                    Toast.makeText(ctx, "未授权定位，去系统设置里开启", Toast.LENGTH_LONG).show()
                    runCatching {
                        ctx.startActivity(
                            Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${ctx.packageName}"),
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }
            ActionRow(
                icon = Icons.Rounded.Info,
                title = if (locationGranted) "定位权限：已授权" else "重新授权定位",
                subtitle = if (locationGranted) "只用粗略定位拉天气，可在系统设置里随时关闭"
                else "点此重新请求粗略定位，只用于首页天气",
            ) {
                if (!locationGranted) {
                    locationLauncher.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                }
            }
        }
    }

    SettingsResetCard(
        section = SettingsResetSection.Appearance,
        state = state,
        events = events,
        glassEnabled = glassEnabled,
        onResetGlass = {
            glassEnabled = it
            GlassConfig.setEnabled(ctx, it)
        },
    )
}
