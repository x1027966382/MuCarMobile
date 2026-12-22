package com.mucar.player.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * 崩溃日志捕获：闪退瞬间把完整堆栈写到内部存储，
 * 下次打开 App 可在 设置 → 崩溃日志 里查看/复制，方便远程排障。
 */
object CrashReporter {

    private const val FILE_NAME = "crash_last.txt"

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                File(appContext.filesDir, FILE_NAME).writeText(format(thread, throwable))
            }
            // 把崩溃继续抛给系统，保证系统仍能弹"应用已停止"对话框
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** ApplicationExitInfo reason 纯映射（可单测），区分 native 崩溃/OOM 被杀/ANR。 */
    fun exitReasonName(reason: Int): String = when (reason) {
        0 -> "UNKNOWN"
        1 -> "EXIT_SELF"
        2 -> "SIGNALED"
        3 -> "LOW_MEMORY(被系统杀)"
        4 -> "CRASH(Java)"
        5 -> "CRASH_NATIVE(native闪退)"
        6 -> "ANR"
        7 -> "INITIALIZATION_FAILURE"
        8 -> "PERMISSION_CHANGE"
        9 -> "EXCESSIVE_RESOURCE_USAGE"
        10 -> "USER_REQUESTED"
        11 -> "USER_STOPPED"
        12 -> "DEPENDENCY_DIED"
        13 -> "OTHER"
        else -> "REASON_$reason"
    }

    /**
     * 启动时记录上次进程退出原因（1.4.15）：native 闪退没有 Java 栈、
     * UncaughtExceptionHandler 不触发，诊断日志此前完全看不到崩溃段。
     * ApplicationExitInfo（API 30+）能区分 CRASH_NATIVE / LOW_MEMORY / ANR。
     */
    fun logLastExit(context: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return
            val info = am.getHistoricalProcessExitReasons(context.packageName, 0, 1)
                .firstOrNull() ?: return
            val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date(info.timestamp))
            AppLog.w(
                "崩溃",
                "上次进程退出: ${exitReasonName(info.reason)} status=${info.status} " +
                    "时间=$time 描述=${info.description ?: ""}",
            )
        }
    }

    fun crashFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    fun lastCrash(context: Context): String? {
        val file = crashFile(context)
        return if (file.exists()) file.readText() else null
    }

    fun clear(context: Context) {
        runCatching { File(context.applicationContext.filesDir, FILE_NAME).delete() }
    }

    private fun format(thread: Thread, throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return buildString {
            appendLine("=== MuMusic 崩溃日志 ===")
            appendLine("时间: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
            appendLine("机型: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("系统: Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("线程: ${thread.name}")
            appendLine()
            // 异常信息可能带请求 URL/密钥，落盘前脱敏（1.4.15）
            append(LogRedactor.redact(sw.toString()))
        }
    }
}
