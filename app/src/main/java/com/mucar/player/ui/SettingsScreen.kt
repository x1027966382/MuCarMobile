package com.mucar.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import com.mucar.player.ui.theme.MToken
import com.mucar.player.ui.theme.hyperOsTopSafe

/**
 * 设置页入口：显式导航栈（rememberSaveable）+ 分类首页。
 * 各分类内容拆在 SettingsAppearance/Playback/Lyrics/Library/Network/Diagnostics 文件，
 * 状态与事件收拢为 SettingsState / SettingsEvents，本页只负责导航与分发。
 * 系统返回与顶栏返回共用同一 pop：栈内逐级回退，栈底交回外层路由（onBack）。
 */
@Composable
fun SettingsScreen(
    state: SettingsState,
    events: SettingsEvents,
    onBack: () -> Unit,
) {
    // 栈以逗号拼接的页面名保存，rememberSaveable 只需存一个 String
    var stackNames by rememberSaveable {
        androidx.compose.runtime.mutableStateOf(SettingsNav.initial().joinToString(","))
    }
    val stack = stackNames.split(",").filter { it.isNotBlank() }
    val updateStack: (List<String>) -> Unit = { stackNames = it.joinToString(",") }
    val page = SettingsNav.current(stack)
    val card = MaterialTheme.colorScheme.surface
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var highlightAnchor by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    // 当前值展示用：玻璃/JS 开关不在 SettingsState 里，每次重组直读，
    // 从子页改完返回首页立刻是新值（SP 读取很便宜）
    val glassEnabled = com.mucar.player.ui.glass.GlassConfig.enabled(ctx)
    val jsEnabled = com.mucar.player.data.Prefs.jsSourceEnabled
    val versionName = remember(ctx) {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull() ?: ""
    }
    // 最近使用：改动/打开带 anchor 的设置项时记录，首页置顶（最多 5 条）
    val validAnchors = remember { SettingsSearch.entries.map { it.anchor }.toSet() }
    var recentAnchors by remember {
        mutableStateOf(
            SettingsRecent.parse(
                com.mucar.player.data.Prefs.recentSettingsAnchorsRaw, validAnchors,
            ),
        )
    }
    val recordRecent: (String) -> Unit = { anchor ->
        val next = SettingsRecent.push(recentAnchors, anchor, validAnchors)
        if (next != recentAnchors) {
            recentAnchors = next
            com.mucar.player.data.Prefs.recentSettingsAnchorsRaw =
                SettingsRecent.serialize(next)
        }
    }
    // 搜索/最近使用共用跳转：子页先经父页入栈，返回路径才自然
    val navigateToEntry: (SettingsSearch.Entry) -> Unit = { entry ->
        recordRecent(entry.anchor)
        highlightAnchor = entry.anchor
        searchQuery = ""
        val parent = when (entry.page) {
            SettingsPage.Lockscreen, SettingsPage.Notification -> SettingsPage.Lyrics
            SettingsPage.Online, SettingsPage.JsSource -> SettingsPage.Library
            else -> null
        }
        var next = stack
        if (parent != null) next = SettingsNav.push(next, parent)
        updateStack(SettingsNav.push(next, entry.page))
    }
    // 高亮只闪几秒，之后清除，避免用户自己逛回来还亮着
    LaunchedEffect(highlightAnchor) {
        if (highlightAnchor != null) {
            kotlinx.coroutines.delay(3_000L)
            highlightAnchor = null
        }
    }

    BackHandler(enabled = SettingsNav.canPop(stack)) {
        updateStack(SettingsNav.pop(stack))
    }

    CompositionLocalProvider(
        LocalSettingsHighlight provides highlightAnchor,
        LocalSettingsRecentRecorder provides recordRecent,
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .hyperOsTopSafe()
            .verticalScroll(remember(page) { ScrollState(0) }),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                if (SettingsNav.canPop(stack)) updateStack(SettingsNav.pop(stack)) else onBack()
            }) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = page.title,
                style = MaterialTheme.typography.headlineLarge.copy(fontSize = MToken.Display),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        when (page) {
            SettingsPage.Root -> {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索设置，如 混音、缓存、锁屏") },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = card,
                        unfocusedContainerColor = card,
                        focusedIndicatorColor = MaterialTheme.colorScheme.onBackground,
                        unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                val results = SettingsSearch.search(searchQuery)
                if (searchQuery.isNotBlank()) {
                    SectionHeader("搜索结果")
                    SettingsCard(cardColor = card) {
                        if (results.isEmpty()) {
                            Text(
                                "没有找到相关设置，换个关键词试试",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        } else {
                            results.forEachIndexed { i, entry ->
                                SettingsEntryRow(
                                    entry = entry,
                                    value = SettingsValues.valueFor(
                                        entry.anchor, state, glassEnabled, jsEnabled, versionName,
                                    ),
                                ) { navigateToEntry(entry) }
                                if (i < results.lastIndex) ThinDivider()
                            }
                        }
                    }
                }
                if (searchQuery.isBlank() && recentAnchors.isNotEmpty()) {
                    SectionHeader("最近使用")
                    SettingsCard(cardColor = card) {
                        val recentEntries = recentAnchors.mapNotNull { anchor ->
                            SettingsSearch.entries.firstOrNull { it.anchor == anchor }
                        }
                        recentEntries.forEachIndexed { i, entry ->
                            SettingsEntryRow(
                                entry = entry,
                                value = SettingsValues.valueFor(
                                    entry.anchor, state, glassEnabled, jsEnabled, versionName,
                                ),
                            ) { navigateToEntry(entry) }
                            if (i < recentEntries.lastIndex) ThinDivider()
                        }
                        ThinDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    recentAnchors = emptyList()
                                    com.mucar.player.data.Prefs
                                        .recentSettingsAnchorsRaw = ""
                                }
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                        ) {
                            Text(
                                "清除最近使用",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                SectionHeader("设置分类")
                SettingsCard(cardColor = card) {
                    NavRow(Icons.Rounded.Palette, "外观", "纯黑 · 取色 · 玻璃 · 歌词颜色",
                        value = SettingsValues.appearanceSummary(state, glassEnabled)) {
                        updateStack(SettingsNav.push(stack, SettingsPage.Appearance))
                    }
                    ThinDivider()
                    NavRow(Icons.Rounded.PlayArrow, "播放", "恢复播放 · 耳机蓝牙 · 衔接与智能混音",
                        value = SettingsValues.playbackSummary(state)) {
                        updateStack(SettingsNav.push(stack, SettingsPage.Playback))
                    }
                    ThinDivider()
                    NavRow(Icons.Rounded.Lyrics, "歌词与通知", "逐字歌词 · 内嵌歌词 · 锁屏通知 · 超级岛",
                        value = SettingsValues.lyricsSummary(state)) {
                        updateStack(SettingsNav.push(stack, SettingsPage.Lyrics))
                    }
                    ThinDivider()
                    NavRow(Icons.Rounded.LibraryMusic, "媒体库", "扫描 · 在线补全 · JS 音源",
                        value = SettingsValues.librarySummary(state, jsEnabled)) {
                        updateStack(SettingsNav.push(stack, SettingsPage.Library))
                    }
                }
                SettingsCard(cardColor = card) {
                    NavRow(Icons.Rounded.Lan, "网络与存储", "Navidrome 直连 · 存储占用 · 下载管理",
                        value = SettingsValues.networkSummary(state)) {
                        updateStack(SettingsNav.push(stack, SettingsPage.Network))
                    }
                    ThinDivider()
                    NavRow(Icons.Rounded.BugReport, "数据与诊断", "备份 · 诊断日志 · 崩溃记录") {
                        updateStack(SettingsNav.push(stack, SettingsPage.Diagnostics))
                    }
                    ThinDivider()
                    NavRow(Icons.Rounded.Info, "关于", "版本信息 · 更新日志 · 检查更新",
                        value = if (versionName.isBlank()) null else "v$versionName") {
                        updateStack(SettingsNav.push(stack, SettingsPage.About))
                    }
                }
            }
            SettingsPage.Appearance -> SettingsAppearanceSection(state, events)
            SettingsPage.Playback -> SettingsPlaybackSection(state, events)
            SettingsPage.Lyrics -> SettingsLyricsSection(
                state, events,
                onOpenLockscreen = { updateStack(SettingsNav.push(stack, SettingsPage.Lockscreen)) },
                onOpenNotification = { updateStack(SettingsNav.push(stack, SettingsPage.Notification)) },
            )
            SettingsPage.Lockscreen -> SettingsLockscreenSection(state, events)
            SettingsPage.Notification -> SettingsNotificationSection(state, events)
            SettingsPage.Library -> SettingsLibrarySection(
                state, events,
                onOpenOnline = { updateStack(SettingsNav.push(stack, SettingsPage.Online)) },
                onOpenJsSource = { updateStack(SettingsNav.push(stack, SettingsPage.JsSource)) },
            )
            SettingsPage.Online -> SettingsOnlineSection(state, events)
            SettingsPage.JsSource -> JsSourceSection(cardColor = card)
            SettingsPage.Network -> SettingsNetworkSection(state, events)
            SettingsPage.Diagnostics -> SettingsDiagnosticsSection(events)
            SettingsPage.About -> SettingsAboutSection()
        }

        Spacer(Modifier.height(24.dp))
    }
    }
}

/** 搜索结果 / 最近使用共用行：标题 + 所属分类，右侧当前值 + 箭头。 */
@Composable
private fun SettingsEntryRow(
    entry: SettingsSearch.Entry,
    value: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                entry.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                entry.page.title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!value.isNullOrBlank()) {
            Spacer(Modifier.width(10.dp))
            SettingsValueText(value)
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.Rounded.ChevronRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
