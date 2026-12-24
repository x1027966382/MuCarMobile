package com.mucar.player.data

import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * WebDAV 备份导出/导入：PUT 上传备份 JSON、GET 拉回。
 * 密码只进 Authorization 请求头，永不进日志/备份文件；
 * 落盘走 Prefs.webDavBackupPassword（Keystore AES-GCM 加密）。
 * 地址可填目录（自动拼文件名）或完整 .json 文件 URL。
 */
object WebDavBackup {

    data class Config(
        val url: String,
        val user: String,
        val password: String,
        val fileName: String = "mumusic-backup.json",
    )

    /** 目录地址拼文件名；已是 .json 文件地址原样用。非法返回 null。 */
    fun resolveFileUrl(url: String, fileName: String): String? {
        val u = url.trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) return null
        val name = fileName.trim().ifBlank { "mumusic-backup.json" }
            .substringAfterLast('/')
        return when {
            u.endsWith(".json", ignoreCase = true) -> u
            u.endsWith("/") -> u + name
            else -> "$u/$name"
        }
    }

    internal fun basicAuth(user: String, password: String): String =
        "Basic " + Base64.getEncoder()
            .encodeToString("$user:$password".toByteArray(Charsets.UTF_8))

    fun validate(config: Config): String? = when {
        config.url.isBlank() -> "请先填 WebDAV 地址"
        resolveFileUrl(config.url, config.fileName) == null ->
            "WebDAV 地址需以 http:// 或 https:// 开头"
        else -> null
    }

    /** 上传备份 JSON。失败抛带 HTTP 状态的异常（不含密码/鉴权头）。 */
    fun upload(config: Config, json: String) {
        validate(config)?.let { throw IllegalArgumentException(it) }
        val target = resolveFileUrl(config.url, config.fileName)!!
        // 目录不存在时尝试 MKCOL 建一层（部分服务器/客户端不支持则忽略，靠 PUT 报错提示）
        runCatching {
            val dir = target.substringBeforeLast('/')
            val mk = open(dir, config, "MKCOL")
            mk.responseCode
            mk.disconnect()
        }
        val conn = open(target, config, "PUT")
        try {
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.doOutput = true
            val bytes = json.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException(
                    "WebDAV 上传失败 HTTP $code" +
                        if (code == 401 || code == 403) "（检查用户名/密码）"
                        else if (code == 404 || code == 409) "（目录不存在，先在服务器上建好）"
                        else "",
                )
            }
            AppLog.i("备份", "WebDAV 上传成功 ${bytes.size}B")
        } finally {
            conn.disconnect()
        }
    }

    /** 下载备份 JSON 文本。 */
    fun download(config: Config): String {
        validate(config)?.let { throw IllegalArgumentException(it) }
        val target = resolveFileUrl(config.url, config.fileName)!!
        val conn = open(target, config, "GET")
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException(
                    "WebDAV 下载失败 HTTP $code" +
                        if (code == 401 || code == 403) "（检查用户名/密码）"
                        else if (code == 404) "（服务器上还没有备份文件）"
                        else "",
                )
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            if (text.isBlank()) throw IllegalStateException("WebDAV 备份文件为空")
            AppLog.i("备份", "WebDAV 下载成功 ${text.length} 字符")
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, config: Config, method: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.useCaches = false
        if (config.user.isNotBlank() || config.password.isNotEmpty()) {
            conn.setRequestProperty(
                "Authorization", basicAuth(config.user, config.password),
            )
        }
        return conn
    }
}
