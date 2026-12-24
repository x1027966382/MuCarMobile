package com.mucar.player.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mucar.player.data.BackupCore
import com.mucar.player.data.DataMigration
import com.mucar.player.data.Prefs
import com.mucar.player.data.WebDavBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 备份与恢复弹窗：勾选分类导出（文件/WebDAV）、恢复预览后选追加/替换。
 * 备份不含密钥/密码；WebDAV 密码加密存储、不进日志。
 */
@Composable
internal fun BackupDialog(
    onDismiss: () -> Unit,
    onRestored: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember {
        mutableStateOf(BackupCore.Category.entries.toSet())
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    // WebDAV 配置（密码框留空 = 用已保存的加密密码）
    var davUrl by remember { mutableStateOf(Prefs.webDavBackupUrl) }
    var davUser by remember { mutableStateOf(Prefs.webDavBackupUser) }
    var davPass by remember { mutableStateOf("") }
    var davFile by remember { mutableStateOf(Prefs.webDavBackupFile) }
    val hasSavedPass = remember { Prefs.webDavBackupPassword.isNotEmpty() }
    // 待恢复预览
    var pendingJson by remember { mutableStateOf<String?>(null) }
    var pendingPreview by remember { mutableStateOf<BackupCore.Preview?>(null) }

    fun davConfig(): WebDavBackup.Config {
        Prefs.webDavBackupUrl = davUrl
        Prefs.webDavBackupUser = davUser
        Prefs.webDavBackupFile = davFile
        if (davPass.isNotEmpty()) Prefs.webDavBackupPassword = davPass
        return WebDavBackup.Config(
            url = davUrl, user = davUser,
            password = if (davPass.isNotEmpty()) davPass
            else Prefs.webDavBackupPassword,
            fileName = davFile,
        )
    }

    fun showPreview(json: String?) {
        val preview = json?.let { DataMigration.preview(it) }
        if (json == null || preview == null) {
            status = "备份文件格式不对或版本不兼容"
            Toast.makeText(ctx, status, Toast.LENGTH_LONG).show()
        } else {
            pendingJson = json
            pendingPreview = preview
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val json = DataMigration.export(ctx, selected)
                        ctx.contentResolver.openOutputStream(uri)?.use {
                            it.write(json.toByteArray(Charsets.UTF_8))
                        } ?: throw IllegalStateException("无法写入所选文件")
                    }.isSuccess
                }
                status = if (ok) "备份已导出（${selected.size} 类）" else "导出失败"
                Toast.makeText(ctx, status, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val json = withContext(Dispatchers.IO) {
                    DataMigration.readUri(ctx, uri)
                }
                showPreview(json)
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("备份与恢复") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    "勾选要备份的内容。备份不含密钥与密码：插件变量值、" +
                        "Navidrome 密码恢复后需重填。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                BackupCore.Category.entries.forEach { cat ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            selected = if (cat in selected) selected - cat
                            else selected + cat
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = cat in selected,
                            onCheckedChange = {
                                selected = if (it) selected + cat else selected - cat
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colorScheme.onBackground,
                                checkmarkColor = MaterialTheme.colorScheme.background,
                            ),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cat.label, style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground)
                            Text(cat.detail, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(
                        enabled = !busy && selected.isNotEmpty(),
                        onClick = {
                            exportLauncher.launch(DataMigration.backupFileName())
                        },
                    ) { Text("导出到文件") }
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "*/*"))
                        },
                    ) { Text("从文件恢复") }
                }
                Spacer(Modifier.height(12.dp))
                Text("WebDAV 备份", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground)
                Text(
                    "填 NAS 的 WebDAV 目录地址即可，密码加密保存在本机、不进日志。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    davUrl, { davUrl = it },
                    label = { Text("地址 http://域名:5005/backup/") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    davUser, { davUser = it }, label = { Text("用户名") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    davPass, { davPass = it },
                    label = {
                        Text(if (hasSavedPass) "密码（已保存，留空不改）" else "密码")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    davFile, { davFile = it }, label = { Text("备份文件名") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row {
                    TextButton(
                        enabled = !busy && selected.isNotEmpty(),
                        onClick = {
                            busy = true
                            status = "正在上传到 WebDAV…"
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        WebDavBackup.upload(
                                            davConfig(),
                                            DataMigration.export(ctx, selected),
                                        )
                                    }
                                }
                                busy = false
                                status = result.fold(
                                    onSuccess = { "已上传到 WebDAV（${selected.size} 类）" },
                                    onFailure = { it.message ?: "上传失败" },
                                )
                                Toast.makeText(ctx, status, Toast.LENGTH_LONG).show()
                            }
                        },
                    ) { Text("上传到 WebDAV") }
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            status = "正在从 WebDAV 下载…"
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { WebDavBackup.download(davConfig()) }
                                }
                                busy = false
                                result.fold(
                                    onSuccess = { showPreview(it) },
                                    onFailure = {
                                        status = it.message ?: "下载失败"
                                        Toast.makeText(ctx, status, Toast.LENGTH_LONG)
                                            .show()
                                    },
                                )
                            }
                        },
                    ) { Text("从 WebDAV 恢复") }
                }
                if (status.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("关闭") }
        },
    )

    val preview = pendingPreview
    val json = pendingJson
    if (preview != null && json != null) {
        RestorePreviewDialog(
            preview = preview,
            onDismiss = { pendingPreview = null; pendingJson = null },
            onConfirm = { cats, mode ->
                pendingPreview = null
                pendingJson = null
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        DataMigration.restore(ctx, json, cats, mode) != null
                    }
                    busy = false
                    status = if (ok) {
                        "恢复完成（${if (mode == BackupCore.RestoreMode.Append) "追加" else "替换"}，" +
                            "${cats.size} 类），部分设置重启 App 后完全生效"
                    } else "恢复失败：文件格式不对"
                    Toast.makeText(ctx, status, Toast.LENGTH_LONG).show()
                    if (ok) onRestored()
                }
            },
        )
    }
}

