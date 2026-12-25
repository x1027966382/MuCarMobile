package com.mucar.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.ui.theme.MToken
import com.mucar.player.ui.theme.hyperOsTopSafe

/**
 * 设置页入口：六个一级分类 + 搜索。
 * 除 MusicFree 插件管理外不再嵌套子页；锁屏/通知、在线补全、权限/备份/关于
 * 都在所属分类页内分区展示。系统返回与顶栏返回共用同一 pop。
 */
@Composable
fun SettingsScreen(
    state: SettingsState,
    events: SettingsEvents,
    onOpenEffects: () -> Unit,
    onBack: () -> Unit,
    initialPage: SettingsPage? = null,
    initialPageTick: Int = 0,
    resetTick: Int = 0,
) {
    // 栈以逗号拼接的页面名保存；sanitize 清掉旧版本已删除的页面名。
    var stackNames by rememberSaveable {
        mutableStateOf(SettingsNav.initial().joinToString(","))
    }
    val stack = SettingsNav.sanitize(
        stackNames.split(",").filter { it.isNotBlank() },
    )
    val updateStack: (List<String>) -> Unit = {
        stackNames = SettingsNav.sanitize(it).joinToString(",")
    }
    // 外部直达页（首页下载管理等）：返回直接回进入处，不经设置中间页。
    // handled tick 跨重组保存，避免离开设置再回来时旧 tick 再次触发跳页。
    var directPageName by rememberSaveable { mutableStateOf<String?>(null) }
    var handledInitialTick by rememberSaveable { mutableStateOf(0) }
    var handledResetTick by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(initialPageTick) {
        if (initialPageTick > 0 && initialPage != null &&
            initialPageTick != handledInitialTick
        ) {
            handledInitialTick = initialPageTick
            directPageName = initialPage.name
            updateStack(SettingsNav.push(SettingsNav.initial(), initialPage))
        }
    }
    // 普通入口（底栏/曲库/播放页）每次从设置根页开始，不残留上次深层页
    LaunchedEffect(resetTick) {
        if (resetTick > 0 && resetTick != handledResetTick) {
            handledResetTick = resetTick
            directPageName = null
            updateStack(SettingsNav.initial())
        }
    }
    val page = SettingsNav.current(stack)
    val card = MaterialTheme.colorScheme.surface
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var highlightAnchor by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    // 搜索结果当前值用：玻璃/JS 开关不在 SettingsState 里，每次重组直读。
    val glassEnabled = com.mucar.player.ui.glass.GlassConfig.enabled(ctx)
    val jsEnabled = com.mucar.player.data.Prefs.pluginEnabled
    val versionName = remember(ctx) {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull() ?: ""
    }

    // 搜索跳转：MusicFree 插件先经媒体库入栈，返回路径才自然。
    val navigateToEntry: (SettingsSearch.Entry) -> Unit = { entry ->
        directPageName = null
        highlightAnchor = entry.anchor
        searchQuery = ""
        var next = stack
        if (entry.page == SettingsPage.Plugins) {
            next = SettingsNav.push(next, SettingsPage.Library)
        }
        if (entry.page == SettingsPage.Downloads) {
            next = SettingsNav.push(next, SettingsPage.Network)
        }
        updateStack(SettingsNav.push(next, entry.page))
    }
    // 高亮只闪几秒，之后清除，避免用户自己逛回来还亮着。
    LaunchedEffect(highlightAnchor) {
        if (highlightAnchor != null) {
            kotlinx.coroutines.delay(3_000L)
            highlightAnchor = null
        }
    }

    val isDirectPage = directPageName != null &&
        SettingsNav.current(stack).name == directPageName
    BackHandler(enabled = SettingsNav.canPop(stack)) {
        if (isDirectPage) {
            directPageName = null
            onBack()
        } else {
            updateStack(SettingsNav.pop(stack))
        }
    }

    CompositionLocalProvider(LocalSettingsHighlight provides highlightAnchor) {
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
                    when {
                        isDirectPage -> {
                            directPageName = null
                            onBack()
                        }
                        SettingsNav.canPop(stack) ->
                            updateStack(SettingsNav.pop(stack))
                        else -> onBack()
                    }
                }) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                }
                Text(
                    text = page.title,
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = MToken.Display,
                    ),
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
                            Icon(
                                Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = card,
                            unfocusedContainerColor = card,
                            focusedIndicatorColor =
                                MaterialTheme.colorScheme.onBackground,
                            unfocusedIndicatorColor =
                                androidx.compose.ui.graphics.Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                    val results = SettingsSearch.search(searchQuery)
                    if (searchQuery.isNotBlank()) {
                        SectionHeader("搜索结果")
                        SettingsCard(cardColor = card) {
                            if (results.isEmpty()) {
                                Text(
                                    "没有找到相关设置，换个关键词试试",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp,
                                        vertical = 14.dp,
                                    ),
                                )
                            } else {
                                results.forEachIndexed { i, entry ->
                                    SettingsEntryRow(
                                        entry = entry,
                                        value = SettingsValues.valueFor(
                                            entry.anchor,
                                            state,
                                            glassEnabled,
                                            jsEnabled,
                                            versionName,
                                        ),
                                    ) { navigateToEntry(entry) }
                                    if (i < results.lastIndex) ThinDivider()
                                }
                            }
                        }
                    }
                    SectionHeader("设置分类")
                    SettingsCard(cardColor = card) {
                        NavRow(
                            Icons.Rounded.Palette,
                            "外观与首页",
                            "取色 · 玻璃 · 歌词颜色 · 天气",
                        ) {
                            updateStack(
                                SettingsNav.push(stack, SettingsPage.Appearance),
                            )
                        }
                        ThinDivider()
                        NavRow(
                            Icons.Rounded.PlayArrow,
                            "播放与音效",
                            "恢复播放 · 耳机蓝牙 · 衔接混音 · 音效",
                        ) {
                            updateStack(
                                SettingsNav.push(stack, SettingsPage.Playback),
                            )
                        }
                        ThinDivider()
                        NavRow(
                            Icons.Rounded.Lyrics,
                            "歌词与通知",
                            "浮动歌词 · 锁屏歌词 · 超级岛",
                        ) {
                            updateStack(
                                SettingsNav.push(stack, SettingsPage.Lyrics),
                            )
                        }
                        ThinDivider()
                        NavRow(
                            Icons.Rounded.LibraryMusic,
                            "媒体库与在线",
                            "扫描 · 在线补全 · MusicFree 插件 · 曲库健康",
                        ) {
                            updateStack(
                                SettingsNav.push(stack, SettingsPage.Library),
                            )
                        }
                        ThinDivider()
                        NavRow(
                            Icons.Rounded.Lan,
                            "网络与存储",
                            "Navidrome · 下载 · 缓存",
                        ) {
                            updateStack(
                                SettingsNav.push(stack, SettingsPage.Network),
                            )
                        }
                        ThinDivider()
                        NavRow(
                            Icons.Rounded.BugReport,
                            "数据与关于",
                            "权限 · 备份 · 诊断 · 版本更新",
                        ) {
                            updateStack(
                                SettingsNav.push(stack, SettingsPage.Data),
                            )
                        }
                    }
                }
                SettingsPage.Appearance ->
                    SettingsAppearanceSection(state, events)
                SettingsPage.Playback ->
                    SettingsPlaybackSection(state, events, onOpenEffects)
                SettingsPage.Lyrics ->
                    SettingsLyricsSection(state, events)
                SettingsPage.Library -> SettingsLibrarySection(
                    state,
                    events,
                    onOpenPlugins = {
                        updateStack(
                            SettingsNav.push(stack, SettingsPage.Plugins),
                        )
                    },
                )
                SettingsPage.Plugins -> PluginsSection(cardColor = card)
                SettingsPage.Network -> SettingsNetworkSection(
                    state, events,
                    onOpenDownloads = {
                        updateStack(SettingsNav.push(stack, SettingsPage.Downloads))
                    },
                )
                SettingsPage.Downloads -> SettingsDownloadsSection(events)
                SettingsPage.Data -> {
                    SettingsDiagnosticsSection(events)
                    SettingsAboutSection()
                    SettingsResetCard(state, events)
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 搜索结果行：标题 + 所属分类，右侧当前值 + 箭头。 */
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
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
