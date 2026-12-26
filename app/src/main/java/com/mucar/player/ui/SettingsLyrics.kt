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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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

/** 设置 · 歌词与通知：浮动歌词、锁屏/通知歌词、通知与超级岛同页分区。 */

@Composable
internal fun SettingsLyricsSection(state: SettingsState, events: SettingsEvents) {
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
        ToggleRow("显示歌词译文", "在线歌词带译文时（网易云/QQ/插件），原文下方小字显示译文",
            state.showLyricTranslation, anchor = "lyrics.translation", onChange = events.onShowLyricTranslation)
        Divider()
        ToggleRow(
            title = "悬浮歌词",
            subtitle = "在桌面/其他应用上方显示当前歌词，形态与样式在下方调",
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

    FloatingLyricsSettingsSection(state.floatingLyrics)

    SettingsLockscreenSection(state, events)

    SettingsNotificationSection(state, events)

    SettingsCard(cardColor = card) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("如何获得逐字歌词？", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(6.dp))
            Text(
                "歌词优先级：手动关联 > 文件内嵌歌词 > 同名 .lrc > 在线搜索补全。\n" +
                    "播放页「…」菜单可手动搜索歌词关联保存，也可直接编辑歌词。\n" +
                    "内嵌支持 ID3 USLT/SYLT、FLAC/Vorbis LYRICS、M4A ©lyr 等。\n" +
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
    SectionHeader("锁屏与通知歌词")
    SettingsCard(cardColor = card) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("系统播放界面只有'标题 / 歌手 / 专辑'三个文字位，没有专门的歌词字段。" +
                "下面三项分别决定歌词占用哪一格，按你的设备挑着开。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Divider()
        ToggleRow("通知栏显示歌词", "卡片第二行换成当前歌词，带逐字进度条，展开可看下一句；关闭则显示歌手名",
            state.lyricInNotification, anchor = "lockscreen.inNotification", onChange = events.onLyricInNotification)
        Divider()
        ToggleRow("锁屏显示歌词", "占用'歌手'那一行。Android 13+ 锁屏只画标题和歌手两行，没有独立歌词位；逐字进度锁屏不显示",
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
    // 后台保障/超级岛状态：从系统设置返回（ON_RESUME）时刷新，别显示过期状态
    var guardStatus by remember { mutableStateOf("") }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ctx) {
        fun refresh() {
            guardStatus = com.mucar.player.data.BackgroundGuard.statusLine(ctx) +
                "\n" + com.mucar.player.data.XiaomiFocus.statusLine(ctx)
        }
        refresh()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    SectionHeader("通知与超级岛")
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
        Divider()
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("后台播放保障", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(guardStatus, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Divider()
        ActionRow(Icons.Rounded.Info, "加入电池优化白名单",
            "不受系统省电限制，后台连播不被杀", anchor = "notification.batteryWhitelist") {
            com.mucar.player.data.BackgroundGuard.openBatteryWhitelist(ctx)
        }
        Divider()
        ActionRow(Icons.Rounded.Refresh, "自启动管理（小米）",
            "在 HyperOS 里允许 MuMusic 自启动；非小米跳应用详情", anchor = "notification.autoStart") {
            com.mucar.player.data.BackgroundGuard.openAutoStart(ctx)
        }
        Divider()
        ActionRow(Icons.Rounded.Info, "省电策略 / 后台运行（小米）",
            "设为无限制，避免切后台被回收；非小米跳应用详情", anchor = "notification.powerPolicy") {
            com.mucar.player.data.BackgroundGuard.openPowerPolicy(ctx)
        }
    }

    notifStatus?.let { text ->
        InfoDialog(title = "通知自检", text = text, onClose = { notifStatus = null }, ctx = ctx, label = "MuMusic notif")
    }
}

/** 悬浮歌词双形态设置：桌面卡（拖动/锁定/穿透/字号/底色）与状态栏条（位置/对齐/阴影）。 */
@Composable
internal fun FloatingLyricsSettingsSection(enabled: Boolean) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    val prefs = com.mucar.player.data.Prefs
    var mode by remember { mutableStateOf(prefs.floatingMode) }
    var locked by remember { mutableStateOf(prefs.floatingCardLocked) }
    var touchThrough by remember { mutableStateOf(prefs.floatingCardTouchThrough) }
    var showTitle by remember { mutableStateOf(prefs.floatingShowTitle) }
    var cardFont by remember { mutableStateOf(prefs.floatingCardFontSp) }
    var cardBg by remember { mutableStateOf(prefs.floatingCardBg) }
    var cardAlpha by remember { mutableStateOf(prefs.floatingCardBgAlpha) }
    var barTop by remember { mutableStateOf(prefs.floatingBarTopDp) }
    var barAlign by remember { mutableStateOf(prefs.floatingBarAlign) }
    var barFont by remember { mutableStateOf(prefs.floatingBarFontSp) }
    var barShadow by remember { mutableStateOf(prefs.floatingBarShadow) }
    var barBg by remember { mutableStateOf(prefs.floatingBarBg) }
    var barAlpha by remember { mutableStateOf(prefs.floatingBarBgAlpha) }

    fun refresh() {
        if (enabled) com.mucar.player.widget.FloatingLyrics.refresh(ctx)
    }

    SectionHeader("悬浮歌词形态")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("lyrics.floatingMode")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text("显示形态", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(
                if (mode == 0) "桌面卡：胶囊卡片，可拖动位置"
                else "状态栏条：贴屏幕顶部一行，恒点击穿透",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            SettingsChipRow {
                ModeChip("桌面卡", mode == 0) {
                    mode = 0; prefs.floatingMode = 0; refresh()
                }
                ModeChip("状态栏条", mode == 1) {
                    mode = 1; prefs.floatingMode = 1; refresh()
                }
            }
        }
        Divider()
        if (mode == 0) {
            ToggleRow("锁定位置", "锁定后卡片不能拖动，防止误碰移位",
                locked, anchor = "lyrics.floatingLock") {
                locked = it; prefs.floatingCardLocked = it; refresh()
            }
            Divider()
            ToggleRow("点击穿透", "开启后触摸直接落到下层应用，卡片不能拖动",
                touchThrough, anchor = "lyrics.floatingThrough") {
                touchThrough = it; prefs.floatingCardTouchThrough = it; refresh()
            }
            Divider()
            ToggleRow("显示歌名", "歌词上方小字显示当前歌名",
                showTitle, anchor = "lyrics.floatingTitle") {
                showTitle = it; prefs.floatingShowTitle = it; refresh()
            }
            Divider()
            Column(modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("歌词字号", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f))
                    SettingsValueText("${cardFont}sp")
                }
                Slider(
                    value = cardFont.toFloat(),
                    onValueChange = { cardFont = it.roundToInt() },
                    onValueChangeFinished = {
                        prefs.floatingCardFontSp = cardFont; refresh()
                    },
                    valueRange = 11f..26f, steps = 14,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("底色", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                SettingsChipRow {
                    listOf("深色", "浅色", "无底色").forEachIndexed { i, label ->
                        ModeChip(label, cardBg == i) {
                            cardBg = i; prefs.floatingCardBg = i; refresh()
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("底色透明度", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f))
                    SettingsValueText("$cardAlpha%")
                }
                Slider(
                    value = cardAlpha.toFloat(),
                    onValueChange = { cardAlpha = it.roundToInt() },
                    onValueChangeFinished = {
                        prefs.floatingCardBgAlpha = cardAlpha; refresh()
                    },
                    valueRange = 0f..100f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("距顶位置", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f))
                    SettingsValueText("${barTop}dp")
                }
                Text("0 = 贴状态栏位置；往下调可避开刘海/挖孔",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    value = barTop.toFloat(),
                    onValueChange = { barTop = it.roundToInt() },
                    onValueChangeFinished = {
                        prefs.floatingBarTopDp = barTop; refresh()
                    },
                    valueRange = 0f..160f,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("对齐", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                SettingsChipRow {
                    listOf("靠左", "居中", "靠右").forEachIndexed { i, label ->
                        ModeChip(label, barAlign == i) {
                            barAlign = i; prefs.floatingBarAlign = i; refresh()
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("歌词字号", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f))
                    SettingsValueText("${barFont}sp")
                }
                Slider(
                    value = barFont.toFloat(),
                    onValueChange = { barFont = it.roundToInt() },
                    onValueChangeFinished = {
                        prefs.floatingBarFontSp = barFont; refresh()
                    },
                    valueRange = 11f..26f, steps = 14,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("底色", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                SettingsChipRow {
                    listOf("深色", "浅色", "无底色").forEachIndexed { i, label ->
                        ModeChip(label, barBg == i) {
                            barBg = i; prefs.floatingBarBg = i; refresh()
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("底色透明度", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f))
                    SettingsValueText("$barAlpha%")
                }
                Slider(
                    value = barAlpha.toFloat(),
                    onValueChange = { barAlpha = it.roundToInt() },
                    onValueChangeFinished = {
                        prefs.floatingBarBgAlpha = barAlpha; refresh()
                    },
                    valueRange = 0f..100f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Divider()
            ToggleRow("文字阴影", "无底色时靠阴影保证在浅色背景上也能看清",
                barShadow, anchor = "lyrics.floatingBarShadow") {
                barShadow = it; prefs.floatingBarShadow = it; refresh()
            }
        }
    }
}
