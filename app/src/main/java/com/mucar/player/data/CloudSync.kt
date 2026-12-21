package com.mucar.player.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.mucar.player.data.online.OnlineDownloader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 私人云盘（借鉴弥音「云盘」，但落地为纯本地/外接存储同步，无第三方云、无登录）。
 *
 * 用 SAF 选一个目录（内置私有目录外的共享区 / U 盘 / SD / 已挂载网盘），把：
 * - 下载的歌曲(cacheDir/downloads)
 * - 歌单 + 收藏 + 播放历史 + 设置（用现成 DataMigration 备份）
 * 同步进去，带 .sync_manifest.json 记录已同步项与大小，支持增量（只拷新增/变化）、
 * 断点清单（中断后下次续传）。这是「个人自用的私人云盘」，数据完全自己掌控。
 *
 * 不做：上传到 MuCar 服务器（不存在）、多端实时同步（属多端，已排除）。
 */
object CloudSync {

    private const val TAG = "云盘"
    private const val MANIFEST = ".sync_manifest.json"
    private const val MUSIC_DIR = "music"
    private const val BACKUP_DIR = "backup"

    data class Result(val copied: Int, val skipped: Int, val bytes: Long, val note: String)

    /** 目标目录树 URI（SAF Tree）是否可写探测 */
    fun isTreeUsable(context: Context, treeUri: Uri): Boolean = runCatching {
        takePersistablePermission(context, treeUri)
        val doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        context.contentResolver.openOutputStream(doc, "w")?.close()
        true
    }.getOrDefault(false)

    private fun takePersistablePermission(context: Context, uri: Uri) {
        runCatching {
            val flags = Intent_flags_read_write()
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
    }

    private fun Intent_flags_read_write(): Int =
        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    private fun ensureSubDir(context: Context, treeUri: Uri, name: String): Uri? = runCatching {
        val rootDoc = DocumentsContract.getTreeDocumentId(treeUri)
        // 先尝试找已存在子目录
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDoc)
        val c = context.contentResolver.query(children, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        ), null, null, null)
        c?.use {
            while (it.moveToNext()) {
                val dn = it.getString(1); val mime = it.getString(2)
                if (dn == name && mime == DocumentsContract.Document.MIME_TYPE_DIR)
                    return@runCatching DocumentsContract.buildDocumentUriUsingTree(treeUri, it.getString(0))
            }
        }
        // 不存在则创建
        val created = DocumentsContract.createDocument(
            context.contentResolver,
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDoc),
            DocumentsContract.Document.MIME_TYPE_DIR, name,
        )
        created
    }.getOrNull()

    /** 全量同步：歌曲 + 备份清单写入目录，增量跳过未变化项 */
    fun syncTo(context: Context, treeUri: Uri, onProgress: (String) -> Unit = {}): Result {
        val manifest = loadManifest(context, treeUri)
        var copied = 0; var skipped = 0; var bytes = 0L
        // 1) 歌曲
        val musicDir = ensureSubDir(context, treeUri, MUSIC_DIR)
        if (musicDir != null) {
            val dlDir = File(context.cacheDir, "downloads")
            val files = dlDir.listFiles()?.filter { it.isFile } ?: emptyList()
            val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(musicDir),
            )
            for (f in files) {
                onProgress("歌曲: ${f.name}")
                val key = "music/${f.name}"
                val old = manifest.optJSONObject(key)
                if (old != null && old.optLong("size") == f.length() && old.optLong("mtime") == f.lastModified()) { skipped++; continue }
                val mime = guessMime(f.name)
                val dest = runCatching { DocumentsContract.createDocument(context.contentResolver, childUri, mime, f.name) }.getOrNull()
                    ?: continue
                runCatching {
                    context.contentResolver.openOutputStream(dest)?.use { os -> f.inputStream().use { it.copyTo(os) } }
                }.onSuccess {
                    manifest.put(key, JSONObject().put("size", f.length()).put("mtime", f.lastModified()))
                    copied++; bytes += f.length()
                }
            }
        }
        // 2) 备份（设置 + 歌单 + 收藏）
        onProgress("备份: 设置/歌单/收藏")
        val backupDir = ensureSubDir(context, treeUri, BACKUP_DIR)
        if (backupDir != null) {
            val json = DataMigration.export(context)
            val name = "mucar-backup.json"
            val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(backupDir),
            )
            val dest = runCatching { DocumentsContract.createDocument(context.contentResolver, childUri, "application/json", name) }
                .getOrNull() ?: runCatching {
                val doc = DocumentsContract.buildDocumentUriUsingTree(treeUri,
                    DocumentsContract.getTreeDocumentId(backupDir) + "/" + name)
                doc
            }.getOrNull()
            dest?.let { d ->
                runCatching { context.contentResolver.openOutputStream(d)?.use { it.write(json.toByteArray()) } }
                    .onSuccess { copied++; bytes += json.length.toLong() }
            }
        }
        saveManifest(context, treeUri, manifest)
        return Result(copied, skipped, bytes, "同步完成")
    }

    /** 从云盘目录恢复：读 mucar-backup.json 导入设置/歌单/收藏 */
    fun restoreFrom(context: Context, treeUri: Uri): DataMigration.BackupInfo? = runCatching {
        val backupDir = findDir(context, treeUri, BACKUP_DIR) ?: return null
        val rootDoc = DocumentsContract.getTreeDocumentId(backupDir)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDoc)
        val c = context.contentResolver.query(children, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        ), null, null, null)
        var docId: String? = null
        c?.use {
            while (it.moveToNext()) if (it.getString(1) == "mucar-backup.json") docId = it.getString(0)
        }
        c?.close()
        val id = docId ?: return null
        val u = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
        val json = context.contentResolver.openInputStream(u)?.bufferedReader()?.use { it.readText() } ?: return null
        DataMigration.import(context, json)
    }.getOrNull()

    private fun findDir(context: Context, treeUri: Uri, name: String): Uri? = runCatching {
        val rootDoc = DocumentsContract.getTreeDocumentId(treeUri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDoc)
        val c = context.contentResolver.query(children, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        ), null, null, null)
        var r: Uri? = null
        c?.use {
            while (it.moveToNext()) if (it.getString(1) == name && it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                { r = DocumentsContract.buildDocumentUriUsingTree(treeUri, it.getString(0)); return@use }
        }
        r
    }.getOrNull()

    private fun guessMime(name: String): String = when {
        name.endsWith(".mp3") -> "audio/mpeg"
        name.endsWith(".flac") -> "audio/flac"
        name.endsWith(".m4a") || name.endsWith(".aac") -> "audio/mp4a-latm"
        name.endsWith(".ogg") -> "audio/ogg"
        else -> "application/octet-stream"
    }

    private fun manifestFile(context: Context, treeUri: Uri): File {
        val f = File(context.cacheDir, "cloudsync_" + treeUri.toString().hashCode() + ".json")
        return f
    }

    private fun loadManifest(context: Context, treeUri: Uri): JSONObject = runCatching {
        val f = manifestFile(context, treeUri)
        if (f.exists()) JSONObject(f.readText()) else JSONObject()
    }.getOrDefault(JSONObject())

    private fun saveManifest(context: Context, treeUri: Uri, o: JSONObject) {
        runCatching { manifestFile(context, treeUri).writeText(o.toString()) }
    }
}
