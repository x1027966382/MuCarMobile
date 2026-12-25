package com.mucar.player.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mucar.player.audio.EffectPresets
import com.mucar.player.audio.EffectProfile
import com.mucar.player.audio.EffectState
import com.mucar.player.ui.theme.hyperOsTopSafe
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun EffectsScreen(
    state: EffectState,
    customProfiles: List<EffectProfile>,
    onSelectPreset: (String) -> Unit,
    onEqBand: (Int, Float) -> Unit,
    onCustom: (Int?, Int?, Int?, Int?) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleNormalization: (Boolean) -> Unit,
    onToggleBassMax: (Boolean) -> Unit,
    onSaveCustom: (String) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onImportJson: (String) -> Int,
    onExportJson: () -> String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var showSaveDialog by remember { mutableStateOf(false) }
    var showOnlineDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
            }.getOrNull()
            notice = if (text != null && onImportJson(text) > 0) "音效插件导入成功" else "导入失败：不是有效的 .mueffect.json 插件"
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                    it.write(onExportJson())
                }
                true
            }.getOrDefault(false)
            notice = if (ok) "已导出音效插件" else "导出失败"
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().hyperOsTopSafe().navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("音效", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground)
                Text(
                    text = buildString {
                        append("10段均衡 · 低音 · 环绕声场 · 混响")
                        if (state.deviceLabel.isNotBlank()) append(" · 当前设备：${state.deviceLabel}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            ToggleCard(
                title = "启用音效",
                subtitle = if (state.available) "已挂载到当前播放会话" else "等待播放开始后自动挂载",
                checked = state.enabled,
                onCheckedChange = onToggleEnabled,
            )
            ToggleCard(
                title = "重低音拉满",
                subtitle = "低频拉满+限幅防破音，独立于上方开关；覆盖系统音效曲线",
                checked = state.bassMaxEnabled,
                onCheckedChange = onToggleBassMax,
            )
            ToggleCard(
                title = "响度均衡",
                subtitle = "逐曲分析响度自动对齐音量，后台计算不卡切歌",
                checked = state.normalizationEnabled,
                onCheckedChange = onToggleNormalization,
            )

            notice?.let {
                Text(it, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp))
            }

            SectionTitle("官方音效")
            PresetGrid(listOf(EffectPresets.off) + EffectPresets.official, state.presetId, onSelectPreset)

            SectionTitle("豪华座舱")
            PresetGrid(EffectPresets.luxury, state.presetId, onSelectPreset)
            Text(
                "座舱听感模拟，非品牌授权或原厂调音；实际效果取决于耳机/车机与扬声器。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )

            if (customProfiles.isNotEmpty()) {
                SectionTitle("我的音效插件")
                customProfiles.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { preset ->
                            Box(Modifier.weight(1f)) {
                                PresetCard(preset, preset.id == state.presetId, Modifier.fillMaxWidth()) {
                                    onSelectPreset(preset.id)
                                }
                                IconButton(
                                    onClick = { onDeleteCustom(preset.id) },
                                    modifier = Modifier.align(Alignment.TopEnd).size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "删除",
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            SectionTitle("均衡器（拖动曲线）")
            EqCurveEditor(state.profile.eqBandsDb, onEqBand)

            SectionTitle("空间与低音")
            EffectSlider("低音增强", state.profile.bassBoost) { onCustom(it, null, null, null) }
            EffectSlider("环绕声场", state.profile.surround) { onCustom(null, it, null, null) }
            EffectSlider(
                if (state.reverbAvailable || !state.available) "混响空间" else "混响空间（设备不支持）",
                state.profile.reverb,
            ) { onCustom(null, null, it, null) }
            EffectSlider("响度补偿", state.profile.loudnessCompensation) {
                onCustom(null, null, null, it)
            }

            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = { showSaveDialog = true }) { Text("保存为我的音效") }
                TextButton(onClick = {
                    importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                }) { Text("导入插件") }
                TextButton(onClick = { showOnlineDialog = true }) { Text("在线导入") }
                TextButton(onClick = {
                    exportLauncher.launch("mumusic-effect.mueffect.json")
                }) { Text("导出插件") }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("几个实话", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "· 系统自带效果器组出的调音曲线，不是酷狗闭源 DSP。\n" +
                            "· 蓝牙设备/小米杜比自带 EQ 会叠加，异常时关掉其一。\n" +
                            "· 环绕与混响依赖厂商实现，部分机型可能无效果。\n" +
                            "· 每个输出设备（耳机/蓝牙/车机）单独记忆音效，连接自动切换。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSaveDialog) {
        var name by remember { mutableStateOf(state.profile.name) }
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("保存音效") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it },
                    label = { Text("名称") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) onSaveCustom(name)
                    showSaveDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("取消") }
            },
        )
    }

    if (showOnlineDialog) {
        var url by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) showOnlineDialog = false },
            title = { Text("在线导入音效插件") },
            text = {
                Column {
                    Text("粘贴 .mueffect.json 链接，每行一个。插件是纯数据参数，不执行代码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = url, onValueChange = { url = it },
                        label = { Text("https://…/xxx.mueffect.json") })
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val texts = withContext(Dispatchers.IO) {
                            url.lines().map { it.trim() }.filter { it.isNotEmpty() }
                                .mapNotNull { downloadEffectPlugin(it) }
                        }
                        val count = texts.sumOf { onImportJson(it) }
                        busy = false
                        showOnlineDialog = false
                        notice = if (count > 0) "在线导入成功 $count 个音效插件"
                        else "在线导入失败：链接无效或不是音效插件"
                    }
                }) { Text(if (busy) "导入中…" else "导入") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showOnlineDialog = false }) { Text("取消") }
            },
        )
    }
}

