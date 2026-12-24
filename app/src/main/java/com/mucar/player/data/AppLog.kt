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

    private fun write(level: String, tag: String, rawMsg: String) {
        if (!enabled) return
        // 集中脱敏（1.4.15）：密钥/账号密码类不进日志，落盘/内存/logcat 一致
        val msg = LogRedactor.redact(rawMsg)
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
        "在线", "插件", "MusicFree 插件", "竞速", "插件请求", "直链", "JS音源", "脚本请求",
        "网络搜索", "插件测试", "musicUrl",
    )
    private val ERROR_KEYWORDS = listOf(
        "ERROR", "WARN", "异常", "失败", "超时",
    )

    /**
     * 按档位过滤导出日志（纯函数，可单测）。头部信息行（===/time/device/
     * android/rom/app/memory lines/log dir）始终保留，方便定位版本与设备；
     * 其余行按关键词匹配。ALL 原样返回。
     */
    private val HTTP_CODE = Regex("-> HTTP (\\d+)")

    /**
     * 插件请求行是否算错误档噪音（纯函数，1.4.15）：请求行是 W 级别，
     * 错误档此前被它刷满（3721 行里 3486 行）。正常响应（2xx/3xx）
     * 排除；HTTP >=400 或 0（网络失败）保留。在线播放档不受影响。
     */
    fun isScriptRequestNoise(line: String): Boolean {
        if (!line.contains("插件请求") && !line.contains("脚本请求")) return false
        val code = HTTP_CODE.find(line)?.groupValues?.get(1)?.toIntOrNull()
            ?: return false
        return code in 1..399
    }

    fun filterExport(text: String, filter: LogFilter): String {
        if (filter == LogFilter.ALL) return text
        val keywords = when (filter) {
            LogFilter.ONLINE -> ONLINE_KEYWORDS
            LogFilter.ERROR -> ERROR_KEYWORDS
            LogFilter.ALL -> emptyList()
        }
        // 崩溃段（=== last crash === 起）错误/在线档都完整保留：
        // native 闪退只有这一段能定位，过滤掉等于没记录。
        var inCrashSection = false
        return text.lineSequence().filter { line ->
            if (line.startsWith("=== last crash ===")) inCrashSection = true
            else if (inCrashSection && line.startsWith("=== ") &&
                !line.startsWith("=== MuMusic 崩溃日志 ===")
            ) inCrashSection = false
            inCrashSection ||
            (filter != LogFilter.ERROR || !isScriptRequestNoise(line)) &&
            (line.startsWith("===") ||
                line.startsWith("time:") || line.startsWith("device:") ||
                line.startsWith("android:") || line.startsWith("rom:") ||
                line.startsWith("app:") || line.startsWith("memory lines:") ||
                line.startsWith("log dir:") ||
                (filter == LogFilter.ERROR &&
                    (line.contains(" E/") || line.contains(" W/"))) ||
                keywords.any { line.contains(it) })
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
        // Java 未捕获异常落盘的崩溃段（1.4.15 前从未进导出日志，
        // 用户发来的诊断日志里因此看不到崩溃栈）
        CrashReporter.lastCrash(ctx)?.takeIf { it.isNotBlank() }?.let { crash ->
            sb.appendLine()
            sb.appendLine("=== last crash ===")
            sb.appendLine(crash.takeLast(20_000))
        }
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
        // 导出再脱敏一遍：旧版本日志文件/崩溃段里可能已有密钥明文，
        // 分享出去的文本必须干净（1.4.15）
        return LogRedactor.redact(sb.toString())
    }

    fun logFile(ctx: Context): File? {
        val t = today(ctx)
        return if (t.exists() && t.length() > 0L) t else null
    }

    /**
     * 彻底清除全部调试日志（1.4.15）：debug 目录 + 崩溃文件 +
     * 分享导出的 cache 日志文件 + 内存缓冲。旧日志可能含插件密钥
     * 明文，用户停用插件后靠这个清干净。清除后不写任何新行，
     * 新日志从空开始。@Synchronized 与 append 同锁，避免删一半又写入。
     */
    @Synchronized
    fun clearAll(ctx: Context): LogCleanup.Result {
        memory.clear()
        fileErrorLogged = false
        return LogCleanup.clearAll(
            debugDir = dir(ctx),
            crashFile = CrashReporter.crashFile(ctx),
            cacheDir = ctx.cacheDir,
        )
    }

    fun clear(ctx: Context) {
        clearAll(ctx)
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
        // 只留最近几天；今天+昨天必留，避免删掉用户还没发的最新日志
        val now = System.currentTimeMillis()
        runCatching {
            LogCleanup.cleanExpired(
                debugDir = dir(ctx),
                now = now,
                todayName = "app-" + dayFmt.format(Date(now)) + ".log",
                yesterdayName = "app-" + dayFmt.format(Date(now - 86_400_000L)) + ".log",
            )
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
