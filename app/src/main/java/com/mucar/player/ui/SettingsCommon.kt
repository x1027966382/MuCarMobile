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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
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

/** 设置页通用小组件（iOS inset grouped 实色卡片、单色图标行、绿色开关）。 */

/** 设置搜索跳转的高亮锚点（SettingsScreen 提供，数秒后自动清除）。 */
internal val LocalSettingsHighlight = compositionLocalOf<String?> { null }

/**
 * 最近使用记录器（SettingsScreen 提供）：带 anchor 的行被改动/打开时调用，
 * 首页「最近使用」据此置顶。默认空实现，预览/测试不落盘。
 */
internal val LocalSettingsRecentRecorder = compositionLocalOf<(String) -> Unit> { {} }

/**
 * 搜索锚点：anchor 与 LocalSettingsHighlight 一致时高亮本行并滚动到可见区。
 * anchor 为 null 时零开销原样返回。
 */
@Composable
internal fun Modifier.settingsAnchor(anchor: String?): Modifier {
    if (anchor == null) return this
    val highlight = LocalSettingsHighlight.current
    val requester = remember(anchor) { BringIntoViewRequester() }
    val active = highlight == anchor
    LaunchedEffect(active) {
        if (active) {
            kotlinx.coroutines.delay(80L) // 等目标页完成首帧布局再滚动
            runCatching { requester.bringIntoView() }
        }
    }
    val bg = if (active) {
        Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
    } else {
        Modifier
    }
    return this.then(bg).bringIntoViewRequester(requester)
}

@Composable
internal fun InfoDialog(title: String, text: String, label: String, ctx: Context, onClose: () -> Unit) {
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

/** iOS 开关：开=系统绿轨道+白钮，关=中性灰 */
@Composable
internal fun BrandSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedTrackColor = if (LocalIsDarkTheme.current) MToken.SwitchGreenDark else MToken.SwitchGreen,
            checkedThumbColor = Color.White,
            checkedBorderColor = Color.Transparent,
            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            uncheckedThumbColor = Color.White,
            uncheckedBorderColor = Color.Transparent,
        ),
    )
}

@Composable
internal fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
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
internal fun SectionHeader(title: String) {
    // iOS inset grouped：分组标题是小号灰字，贴在卡片上方左内缩处
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 32.dp, top = 24.dp, bottom = 7.dp),
    )
}

/** 分组卡片：实色 inset grouped，不用玻璃/描边/投影 */
@Composable
internal fun SettingsCard(cardColor: Color, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp) // iOS 26 inset grouped，大圆角
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(cardColor),
    ) {
        Column { content() }
    }
}

/** 一级/二级页面之间的导航入口（带右箭头） */
@Composable
internal fun NavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    value: String? = null,
    anchor: String? = null,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val recordRecent = LocalSettingsRecentRecorder.current
    Row(
        modifier = Modifier.fillMaxWidth().settingsAnchor(anchor)
            .clickable {
                anchor?.let(recordRecent)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(10.dp))
                .background(cs.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = cs.onPrimary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = cs.onBackground)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        if (!value.isNullOrBlank()) {
            Spacer(Modifier.width(10.dp))
            SettingsValueText(value)
        }
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.ChevronRight, contentDescription = null,
            tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** 列表行右侧当前值（iOS 风格灰字，单色不抢标题）。 */
@Composable
internal fun SettingsValueText(value: String) {
    Text(
        text = value,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 150.dp),
    )
}

@Composable
internal fun ToggleRow(title: String, subtitle: String, checked: Boolean, anchor: String? = null, onChange: (Boolean) -> Unit) {
    val recordRecent = LocalSettingsRecentRecorder.current
    val change: (Boolean) -> Unit = { v ->
        anchor?.let(recordRecent)
        onChange(v)
    }
    Row(
        modifier = Modifier.fillMaxWidth().settingsAnchor(anchor).clickable { change(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        BrandSwitch(checked = checked, onCheckedChange = change)
    }
}

@Composable
internal fun ActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    value: String? = null,
    anchor: String? = null,
    onClick: () -> Unit,
) {
    val recordRecent = LocalSettingsRecentRecorder.current
    Row(
        modifier = Modifier.fillMaxWidth().settingsAnchor(anchor)
            .clickable {
                anchor?.let(recordRecent)
                onClick()
            }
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
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!value.isNullOrBlank()) {
            Spacer(Modifier.width(10.dp))
            SettingsValueText(value)
        }
    }
}

@Composable
internal fun Divider() {
    Box(modifier = Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp)
        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.30f)))
}

@Composable
internal fun ThinDivider() {
    Box(modifier = Modifier.fillMaxWidth().padding(start = 68.dp).height(0.5.dp)
        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.30f)))
}