/** 恢复预览：看清备份里有什么、勾选恢复哪些、选追加还是替换。 */
@Composable
private fun RestorePreviewDialog(
    preview: BackupCore.Preview,
    onDismiss: () -> Unit,
    onConfirm: (Set<BackupCore.Category>, BackupCore.RestoreMode) -> Unit,
) {
    var selected by remember(preview) {
        mutableStateOf(preview.categories.map { it.category }.toSet())
    }
    var mode by remember { mutableStateOf(BackupCore.RestoreMode.Append) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("恢复预览") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    "备份时间：${preview.exportedAt.ifBlank { "未知" }}（v${preview.version}）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                preview.categories.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            selected = if (item.category in selected) {
                                selected - item.category
                            } else selected + item.category
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = item.category in selected,
                            onCheckedChange = {
                                selected = if (it) selected + item.category
                                else selected - item.category
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colorScheme.onBackground,
                                checkmarkColor = MaterialTheme.colorScheme.background,
                            ),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${item.category.label} · ${item.itemCount}",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(item.detail, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        mode = BackupCore.RestoreMode.Append
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = mode == BackupCore.RestoreMode.Append,
                        onClick = { mode = BackupCore.RestoreMode.Append },
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("追加合并（推荐）",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground)
                        Text(
                            "歌单同名合并曲目、收藏取并集，现有设置不被覆盖，只补缺失项",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        mode = BackupCore.RestoreMode.Replace
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = mode == BackupCore.RestoreMode.Replace,
                        onClick = { mode = BackupCore.RestoreMode.Replace },
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("替换现有",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground)
                        Text(
                            "所选分类完全以备份为准，当前同类数据会被清掉",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = { onConfirm(selected, mode) },
            ) { Text("开始恢复") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
