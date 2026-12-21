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

/** 设置 · 歌词与通知：歌词状态/浮动歌词/翻译，及锁屏通知歌词、通知与超级岛子页。 */

@Composable
internal fun SettingsLyricsSection(state: SettingsState, events: SettingsEvents, onOpenLockscreen: () -> Unit, onOpenNotification: () -> Unit) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    var lyricsStatus by remember { mutableStateOf<String?>(null) }
    val allFilesGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
        android.os.Environment.isExternalStorageManager()
    SectionHeader("歌词")
    SettingsCard(cardColor = card) {
        ActionRow(Icons.Rounded.Lyrics, "歌词状态",
            "检查这首歌的歌词有没有读到、从哪来", anchor = "lyrics.status") { lyricsStatus = events.onLyricsStatus() }
        Divider()
        ActionRow(
            icon = Icons.Rounded.Info,
            title = if (allFilesGranted) "所有文件访问：已允许" else "允许读取同目录 .lrc",
            subtitle = if (allFilesGranted) "可以直接读取歌曲同目录的 .lrc 歌词文件"
            else "Android 13+ 默认只给音频权限，读不到 .lrc。点这里开启'所有文件访问'",
            anchor = "lyrics.allFiles",
        ) {
            if (!allFilesGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    ctx.startActivity(Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure {
                    runCatching {
                        ctx.startActivity(Intent(
                            android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                Toast.makeText(ctx, "开启后回来重新点一次这首歌词即可", Toast.LENGTH_LONG).show()
            }
        }
        Divider()
        ToggleRow(
            title = "桌面浮动歌词",
            subtitle = "在桌面/其他应用上方显示当前歌词，长按拖动位置",
            checked = state.floatingLyrics,
            anchor = "lyrics.floating",
            onChange = { enabled ->
                if (enabled && !android.provider.Settings.canDrawOverlays(ctx)) {
                    runCatching {
                        ctx.startActivity(Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:${ctx.packageName}"),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        Toast.makeText(ctx, "请允许'显示在其他应用上层'后再回来开启", Toast.LENGTH_LONG).show()
                    }
                } else events.onFloatingLyrics(enabled)
            },
        )
    }

    SectionHeader("锁屏与通知")
    SettingsCard(cardColor = card) {
        NavRow(Icons.Rounded.Lock, "锁屏 / 通知歌词",
            "通知栏、锁屏、蓝牙设备的歌词显示位置", anchor = "lyrics.lockscreenNav") {
            onOpenLockscreen()
        }
        Divider()
        NavRow(Icons.Rounded.Notifications, "通知与超级岛",
            "通知自检 · 测试通知 · 小米焦点通知", anchor = "lyrics.notificationNav") { onOpenNotification() }
    }

    SectionHeader("翻译")
    SettingsCard(cardColor = card) {
        Divider()
        ToggleRow("显示翻译歌词", "歌词原文下方多一行译文小字；播放页歌词区右上角'译'也能随时开关",
            state.showTranslation, anchor = "lyrics.translationShow", onChange = events.onShowTranslation)
        Divider()
        ToggleRow("联网找译文",
            "优先网易云/QQ译文，均无译文时用 ML Kit 端侧翻译；歌词不上传，模型可用移动网络下载",
            state.onlineTranslation, anchor = "lyrics.translationOnline", onChange = events.onOnlineTranslation)
        if (state.translationStatus.isNotBlank()) {
            Text(state.translationStatus,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (state.translationStatus.startsWith("等待确认")) {
                Text("首次需要下载约 30MB/语言的模型；确认后允许使用移动网络。国内网络可能下载失败。",
                    modifier = Modifier.padding(horizontal = 16.dp))
                Row {
                    TextButton(onClick = events.onConfirmModel) { Text("同意下载") }
                    TextButton(onClick = events.onDeclineModel) { Text("取消") }
                }
            } else if (state.translationStatus.contains("失败")) {
                TextButton(onClick = events.onRetryTranslation) { Text("重试端侧翻译") }
            }
        }
    }

    SettingsCard(cardColor = card) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("如何获得逐字歌词？", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(6.dp))
            Text(
                "把与歌曲同名的 .lrc 文件放进同一目录。\n" +
                    "普通 LRC 逐行高亮；带逐字时间轴的增强版 LRC\n" +
                    "(如 <00:12.00>你<00:12.50>好)支持逐字填色。\n" +
                    "点击歌词任意一行可跳转到那句。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    lyricsStatus?.let { text ->
        InfoDialog(title = "歌词状态", text = text, onClose = { lyricsStatus = null }, ctx = ctx, label = "MuMusic lyrics")
    }
}

@Composable
internal fun SettingsLockscreenSection(state: SettingsState, events: SettingsEvents) {
    val card = MaterialTheme.colorScheme.surface
    SectionHeader("显示到通知栏 / 锁屏")
    SettingsCard(cardColor = card) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("系统播放界面只有'标题 / 歌手 / 专辑'三个文字位，没有专门的歌词字段。" +
                "下面三项分别决定歌词占用哪一格，按你的设备挑着开。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Divider()
        ToggleRow("通知栏显示歌词", "卡片第二行换成当前歌词，关闭则显示歌手名",
            state.lyricInNotification, anchor = "lockscreen.inNotification", onChange = events.onLyricInNotification)
        Divider()
        ToggleRow("锁屏显示歌词", "占用'歌手'那一行。Android 13+ 锁屏只画标题和歌手两行",
            state.lyricReplaceArtist, anchor = "lockscreen.replaceArtist", onChange = events.onLyricReplaceArtist)
        Divider()
        ToggleRow("蓝牙设备尝试显示歌词", "写入媒体元数据的专辑字段；能否显示取决于手环/耳机及系统支持",
            state.lyricToBluetooth, anchor = "lockscreen.toBluetooth", onChange = events.onLyricToBluetooth)
        Divider()
        ToggleRow("蓝牙播放时优先锁屏歌词", "开启后仍把歌词写入锁屏的歌手行；部分蓝牙设备可能因此收不到元数据更新。默认关闭",
            state.lyricLockscreenPriorityOnBluetooth, anchor = "lockscreen.btPriority", onChange = events.onLyricLockscreenPriorityOnBluetooth)
    }
}

@Composable
internal fun SettingsNotificationSection(state: SettingsState, events: SettingsEvents) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    var notifStatus by remember { mutableStateOf<String?>(null) }
    SectionHeader("通知栏 / 锁屏 / 超级岛")
    SettingsCard(cardColor = card) {
        ActionRow(Icons.Rounded.Info, "通知自检",
            "通知栏、锁屏没有播放条时，先看这里", anchor = "notification.selfCheck") { notifStatus = events.onNotificationStatus() }
        Divider()
        ActionRow(Icons.Rounded.Refresh, "发一条测试通知",
            "能弹出来，说明通知权限和渠道没问题", anchor = "notification.test") {
            events.onTestNotification()
            Toast.makeText(ctx, "已发送，去下拉通知栏看看", Toast.LENGTH_SHORT).show()
        }
        Divider()
        ActionRow(Icons.Rounded.Info, "打开系统的通知设置",
            "允许通知、打开锁屏通知；小米再打开'焦点通知'", anchor = "notification.system") {
            runCatching {
                ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        Divider()
        ToggleRow("小米焦点通知 / 超级岛",
            "默认关闭：没有焦点通知权限时带上该参数，部分系统会吞掉整条通知。确认已授权再打开",
            state.focusNotification, anchor = "notification.focus", onChange = events.onFocusNotification)
    }

    notifStatus?.let { text ->
        InfoDialog(title = "通知自检", text = text, onClose = { notifStatus = null }, ctx = ctx, label = "MuMusic notif")
    }
}