/** 下载音效插件文本：仅 http/https、上限 256KB、超时 10s。失败返回 null。 */
private fun downloadEffectPlugin(link: String): String? = runCatching {
    val url = URL(link)
    require(url.protocol == "http" || url.protocol == "https")
    val conn = url.openConnection() as HttpURLConnection
    conn.connectTimeout = 10_000
    conn.readTimeout = 10_000
    conn.instanceFollowRedirects = true
    conn.setRequestProperty("User-Agent", "MuMusic")
    try {
        if (conn.responseCode !in 200..299) return null
        val bytes = conn.inputStream.use { it.readBytes() }
        if (bytes.size > 256 * 1024) null else bytes.toString(Charsets.UTF_8)
    } finally {
        conn.disconnect()
    }
}.getOrNull()

@Composable
private fun ToggleCard(title: String, subtitle: String, checked: Boolean,
                       onCheckedChange: (Boolean) -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground)
                Text(subtitle, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
}

@Composable
private fun PresetGrid(presets: List<EffectProfile>, selectedId: String,
                       onSelect: (String) -> Unit) {
    presets.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { preset ->
                PresetCard(preset, preset.id == selectedId, Modifier.weight(1f)) {
                    onSelect(preset.id)
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun PresetCard(preset: EffectProfile, selected: Boolean,
                       modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        else MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(preset.name, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(4.dp))
            Text(preset.desc, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (preset.author.isNotBlank() || preset.effectVersion.isNotBlank()) {
                Text(
                    listOf(preset.author, preset.effectVersion.takeIf { it.isNotBlank() }?.let { "v$it" })
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 10 段 EQ 拖动曲线：点按/拖动任一频点上下调增益。 */
@Composable
private fun EqCurveEditor(eqBandsDb: List<Float>, onEqBand: (Int, Float) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Canvas(
                modifier = Modifier.fillMaxWidth().height(150.dp)
                    .pointerInput(eqBandsDb) {
                        fun handle(offset: Offset) {
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val idx = ((offset.x / w) * EffectProfile.BAND_COUNT)
                                .toInt().coerceIn(0, EffectProfile.BAND_COUNT - 1)
                            val db = (0.5f - offset.y / h) * 2f * EffectProfile.MAX_DB
                            onEqBand(idx, db.coerceIn(-EffectProfile.MAX_DB, EffectProfile.MAX_DB))
                        }
                        detectTapGestures(onTap = { handle(it) })
                    }
                    .pointerInput(eqBandsDb) {
                        fun handle(offset: Offset) {
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val idx = ((offset.x / w) * EffectProfile.BAND_COUNT)
                                .toInt().coerceIn(0, EffectProfile.BAND_COUNT - 1)
                            val db = (0.5f - offset.y / h) * 2f * EffectProfile.MAX_DB
                            onEqBand(idx, db.coerceIn(-EffectProfile.MAX_DB, EffectProfile.MAX_DB))
                        }
                        detectDragGestures(
                            onDragStart = { handle(it) },
                            onDrag = { change, _ -> handle(change.position); change.consume() },
                        )
                    },
            ) {
                val w = size.width; val h = size.height
                // 零线 + 上下网格
                listOf(0.25f, 0.5f, 0.75f).forEach { f ->
                    drawLine(grid, Offset(0f, h * f), Offset(w, h * f), strokeWidth = 1f)
                }
                val stepX = w / EffectProfile.BAND_COUNT
                fun point(i: Int): Offset {
                    val db = eqBandsDb.getOrElse(i) { 0f }
                    return Offset(stepX * (i + 0.5f),
                        h * (0.5f - db / (2f * EffectProfile.MAX_DB)))
                }
                val path = Path()
                for (i in 0 until EffectProfile.BAND_COUNT) {
                    val pt = point(i)
                    if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                }
                drawPath(path, primary, style = Stroke(width = 3f))
                for (i in 0 until EffectProfile.BAND_COUNT) {
                    drawCircle(primary, radius = 7f, center = point(i))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k").forEach {
                    Text(it, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(30.dp))
                }
            }
        }
    }
}

@Composable
private fun EffectSlider(label: String, value: Int, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.width(110.dp))
            Box(Modifier.weight(1f)) {
                Slider(value = value.toFloat(),
                    onValueChange = { onChange(it.roundToInt()) },
                    valueRange = 0f..100f)
            }
            Text(value.toString(), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(32.dp))
        }
    }
}
