package com.mucar.player.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * App-wide debug log collector. No third-party dependency.
 *
 * Goal: on a real device (Xiaomi 15 / HyperOS 4 / Android 17) the user can
 * export the whole playback pipeline without adb.
 * Path: Settings -> Diagnostic log -> Export.
 *
 * Only behaviour and state are recorded (song title, artist, network result,
 * error reason, switch values). No account, password or token. Local only.
 */
/** 诊断日志过滤档位（1.4.12）：日志太长发不完整时只复制相关段落。 */
enum class LogFilter(val label: String) {
    ALL("全部"),
    ONLINE("在线播放"),
    ERROR("错误"),
}

object AppLog {

    const val TAG = "MuCar"

    private const val DIR_NAME = "debug"
    private const val MAX_MEMORY = 1200
    private const val KEEP_DAYS = 3
    private const val MAX_FILE_BYTES = 3L * 1024L * 1024L

    private val memory = ConcurrentLinkedQueue<String>()

    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var enabled = true

    @Volatile
    private var fileErrorLogged = false

    fun setEnabled(value: Boolean) {
        enabled = value
    }

    fun isEnabled(): Boolean = enabled

    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        runCatching { cleanOld(app) }
        i("App", "log collector started")
    }

    fun d(tag: String, msg: String) = write("D", tag, msg)

    fun i(tag: String, msg: String) = write("I", tag, msg)

    fun w(tag: String, msg: String) = write("W", tag, msg)

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        val detail = if (tr == null) msg else msg + " | " + tr.javaClass.simpleName + ": " + tr.message
        write("E", tag, detail)
    }

    private fun write(level: String, tag: String, msg: String) {
        if (!enabled) return
        val line = timeFmt.format(Date()) + " " + level + "/" + tag + ": " + msg
        memory.add(line)
        while (memory.size > MAX_MEMORY) memory.poll()
        runCatching {
            val prio = when (level) {
                "E" -> Log.ERROR
                "W" -> Log.WARN
                "D" -> Log.DEBUG
                else -> Log.INFO
            }
            Log.println(prio, TAG, tag + ": " + msg)
        }
        val ctx = appContext ?: return
        runCatching { append(ctx, line) }.onFailure {
            if (!fileErrorLogged) {
                fileErrorLogged = true
                Log.w(TAG, "log file write failed: " + it.javaClass.simpleName)
            }
        }
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, DIR_NAME)

    private fun today(ctx: Context) = File(dir(ctx), "app-" + dayFmt.format(Date()) + ".log")

    @Synchronized
    private fun append(ctx: Context, line: String) {
        val d = dir(ctx)
        if (!d.exists()) d.mkdirs()
        val f = today(ctx)
        if (f.exists() && f.length() > MAX_FILE_BYTES) {
            f.renameTo(File(d, f.name + ".old"))
        }
        f.appendText(line + "\n")
    }

    fun snapshot(): List<String> = memory.toList()

    private val ONLINE_KEYWORDS = listOf(
        "在线", "JS音源", "JS 音源", "竞速", "脚本请求", "直链",
        "网络搜索", "音源测试", "musicUrl",
    )
    private val ERROR_KEYWORDS = listOf(
        "ERROR", "WARN", "异常", "失败", "超时",
    )

    /**
     * 按档位过滤导出日志（纯函数，可单测）。头部信息行（===/time/device/
     * android/rom/app/memory lines/log dir）始终保留，方便定位版本与设备；
     * 其余行按关键词匹配。ALL 原样返回。
     */
    fun filterExport(text: String, filter: LogFilter): String {
        if (filter == LogFilter.ALL) return text
        val keywords = when (filter) {
            LogFilter.ONLINE -> ONLINE_KEYWORDS
            LogFilter.ERROR -> ERROR_KEYWORDS
            LogFilter.ALL -> emptyList()
        }
        return text.lineSequence().filter { line ->
            line.startsWith("===") ||
                line.startsWith("time:") || line.startsWith("device:") ||
                line.startsWith("android:") || line.startsWith("rom:") ||
                line.startsWith("app:") || line.startsWith("memory lines:") ||
                line.startsWith("log dir:") ||
                (filter == LogFilter.ERROR &&
                    (line.contains(" E/") || line.contains(" W/"))) ||
                keywords.any { line.contains(it) }
        }.joinToString("\n")
    }

    fun exportText(ctx: Context): String {
        val sb = StringBuilder()
        sb.appendLine("=== MuMusic diagnostic log ===")
        sb.appendLine("time: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
        sb.appendLine("device: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
            + " (" + android.os.Build.DEVICE + ")")
        sb.appendLine("android: " + android.os.Build.VERSION.RELEASE + " / SDK " + android.os.Build.VERSION.SDK_INT)
        sb.appendLine("rom: " + romName())
        sb.appendLine("app: " + versionName(ctx))
        sb.appendLine("memory lines: " + memory.size)
        sb.appendLine("log dir: " + dir(ctx).absolutePath)
        sb.appendLine()
        sb.appendLine("=== today ===")
        val t = today(ctx)
        sb.appendLine(if (t.exists()) runCatching { t.readText() }.getOrDefault("read failed") else "no file")
        val y = File(dir(ctx), "app-" + dayFmt.format(Date(System.currentTimeMillis() - 86_400_000L)) + ".log")
        if (y.exists() && y != t) {
            sb.appendLine()
            sb.appendLine("=== yesterday ===")
            sb.appendLine(runCatching { y.readText() }.getOrDefault("read failed"))
        }
        val old = File(dir(ctx), "app-" + dayFmt.format(Date()) + ".log.old")
        if (old.exists()) {
            sb.appendLine()
            sb.appendLine("=== today (rolled, tail) ===")
            sb.appendLine(runCatching { old.readText().takeLast(40_000) }.getOrDefault("read failed"))
        }
        return sb.toString()
    }

    fun logFile(ctx: Context): File? {
        val t = today(ctx)
        return if (t.exists() && t.length() > 0L) t else null
    }

    fun clear(ctx: Context) {
        memory.clear()
        runCatching {
            dir(ctx).listFiles()?.forEach { it.delete() }
        }
        i("App", "log cleared")
    }

    fun copyToClipboard(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("MuMusic log", exportText(ctx).take(200_000)))
        true
    }.getOrDefault(false)

    fun shareIntent(ctx: Context): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "MuMusic diagnostic log")
            putExtra(Intent.EXTRA_TEXT, exportText(ctx).take(200_000))
        }

    private fun cleanOld(ctx: Context) {
        val cutoff = System.currentTimeMillis() - KEEP_DAYS * 86_400_000L
        runCatching {
            dir(ctx).listFiles()?.forEach { f ->
                if (f.lastModified() < cutoff) f.delete()
            }
        }
    }

    private fun romName(): String {
        val b = android.os.Build::class.java
        return listOf("MIUI", "HYPER", "VERSION")
            .mapNotNull { key ->
                runCatching { b.getField(key).get(null)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }
            .joinToString(" ")
    }

    private fun versionName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")
}
