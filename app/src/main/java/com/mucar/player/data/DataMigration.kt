package com.mucar.player.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * 数据备份/恢复：分类勾选导出、恢复预览、追加/替换、WebDAV 导出导入。
 * 核心合并逻辑在 [BackupCore]（纯逻辑可单测）；这里只做 SharedPreferences 读写。
 * 备份永不含密钥/密码（见 BackupCore 安全红线）。
 */
object DataMigration {

    data class BackupInfo(
        val version: Int,
        val prefNames: List<String>,
        val exportedAt: String,
    )

    /** 全部 prefs 快照（file -> key/value JSONObject）。 */
    fun snapshot(context: Context): JSONObject {
        val root = JSONObject()
        BackupCore.PREF_FILES.forEach { name ->
            val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val obj = JSONObject()
            sp.all.forEach { (key, value) ->
                when (value) {
                    is String -> obj.put(key, value)
                    is Boolean -> obj.put(key, value)
                    is Int -> obj.put(key, value)
                    is Long -> obj.put(key, value)
                    is Float -> obj.put(key, value.toDouble())
                    is Set<*> -> obj.put(key, JSONArray(value.map { it.toString() }))
                }
            }
            root.put(name, obj)
        }
        return root
    }

    /** 按勾选分类导出备份 JSON。 */
    fun export(
        context: Context,
        selected: Set<BackupCore.Category> = BackupCore.Category.entries.toSet(),
    ): String = BackupCore.buildBackup(
        snapshot(context), selected,
        java.text.SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault(),
        ).format(java.util.Date()),
    )

    /** 恢复预览（不落盘）；格式不对返回 null。 */
    fun preview(json: String): BackupCore.Preview? = BackupCore.preview(json)

    /**
     * 执行恢复。Replace 先删所选分类现有键再写备份值；
     * Append 按 BackupCore 合并规则补缺/合并。成功返回预览信息。
     */
    fun restore(
        context: Context,
        json: String,
        selected: Set<BackupCore.Category>,
        mode: BackupCore.RestoreMode,
    ): BackupCore.Preview? {
        val preview = BackupCore.preview(json) ?: return null
        val current = snapshot(context)
        val merged = BackupCore.merge(current, json, selected, mode) ?: return null
        val managed = BackupCore.managedKeys(current, selected)
        for (file in BackupCore.PREF_FILES) {
            val dst = merged.optJSONObject(file) ?: continue
            val sp = context.getSharedPreferences(file, Context.MODE_PRIVATE)
            val editor = sp.edit()
            if (mode == BackupCore.RestoreMode.Replace) {
                managed[file]?.forEach { editor.remove(it) }
            }
            dst.keys().forEach { key ->
                putValue(editor, key, dst.get(key), sp.all[key])
            }
            editor.apply()
        }
        AppLog.i(
            "备份",
            "恢复完成 mode=$mode categories=${selected.map { it.id }}",
        )
        return preview
    }

    private fun putValue(
        editor: android.content.SharedPreferences.Editor,
        key: String,
        value: Any,
        existing: Any?,
    ) {
        when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is JSONArray -> editor.putStringSet(
                key,
                (0 until value.length()).map { value.optString(it) }.toSet(),
            )
            is Number -> when (existing) {
                is Long -> editor.putLong(key, value.toLong())
                is Float -> editor.putFloat(key, value.toFloat())
                is Int -> editor.putInt(key, value.toInt())
                else -> if (value is Double || value is Float) {
                    editor.putFloat(key, value.toFloat())
                } else if (key.startsWith("lyricOffset")) {
                    editor.putLong(key, value.toLong())
                } else {
                    editor.putInt(key, value.toInt())
                }
            }
        }
    }

    /** 兼容旧入口（云盘同步）：全量导出。 */
    fun exportAll(context: Context): String = export(context)

    /** 兼容旧入口（云盘恢复）：全量替换导入。 */
    fun import(context: Context, json: String): BackupInfo? {
        val preview = restore(
            context, json,
            BackupCore.Category.entries.toSet(),
            BackupCore.RestoreMode.Replace,
        ) ?: return null
        return BackupInfo(
            preview.version, BackupCore.PREF_FILES, preview.exportedAt,
        )
    }

    fun readUri(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()
            ?.use { it.readText() }
    }.getOrNull()

    fun backupFileName(): String = "mumusic-backup-${
        java.text.SimpleDateFormat(
            "yyyyMMdd-HHmmss", java.util.Locale.getDefault(),
        ).format(java.util.Date())
    }.json"
}
