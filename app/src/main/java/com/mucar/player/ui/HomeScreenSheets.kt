package com.mucar.player.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.ContinueSession
import com.mucar.player.data.HomeSection
import com.mucar.player.data.HomeSectionStore
import com.mucar.player.data.HomeSections
import com.mucar.player.data.HomeSongAction
import com.mucar.player.data.HourForecast
import com.mucar.player.data.ListeningLog
import com.mucar.player.data.Recommendations
import com.mucar.player.data.SessionResume
import com.mucar.player.data.Song
import com.mucar.player.data.WeatherStore
import com.mucar.player.data.homeSongActions
import com.mucar.player.data.online.OnlineTrack
import com.mucar.player.ui.hig.GlassStyle.glassCard
import com.mucar.player.ui.theme.Dimens
import com.mucar.player.ui.theme.MToken
import com.mucar.player.ui.theme.LocalDeviceProfile
import com.mucar.player.ui.theme.TABULAR_NUM_FONT_FEATURE
import com.mucar.player.ui.theme.hyperOsTopSafe
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// 首页两个底部 Sheet（板块编辑 / 天气详情），自 HomeScreen.kt 拆出（大文件拆分首轮，纯搬移）。

/**
 * 首页板块编辑：开关显隐 + 上/下移排序，改动立即持久化并反映到首页。
 * 单色行 + 发丝分隔线，与分类行同一语言。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomizeSectionsSheet(
    entries: List<HomeSections.Entry>,
    onToggle: (HomeSection) -> Unit,
    onMove: (Int, Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "编辑首页板块",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "开关控制显示，箭头调整顺序，立即生效",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "恢复默认",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onReset)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            entries.forEachIndexed { index, entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.section.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (entry.visible) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "上移${entry.section.label}",
                        tint = if (index == 0) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(enabled = index > 0) { onMove(index, index - 1) }
                            .padding(2.dp),
                    )
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "下移${entry.section.label}",
                        tint = if (index == entries.lastIndex) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(enabled = index < entries.lastIndex) {
                                onMove(index, index + 1)
                            }
                            .padding(2.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = entry.visible,
                        onCheckedChange = { onToggle(entry.section) },
                    )
                }
                if (index != entries.lastIndex) {
                    Box(
                        Modifier.fillMaxWidth().height(0.5.dp)
                            .background(
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                            ),
                    )
                }
            }
        }
    }
}

/**
 * 天气详情：当前天气 + Open-Meteo 逐小时预报（未来 24 小时横滑）
 * + 场景歌单链接（滚到首页场景板块；板块被隐藏时直接播放）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeatherDetailSheet(
    weather: WeatherStore.Weather,
    scene: Recommendations.ScenePlaylist,
    onSceneLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var hourly by remember { mutableStateOf<List<HourForecast>?>(null) }
    LaunchedEffect(Unit) {
        hourly = WeatherStore.loadHourly(context)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    weatherIcon(weather.code),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${weather.tempC}°" +
                            WeatherStore.conditionText(weather.code)
                                .takeIf { it.isNotEmpty() }
                                ?.let { " $it" }.orEmpty(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = weather.city?.let { "$it · 逐小时预报" } ?: "逐小时预报",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            val hours = hourly
            when {
                hours == null -> Text(
                    text = "正在加载逐小时预报...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                hours.isEmpty() -> Text(
                    text = "暂无逐小时数据，检查网络后下拉首页刷新再试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(hours, key = { "${it.dayOffset}-${it.hourLabel}" }) { hour ->
                        Column(
                            modifier = Modifier
                                .width(58.dp)
                                .clip(RoundedCornerShape(Dimens.RadiusMedium))
                                .background(
                                    if (hour.isNow) {
                                        MaterialTheme.colorScheme.onSurface
                                            .copy(alpha = 0.10f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                            .copy(alpha = 0.04f)
                                    },
                                )
                                .padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = when {
                                    hour.isNow -> "现在"
                                    hour.dayOffset > 0 && hour.hourLabel == "00:00" -> "明天"
                                    else -> hour.hourLabel
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (hour.isNow) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Spacer(Modifier.height(6.dp))
                            Icon(
                                weatherIcon(hour.code),
                                contentDescription = WeatherStore
                                    .conditionText(hour.code).ifEmpty { null },
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "${hour.tempC}°",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFeatureSettings = TABULAR_NUM_FONT_FEATURE,
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = hour.precipProb?.let { "$it%" } ?: " ",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = TABULAR_NUM_FONT_FEATURE,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (scene.songs.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Dimens.RadiusLarge))
                        .background(MaterialTheme.colorScheme.onSurface)
                        .clickable(onClick = onSceneLink)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "场景歌单 · ${scene.title}",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.surface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = scene.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
