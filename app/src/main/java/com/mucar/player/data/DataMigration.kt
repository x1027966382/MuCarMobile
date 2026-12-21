package com.mucar.player.data

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/**
 * 数据迁移：因为手机版改了 applicationId（com.mucar.player.mobile），
 * 与车机版（com.mucar.player）的 SharedPreferences 数据目录完全隔离，
 * 首次启动是空库。这里提供「设置 + 歌单」的 JSON 备份导出/导入，
 * 让用户可以把车机版数据搬到手机版。
 *
 * 用法：
 * - 车机版：导出备份 -> 得到一个 JSON 文件
 * - 手机版：导入备份 -> 恢复歌单与设置
 *
 * 注意：本地歌曲文件路径不迁移（手机与车机存储不同），导入后需要重新扫描本地库；
 * 歌单里按 songId 记录的曲目，会在重新扫描后按路径重新关联。
 */
object DataMigration {

    private const val VERSION = 1
    private val PREF_NAMES = listOf("mucar", "mucar_playlists", "mucar_artist_album_v1")

    data class BackupInfo(
        val version: Int,
        val prefNames: List<String>,
        val exportedAt: String,
    )

    /** 导出所有相关 SharedPreferences 为 JSON 字符串 */
    fun export(context: Context): String {
        val root = JSONObject()
        root.put("_meta", JSONObject()
            .put("version", VERSION)
            .put("app", "MuCar")
            .put("exportedAt", java.text.SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault(),
            ).format(java.util.Date())))
        val prefs = JSONObject()
        PREF_NAMES.forEach { name ->
            val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val obj = JSONObject()
            sp.all.forEach { (key, value) ->
                when (value) {
                    is String -> obj.put(key, value)
                    is Boolean -> obj.put(key, value)
                    is Int -> obj.put(key, value)
                    is Long -> obj.put(key, value)
                    is Float -> obj.put(key, value)
                    is Set<*> -> obj.put(key, org.json.JSONArray(value.map { it.toString() }))
                }
            }
            prefs.put(name, obj)
        }
        root.put("prefs", prefs)
        return root.toString()
    }

    /** 从 JSON 字符串导入；返回恢复的偏好数量 */
    fun import(context: Context, json: String): BackupInfo? = runCatching {
        val root = JSONObject(json)
        val meta = root.optJSONObject("_meta") ?: return null
        val version = meta.optInt("version", 0)
        if (version > VERSION) return null // 版本高于当前，拒绝
        val prefs = root.optJSONObject("prefs") ?: return null
        var count = 0
        prefs.keys().forEach { name ->
            if (name !in PREF_NAMES) return@forEach
            val obj = prefs.optJSONObject(name) ?: return@forEach
            val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = sp.edit()
            obj.keys().forEach { key ->
                val v = obj.get(key)
                when (v) {
                    is String -> editor.putString(key, v)
                    is Boolean -> editor.putBoolean(key, v)
                    is Int -> editor.putInt(key, v)
                    is Long -> editor.putLong(key, v)
                    is org.json.JSONArray -> {
                        val set = (0 until v.length()).map { v.optString(it) }.toSet()
                        editor.putStringSet(key, set)
                    }
                }
                count++
            }
            editor.apply()
        }
        BackupInfo(version, PREF_NAMES, meta.optString("exportedAt", ""))
    }.getOrNull()

    /** 读取 Uri 指向的备份文件内容 */
    fun readUri(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    }.getOrNull()

    /** 备份文件建议名 */
    fun backupFileName(): String = "mucar-backup-${
        java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
    }.json"
}
