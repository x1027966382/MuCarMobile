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
import com.mucar.player.ui.theme.hyperOsTopSafe
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mucar.player.data.CrashReporter
import com.mucar.player.ui.glass.GlassConfig
import kotlin.math.roundToInt

/**
 * 设置页（分层菜单）：
 * 一级 = 分类首页；二级 = 某个分类；三级 = 分类内的细分子页。
 * 全部在本 Composable 内用 page 状态导航，不改动外层 Route。
 */
@Composable
fun SettingsScreen(
    themeMode: Int,
    dynamicColor: Boolean,
    lyricsColor: Int,
    floatingLyrics: Boolean = false,
    lyricInNotification: Boolean = true,
    lyricReplaceArtist: Boolean = true,
    lyricToBluetooth: Boolean = true,
    lyricLockscreenPriorityOnBluetooth: Boolean = false,
    restoreLastSession: Boolean = true,
    onlineEnabled: Boolean = true,
    onlineAutoLyrics: Boolean = true,
    onlineAutoCover: Boolean = true,
    onlineNote: String = "",
    /** 3.2.0：自动刮削状态（设置页展示） */
    scrapeStatus: String = "",
    showTranslation: Boolean = true,
    onlineTranslation: Boolean = true,
    translationStatus: String = "",
    onConfirmModel: () -> Unit = {},
    onDeclineModel: () -> Unit = {},
    onRetryTranslation: () -> Unit = {},
    headsetButtons: Boolean = true,
    pauseOnBtDisconnect: Boolean = true,
    resumeOnBtReconnect: Boolean = true,
    crossfadeSeconds: Int = 3,
    transitionMode: Int = 2,
    albumGapless: Boolean = true,
    autoMix: Boolean = true,
    hiResFloat: Boolean = true,
    onThemeMode: (Int) -> Unit,
    onDynamicColor: (Boolean) -> Unit,
    onLyricsColor: (Int) -> Unit,
    onFloatingLyrics: (Boolean) -> Unit = {},
    onLyricInNotification: (Boolean) -> Unit = {},
    onLyricReplaceArtist: (Boolean) -> Unit = {},
    onLyricToBluetooth: (Boolean) -> Unit = {},
    onLyricLockscreenPriorityOnBluetooth: (Boolean) -> Unit = {},
    onRestoreLastSession: (Boolean) -> Unit = {},
    onOnlineEnabled: (Boolean) -> Unit = {},
    onOnlineAutoLyrics: (Boolean) -> Unit = {},
    onOnlineAutoCover: (Boolean) -> Unit = {},
    onRematchOnline: () -> Unit = {},
    onShowTranslation: (Boolean) -> Unit = {},
    onOnlineTranslation: (Boolean) -> Unit = {},
    onHeadsetButtons: (Boolean) -> Unit = {},
    onPauseOnBtDisconnect: (Boolean) -> Unit = {},
    onResumeOnBtReconnect: (Boolean) -> Unit = {},
    onCrossfadeSeconds: (Int) -> Unit = {},
    onTransitionMode: (Int) -> Unit = {},
    onAlbumGapless: (Boolean) -> Unit = {},
    onAutoMix: (Boolean) -> Unit = {},
    onHiResFloat: (Boolean) -> Unit = {},
    onDiagnostics: () -> String = { "" },
    onExportLog: () -> String = { "" },
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    onLyricsStatus: () -> String = { "" },
    focusNotification: Boolean = false,
    onFocusNotification: (Boolean) -> Unit = {},
    onNotificationStatus: () -> String = { "" },
    onTestNotification: () -> Unit = {},
    onRefreshLibrary: () -> Unit,
    subsonicServers: List<com.mucar.player.data.subsonic.SubsonicServer> = emptyList(),
    onAddSubsonicServer: (name: String, url: String, user: String, pass: String, onDone: (String) -> Unit) -> Unit = { _, _, _, _, d -> d("未接入") },
    onRemoveSubsonicServer: (Long) -> Unit = {},
    onToggleSubsonicServer: (Long, Boolean) -> Unit = { _, _ -> },
    onTestSubsonicServer: (Long, (Boolean, String) -> Unit) -> Unit = { _, _ -> },
    onBack: () -> Unit,
) {
    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val ctx = LocalContext.current
    val bg = MaterialTheme.colorScheme.background
    val card = MaterialTheme.colorScheme.surface

    // 玻璃效果开关：控制全局悬浮条/卡片，设置页自身已改为纯色卡片
    var glassEnabled by remember { mutableStateOf(GlassConfig.enabled(ctx)) }
    var showSubsonicDialog by remember { mutableStateOf(false) }
    var subsonicBusy by remember { mutableStateOf(false) }
    var wdName by remember { mutableStateOf("") }
    var wdUrl by remember { mutableStateOf("") }
    var wdUser by remember { mutableStateOf("") }
    var wdPass by remember { mutableStateOf("") }
    var wdMsg by remember { mutableStateOf("") }
    var subsonicTestingId by remember { mutableStateOf(-1L) }
    var subsonicTestResult by remember { mutableStateOf<Map<Long, Pair<Boolean, String>>>(emptyMap()) }

    // 离开设置页后，仍在飞的 onDone 回调可能触发本地状态写入；加 alive 防护避免渲染异常
    var settingsAlive by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        onDispose { settingsAlive = false }
    }

    // 分层导航："" = 一级分类首页；其它 = 二级/三级页
    var page by remember { mutableStateOf("") }
    var prevPage by remember { mutableStateOf("") }

    var notifStatus by remember { mutableStateOf<String?>(null) }
    var lyricsStatus by remember { mutableStateOf<String?>(null) }
    var diagText by remember { mutableStateOf<String?>(null) }
    var crashText by remember { mutableStateOf<String?>(null) }
    val allFilesGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
        android.os.Environment.isExternalStorageManager()

    val pageTitle = when (page) {
        "" -> "设置"
        "appearance" -> "外观"
        "playback" -> "播放与控制"
        "lyrics" -> "歌词"
        "lockscreen" -> "锁屏 / 通知歌词"
        "notification" -> "通知与超级岛"
        "library" -> "媒体库与在线"
        "online" -> "在线补全"
        "jssource" -> "JS 音源"
        "network" -> "网络与存储"
        "about" -> "诊断与关于"
        else -> "设置"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .hyperOsTopSafe()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                if (page.isEmpty()) onBack()
                else { page = prevPage; prevPage = "" }
            }) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = pageTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        when (page) {
            "" -> {
                // ---------- 一级：分类首页 ----------
                SectionHeader(icon = Icons.Rounded.Palette, title = "设置分类")
                SettingsCard(cardColor = card) {
                    NavRow(Icons.Rounded.Palette, "外观", "主题 · 取色 · 玻璃 · 歌词颜色") { page = "appearance" }
                    ThinDivider()
                    NavRow(Icons.Rounded.PlayArrow, "播放与控制", "恢复播放 · 耳机 · 蓝牙 · 交叉淡化") { page = "playback" }
                    ThinDivider()
                    NavRow(Icons.Rounded.Lyrics, "歌词", "逐字歌词 · 锁屏通知 · 浮动歌词") { page = "lyrics" }
                    ThinDivider()
                    NavRow(Icons.Rounded.Notifications, "通知与超级岛", "通知自检 · 测试 · 焦点通知") { page = "notification" }
                }
                SettingsCard(cardColor = card) {
                    NavRow(Icons.Rounded.LibraryMusic, "媒体库与在线", "扫描 · 联网补全 · JS 音源") { page = "library" }
                    ThinDivider()
                    NavRow(Icons.Rounded.Lan, "网络与存储", "Navidrome 音乐库直连") { page = "network" }
                    ThinDivider()
                    NavRow(Icons.Rounded.Info, "诊断与关于", "日志 · 备份 · 版本信息") { page = "about" }
                }
            }

            "appearance" -> {
                SectionHeader(icon = Icons.Rounded.Palette, title = "主题")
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

                SectionHeader(icon = Icons.Rounded.Refresh, title = "界面")
                SettingsCard(cardColor = card) {
                    if (dynamicSupported) {
                        ToggleRow(
                            title = "封面动态取色",
                            subtitle = "界面强调色与背景光晕跟随当前专辑封面",
                            checked = dynamicColor,
                            onChange = onDynamicColor,
                        )
                        Divider()
                    }
                    ToggleRow(
                        title = "玻璃质感",
                        subtitle = "悬浮条与卡片使用轻微磨砂玻璃；关闭改纯色，重启生效。设置页始终使用纯色卡片",
                        checked = glassEnabled,
                        onChange = {
                            glassEnabled = it
                            GlassConfig.setEnabled(ctx, it)
                        },
                    )
                    Divider()
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        Text("歌词填色", style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground)
                        Text("逐字歌词高亮用的颜色，点色块切换",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            LyricAccentColors.forEachIndexed { i, c ->
                                val selected = lyricsColor == i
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
                                        .clickable { onLyricsColor(i) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        Text("·", color = pickContrast(c),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            "playback" -> {
                SectionHeader(icon = Icons.Rounded.PlayArrow, title = "启动")
                SettingsCard(cardColor = card) {
                    ToggleRow(
                        title = "启动时恢复上次播放",
                        subtitle = "退出 App 或被系统回收后再打开，直接显示上次那首歌和进度(暂停态，不会自己出声)",
                        checked = restoreLastSession,
                        onChange = onRestoreLastSession,
                    )
                }

                SectionHeader(icon = Icons.Rounded.GraphicEq, title = "耳机与蓝牙")
                SettingsCard(cardColor = card) {
                    ToggleRow(
                        title = "耳机按键控制",
                        subtitle = "单击 播放/暂停 · 双击 下一首 · 三击 上一首(有线耳机、蓝牙耳机都适用)",
                        checked = headsetButtons,
                        onChange = onHeadsetButtons,
                    )
                    Divider()
                    ToggleRow(
                        title = "蓝牙断开自动暂停",
                        subtitle = "蓝牙耳机断开时立刻暂停，避免继续空跑进度",
                        checked = pauseOnBtDisconnect,
                        onChange = onPauseOnBtDisconnect,
                    )
                    Divider()
                    ToggleRow(
                        title = "蓝牙重连后自动继续",
                        subtitle = "只有'上次是因为断开才停的'才继续；你自己手动暂停的，不会突然出声",
                        checked = resumeOnBtReconnect,
                        onChange = onResumeOnBtReconnect,
                    )
                }

                SectionHeader(icon = Icons.Rounded.GraphicEq, title = "歌曲衔接")
                SettingsCard(cardColor = card) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("衔接方式", style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onBackground)
                                Text(
                                    text = when (transitionMode) {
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
                                text = if (transitionMode == 0) "关" else "${crossfadeSeconds}s",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ModeChip("直接切换", transitionMode == 0) { onTransitionMode(0) }
                            ModeChip("淡出淡入", transitionMode == 1) { onTransitionMode(1) }
                            ModeChip("混音衔接", transitionMode == 2) { onTransitionMode(2) }
                        }
                        if (transitionMode != 0) {
                            Slider(
                                value = crossfadeSeconds.toFloat(),
                                onValueChange = { onCrossfadeSeconds(it.roundToInt()) },
                                valueRange = 1f..12f,
                                steps = 10,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (transitionMode == 2) {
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
                                modifier = Modifier.fillMaxWidth().clickable { onAlbumGapless(!albumGapless) }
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
                                Switch(checked = albumGapless, onCheckedChange = onAlbumGapless)
                            }
                            Divider()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { onAutoMix(!autoMix) }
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
                                Switch(checked = autoMix, onCheckedChange = onAutoMix)
                            }
                        }
                    }
                }

                SectionHeader(icon = Icons.Rounded.GraphicEq, title = "音频输出")
                SettingsCard(cardColor = card) {
                    Text("音频输出链路：int16 PCM + 应用内处理器链",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    Text(
                        "3.4.5 起固定关闭 32bit 浮点输出：Media3 1.5.1 在 float 输出下会整条跳过" +
                            "应用内音频处理器链，导致渐变对所有 24bit / Hi-Res 曲目失效。" +
                            "现在所有曲目统一走 int16 链路，渐变与 192kHz 降采样都能生效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            "lyrics" -> {
                SectionHeader(icon = Icons.Rounded.Lyrics, title = "歌词")
                SettingsCard(cardColor = card) {
                    ActionRow(Icons.Rounded.Lyrics, "歌词状态",
                        "检查这首歌的歌词有没有读到、从哪来") { lyricsStatus = onLyricsStatus() }
                    Divider()
                    ActionRow(
                        icon = Icons.Rounded.Info,
                        title = if (allFilesGranted) "所有文件访问：已允许" else "允许读取同目录 .lrc",
                        subtitle = if (allFilesGranted) "可以直接读取歌曲同目录的 .lrc 歌词文件"
                        else "Android 13+ 默认只给音频权限，读不到 .lrc。点这里开启'所有文件访问'",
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
                        checked = floatingLyrics,
                        onChange = { enabled ->
                            if (enabled && !android.provider.Settings.canDrawOverlays(ctx)) {
                                runCatching {
                                    ctx.startActivity(Intent(
                                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        android.net.Uri.parse("package:${ctx.packageName}"),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    Toast.makeText(ctx, "请允许'显示在其他应用上层'后再回来开启", Toast.LENGTH_LONG).show()
                                }
                            } else onFloatingLyrics(enabled)
                        },
                    )
                }

                SectionHeader(icon = Icons.Rounded.Lock, title = "锁屏与通知")
                SettingsCard(cardColor = card) {
                    NavRow(Icons.Rounded.Lock, "锁屏 / 通知歌词",
                        "通知栏、锁屏、蓝牙设备的歌词显示位置") {
                        prevPage = "lyrics"; page = "lockscreen"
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
            }

            "lockscreen" -> {
                SectionHeader(icon = Icons.Rounded.Lock, title = "显示到通知栏 / 锁屏")
                SettingsCard(cardColor = card) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Text("系统播放界面只有'标题 / 歌手 / 专辑'三个文字位，没有专门的歌词字段。" +
                            "下面三项分别决定歌词占用哪一格，按你的设备挑着开。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Divider()
                    ToggleRow("通知栏显示歌词", "卡片第二行换成当前歌词，关闭则显示歌手名",
                        lyricInNotification, onLyricInNotification)
                    Divider()
                    ToggleRow("锁屏显示歌词", "占用'歌手'那一行。Android 13+ 锁屏只画标题和歌手两行",
                        lyricReplaceArtist, onLyricReplaceArtist)
                    Divider()
                    ToggleRow("蓝牙设备尝试显示歌词", "写入媒体元数据的专辑字段；能否显示取决于手环/耳机及系统支持",
                        lyricToBluetooth, onLyricToBluetooth)
                    Divider()
                    ToggleRow("蓝牙播放时优先锁屏歌词", "开启后仍把歌词写入锁屏的歌手行；部分蓝牙设备可能因此收不到元数据更新。默认关闭",
                        lyricLockscreenPriorityOnBluetooth, onLyricLockscreenPriorityOnBluetooth)
                }
            }

            "notification" -> {
                SectionHeader(icon = Icons.Rounded.Notifications, title = "通知栏 / 锁屏 / 超级岛")
                SettingsCard(cardColor = card) {
                    ActionRow(Icons.Rounded.Info, "通知自检",
                        "通知栏、锁屏没有播放条时，先看这里") { notifStatus = onNotificationStatus() }
                    Divider()
                    ActionRow(Icons.Rounded.Refresh, "发一条测试通知",
                        "能弹出来，说明通知权限和渠道没问题") {
                        onTestNotification()
                        Toast.makeText(ctx, "已发送，去下拉通知栏看看", Toast.LENGTH_SHORT).show()
                    }
                    Divider()
                    ActionRow(Icons.Rounded.Info, "打开系统的通知设置",
                        "允许通知、打开锁屏通知；小米再打开'焦点通知'") {
                        runCatching {
                            ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                    Divider()
                    ToggleRow("小米焦点通知 / 超级岛",
                        "默认关闭：没有焦点通知权限时带上该参数，部分系统会吞掉整条通知。确认已授权再打开",
                        focusNotification, onFocusNotification)
                }
            }

            "library" -> {
                SectionHeader(icon = Icons.Rounded.LibraryMusic, title = "媒体库")
                SettingsCard(cardColor = card) {
                    ActionRow(Icons.Rounded.Refresh, "重新扫描音乐",
                        "把新下载的歌曲加进曲库", onRefreshLibrary)
                    Divider()
                    ActionRow(Icons.Rounded.TravelExplore, "重新匹配当前歌曲",
                        onlineNote.ifBlank { "强制重查封面 / 歌词 / 详情；查不到会保留已有缓存" },
                        onRematchOnline)
                }

                SectionHeader(icon = Icons.Rounded.CloudDownload, title = "在线与音源")
                SettingsCard(cardColor = card) {
                    NavRow(Icons.Rounded.CloudDownload, "在线补全",
                        "联网补歌词/封面、翻译、自动刮削") { prevPage = "library"; page = "online" }
                    ThinDivider()
                    NavRow(Icons.Rounded.Build, "JS 音源（自定义源）",
                        "导入 LX 脚本、优先级、连通性检测") { prevPage = "library"; page = "jssource" }
                }
            }

            "online" -> {
                SectionHeader(icon = Icons.Rounded.CloudDownload, title = "在线补全")
                SettingsCard(cardColor = card) {
                    ToggleRow("允许联网补全",
                        "本地缺封面 / 歌词时，去 QQ音乐 / 网易云找同步歌词、封面与专辑信息；查到一次就缓存在手机里。Wi-Fi 与移动网络下同样生效",
                        onlineEnabled, onOnlineEnabled)
                    if (onlineEnabled) {
                        Divider()
                        ToggleRow("自动补歌词", "同目录没有 .lrc、文件里也没内嵌歌词时，联网查一次",
                            onlineAutoLyrics, onOnlineAutoLyrics)
                        Divider()
                        ToggleRow("自动补封面", "本机没有内嵌封面时，下载一张并缓存，通知栏和播放页都会用上",
                            onlineAutoCover, onOnlineAutoCover)
                    }
                    Divider()
                    ToggleRow("显示翻译歌词", "歌词原文下方多一行译文小字；播放页歌词区右上角'译'也能随时开关",
                        showTranslation, onShowTranslation)
                    Divider()
                    ToggleRow("联网找译文",
                        "优先网易云/QQ译文，均无译文时用 ML Kit 端侧翻译；歌词不上传，模型可用移动网络下载",
                        onlineTranslation, onOnlineTranslation)
                    if (translationStatus.isNotBlank()) {
                        Text(translationStatus,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        if (translationStatus.startsWith("等待确认")) {
                            Text("首次需要下载约 30MB/语言的模型；确认后允许使用移动网络。国内网络可能下载失败。",
                                modifier = Modifier.padding(horizontal = 16.dp))
                            Row {
                                TextButton(onClick = onConfirmModel) { Text("同意下载") }
                                TextButton(onClick = onDeclineModel) { Text("取消") }
                            }
                        } else if (translationStatus.contains("失败")) {
                            TextButton(onClick = onRetryTranslation) { Text("重试端侧翻译") }
                        }
                    }
                }
                if (scrapeStatus.isNotBlank()) {
                    SettingsCard(cardColor = card) {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text("自动补全状态", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            Text(scrapeStatus, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onBackground)
                            Spacer(Modifier.height(4.dp))
                            Text("切歌时按缺口自动查询，快切会取消上一首的请求；不区分 Wi-Fi / 移动网络。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            "jssource" -> {
                JsSourceSection(cardColor = card)
            }

            "network" -> {
                SectionHeader(icon = Icons.Rounded.Lan, title = "Navidrome 音乐库")
                SettingsCard(cardColor = card) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("在 NAS 上用 Docker 部署 Navidrome，把音乐目录交给它管理。填它的地址与账号即可直连播放。地址支持局域网 IP，也支持公网域名加端口（如 http://music.example.com:4533），不限局域网。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                SettingsCard(cardColor = card) {
                    if (subsonicServers.isEmpty()) {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Text("未添加服务器。", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        subsonicServers.forEachIndexed { i, srv ->
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(srv.name, style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium)
                                        Text(srv.baseUrl, style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(enabled = subsonicTestingId != srv.id,
                                        onClick = {
                                            subsonicTestingId = srv.id
                                            subsonicTestResult = subsonicTestResult - srv.id
                                            onTestSubsonicServer(srv.id) { ok, msg ->
                                                if (settingsAlive) {
                                                    subsonicTestingId = -1L
                                                    subsonicTestResult = subsonicTestResult + (srv.id to (ok to msg))
                                                }
                                            }
                                        }) {
                                        Icon(Icons.Rounded.Speed, contentDescription = "测试连接延迟",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp))
                                    }
                                    Switch(checked = srv.enabled,
                                        onCheckedChange = { onToggleSubsonicServer(srv.id, it) })
                                    IconButton(onClick = { onRemoveSubsonicServer(srv.id) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp))
                                    }
                                }
                                if (subsonicTestingId == srv.id) {
                                    Text("正在测试连接并测量延迟…", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                subsonicTestResult[srv.id]?.let { (ok, msg) ->
                                    Text((if (ok) "● " else "● ") + msg,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (ok) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.error)
                                }
                            }
                            if (i < subsonicServers.lastIndex) ThinDivider()
                        }
                    }
                }
                SettingsCard(cardColor = card) {
                    ActionRow(Icons.Rounded.Add, "添加 Navidrome 服务器",
                        "填地址 / 账号 / 密码，先测连接再入库") { wdMsg = ""; showSubsonicDialog = true }
                }
            }

            "about" -> {
                SectionHeader(icon = Icons.Rounded.BugReport, title = "诊断")
                SettingsCard(cardColor = card) {
                    ActionRow(Icons.Rounded.BugReport, "播放诊断",
                        "某首歌没声音/播不了时，先播一下再看这里") { diagText = onDiagnostics() }
                    Divider()
                    ActionRow(Icons.Rounded.BugReport, "查看崩溃记录",
                        "闪退后这里会保存出错原因，可复制发给开发者") {
                        val log = CrashReporter.lastCrash(ctx)
                        if (log == null) Toast.makeText(ctx, "暂无崩溃记录", Toast.LENGTH_SHORT).show()
                        else crashText = log
                    }
                    Divider()
                    ActionRow(Icons.Rounded.Backup, "导出数据备份",
                        "把歌单与设置导出为 JSON 文件") { onExportBackup() }
                    Divider()
                    ActionRow(Icons.Rounded.Restore, "导入数据备份",
                        "从备份文件恢复歌单与设置") { onImportBackup() }
                    Divider()
                    ActionRow(Icons.Rounded.BugReport, "导出完整诊断日志",
                        "复制整个播放/歌词/封面/通知链路的 debug 日志") {
                        val text = onExportLog()
                        if (text.isBlank()) Toast.makeText(ctx, "暂时没有日志可导出，先播一首歌再试", Toast.LENGTH_SHORT).show()
                        else {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("MuMusic log", text.take(200_000)))
                            Toast.makeText(ctx, "已复制日志到剪贴板", Toast.LENGTH_SHORT).show()
                        }
                    }
                    Divider()
                    ActionRow(Icons.Rounded.BugReport, "分享诊断日志",
                        "用微信/QQ/其他应用把日志作为文本发给我") {
                        val text = onExportLog()
                        if (text.isBlank()) Toast.makeText(ctx, "暂时没有日志可导出", Toast.LENGTH_SHORT).show()
                        else runCatching {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "MuMusic diagnostic log")
                                putExtra(Intent.EXTRA_TEXT, text.take(200_000))
                            }
                            ctx.startActivity(Intent.createChooser(send, "分享 MuMusic 日志"))
                        }.onFailure { Toast.makeText(ctx, "没有可用的分享应用", Toast.LENGTH_SHORT).show() }
                    }
                }

                SectionHeader(icon = Icons.Rounded.Info, title = "关于")
                SettingsCard(cardColor = card) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Text("MuMusic ${remember(ctx) {
                            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                            info.versionName ?: "未知版本"
                        }}", style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "MuMusic 是安卓手机本地音乐播放器，支持蓝牙耳机与手环；启用在线补全时并发访问 QQ音乐 / 网易云 / 酷狗音乐 / 酷我音乐四平台匹配歌词、封面与歌曲详情。\n" +
                                "网易云/QQ译文优先；无译文时外语歌词可用 ML Kit 端侧翻译（支持英语、日语、韩语、俄语、阿拉伯语、印地语、希腊语、泰语、希伯来语、孟加拉语等），歌词不上传。中文歌词不会触发翻译，避免出现两行。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("本版更新", style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "• 设置改为二级/三级分层菜单，查找更清晰\n" +
                                "• 移除本地账号 / 听歌识曲 / 私人云盘\n" +
                                "• 设置卡片改为纯色，减少玻璃效果；外观固定纯黑\n" +
                                "• 保留交叉淡化修复与全应用诊断日志",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "通知栏 / 锁屏不显示播放条时：请确认已允许通知，并且打开一次播放页让媒体会话激活。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    // ---------- 对话框 ----------
    if (showSubsonicDialog) {
        AlertDialog(
            onDismissRequest = { if (!subsonicBusy) showSubsonicDialog = false },
            title = { Text("添加 Navidrome 服务器") },
            text = {
                Column {
                    OutlinedTextField(wdName, { wdName = it }, label = { Text("名称（如 家里NAS）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(wdUrl, { wdUrl = it }, label = { Text("地址 http://域名:4533 或 http://192.168.1.5:4533") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(wdUser, { wdUser = it }, label = { Text("用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(wdPass, { wdPass = it }, label = { Text("密码") }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    if (wdMsg.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(wdMsg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (subsonicBusy) {
                        Spacer(Modifier.height(8.dp))
                        Text("正在连接测试…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !subsonicBusy, onClick = {
                    subsonicBusy = true
                    onAddSubsonicServer(wdName, wdUrl, wdUser, wdPass) { err ->
                        subsonicBusy = false
                        if (err.isBlank()) {
                            showSubsonicDialog = false
                            wdName = ""; wdUrl = ""; wdUser = ""; wdPass = ""
                            Toast.makeText(ctx, "Navidrome 已添加并扫描", Toast.LENGTH_SHORT).show()
                        } else wdMsg = err
                    }
                }) { Text("添加") }
            },
            dismissButton = { TextButton(enabled = !subsonicBusy, onClick = { showSubsonicDialog = false }) { Text("取消") } },
        )
    }

    notifStatus?.let { text ->
        InfoDialog(title = "通知自检", text = text, onClose = { notifStatus = null }, ctx = ctx, label = "MuMusic notif")
    }
    diagText?.let { log ->
        InfoDialog(title = "播放诊断", text = log, onClose = { diagText = null }, ctx = ctx, label = "MuMusic diag")
    }
    crashText?.let { log ->
        AlertDialog(
            onDismissRequest = { crashText = null },
            title = { Text("崩溃日志") },
            text = { Text(log, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("MuMusic crash", log))
                    Toast.makeText(ctx, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    crashText = null
                }) { Text("复制") }
            },
            dismissButton = {
                TextButton(onClick = {
                    CrashReporter.clear(ctx)
                    Toast.makeText(ctx, "已清除", Toast.LENGTH_SHORT).show()
                    crashText = null
                }) { Text("清除") }
            },
        )
    }
    lyricsStatus?.let { text ->
        InfoDialog(title = "歌词状态", text = text, onClose = { lyricsStatus = null }, ctx = ctx, label = "MuMusic lyrics")
    }
}

@Composable
private fun InfoDialog(title: String, text: String, label: String, ctx: Context, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Text(text, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            TextButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText(label, text))
                Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
                onClose()
            }) { Text("复制") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )
}

// ---------- 通用小组件 ----------

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) cs.primary.copy(alpha = 0.16f) else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) cs.primary else cs.outlineVariant),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) cs.primary else cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 20.dp, top = 22.dp, bottom = 8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    }
}

/** 纯色分组卡片：设置页不再使用玻璃/模糊效果 */
@Composable
private fun SettingsCard(cardColor: Color, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(cardColor)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.10f), shape),
    ) {
        Column { content() }
    }
}

/** 一级/二级页面之间的导航入口（带右箭头） */
@Composable
private fun NavRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(38.dp).clip(CircleShape)
                .background(cs.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = cs.onBackground)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null,
            tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(38.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Divider() {
    Box(modifier = Modifier.fillMaxWidth().height(1.dp)
        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)))
}

@Composable
private fun ThinDivider() {
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp)
        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.10f)))
}

// ---------- 3.4.15：JS 音源管理（LX 自定义源脚本） ----------

@Composable
private fun JsSourceSection(cardColor: Color) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(com.mucar.player.data.Prefs.jsSourceEnabled) }
    var scripts by remember { mutableStateOf(com.mucar.player.data.online.JsSourceHost.all()) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?.toString(Charsets.UTF_8)?.let { importText = it; showImport = true }
        }.onFailure { importError = "读取文件失败：${it.message}" }
    }

    SectionHeader(icon = Icons.Rounded.LibraryMusic, title = "JS 音源(自定义源)")

    SettingsCard(cardColor = cardColor) {
        ToggleRow(
            title = "启用 JS 音源兜底",
            subtitle = "导入 LX 格式自定义源脚本，用于网络歌曲在线播放解析(musicUrl)与歌词/封面补全。不登录账号，脚本来自你本地导入，MuMusic 不内置、不联网下载。导入时记录 SHA-256 供校验",
            checked = enabled,
            onChange = {
                enabled = it
                com.mucar.player.data.Prefs.jsSourceEnabled = it
            },
        )
        Divider()

        scripts.forEachIndexed { index, meta ->
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable {
                        val next = scripts.map {
                            if (it.id == meta.id) it.copy(enabled = !it.enabled) else it
                        }
                        scripts = next
                        com.mucar.player.data.online.JsSourceHost.save(next)
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${index + 1}. " + meta.name + if (meta.version.isNotBlank()) " · ${meta.version}" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    val shaShort = if (meta.sha256.length >= 12) meta.sha256.take(12) else meta.sha256
                    Text(
                        text = if (meta.enabled) "已启用" + if (meta.author.isNotBlank()) " · ${meta.author}" else "" + " · SHA $shaShort"
                        else "已停用 · SHA $shaShort",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(enabled = index > 0, onClick = {
                    val next = scripts.toMutableList()
                    val p = next.removeAt(index)
                    next.add(index - 1, p)
                    val reprioritized = next.mapIndexed { i, m -> m.copy(priority = i) }
                    scripts = reprioritized
                    com.mucar.player.data.online.JsSourceHost.save(reprioritized)
                }) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "上移", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(enabled = index < scripts.lastIndex, onClick = {
                    val next = scripts.toMutableList()
                    val p = next.removeAt(index)
                    next.add(index + 1, p)
                    val reprioritized = next.mapIndexed { i, m -> m.copy(priority = i) }
                    scripts = reprioritized
                    com.mucar.player.data.online.JsSourceHost.save(reprioritized)
                }) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "下移", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = {
                    val next = scripts.filterNot { it.id == meta.id }
                    scripts = next
                    com.mucar.player.data.online.JsSourceHost.save(next)
                }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "删除脚本", tint = MaterialTheme.colorScheme.error)
                }
            }
            Divider()
        }

        ActionRow(Icons.Rounded.Add, "导入 JS 音源脚本",
            "从本地 .js 文件导入(LX 自定义源格式)。导入即验证能否运行") { filePicker.launch("*/*") }
        Text(
            text = "提示：搜索到的网络歌曲会按音源优先级依次调用脚本的 musicUrl 解析直链播放。脚本由第三方编写，MuMusic 已记录 SHA-256 供你核对完整性，但无法校验其内容，请自行判断可信度。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        var testing by remember { mutableStateOf(false) }
        var testResults by remember { mutableStateOf<List<com.mucar.player.data.online.OnlineSearch.SourceStatus>>(emptyList()) }
        val testScope = rememberCoroutineScope()
        ActionRow(Icons.Rounded.Speed, "检测音源连通性",
            "测试 QQ / 网易 / 酷狗 / 酷我 搜索接口是否可用及延迟") {
            if (!testing) {
                testing = true
                testResults = emptyList()
                testScope.launch {
                    testResults = com.mucar.player.data.online.OnlineSearch.testSources()
                    testing = false
                }
            }
        }
        if (testing) {
            Text("正在检测...", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        testResults.forEach { st ->
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(st.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(if (st.ok) "· ${st.latencyMs}ms" else "✗ ${st.error}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (st.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        }
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false; importError = "" },
            title = { Text("导入 JS 音源") },
            text = {
                Column {
                    Text("粘贴脚本内容(需含 @name 注释头与 globalThis.lx 协议)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = importText, onValueChange = { importText = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp), maxLines = 12)
                    if (importError.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(importError, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()))
                    }
                    if (busy) {
                        Spacer(Modifier.height(6.dp))
                        Text("正在验证脚本...", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && importText.isNotBlank(), onClick = {
                    busy = true
                    kotlinx.coroutines.MainScope().launch {
                        val init = com.mucar.player.data.online.JsSourceHost.initialize(importText)
                        busy = false
                        if (!init.ok) {
                            importError = init.error.ifBlank { "脚本初始化失败" }
                        } else {
                            val sha = com.mucar.player.data.online.JsSourceHost.computeSha256(importText)
                            val meta = com.mucar.player.data.online.JsSourceHost.Meta(
                                id = java.util.UUID.randomUUID().toString(),
                                name = init.name, version = init.version, author = init.author,
                                description = init.description, content = importText, enabled = true,
                                sha256 = sha, priority = scripts.size, sources = init.sources, actions = init.actions,
                            )
                            val next = scripts + meta
                            com.mucar.player.data.online.JsSourceHost.save(next)
                            scripts = next
                            com.mucar.player.data.Prefs.jsSourceEnabled = true
                            enabled = true
                            showImport = false
                            importText = ""
                            importError = ""
                            Toast.makeText(ctx, "已导入：${init.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("导入并验证") }
            },
            dismissButton = { TextButton(onClick = { showImport = false; importError = "" }) { Text("取消") } },
        )
    }
}

private fun pickContrast(c: Color): Color =
    if (c == Color(0xFFF2F2F7)) Color(0xFF14102B) else Color(0xFF14102B)
