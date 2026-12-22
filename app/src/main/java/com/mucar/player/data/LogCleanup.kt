package com.mucar.player.data

import java.io.File

/**
 * 调试日志清理纯逻辑（1.4.15，可单测）。
 *
 * 背景：旧版本日志里可能有音源密钥明文，用户停用脚本后要能彻底清掉。
 * 清除范围：debug 目录全部文件 + crash_last.txt + 分享导出时写在
 * cacheDir 的 mumusic-log-*.txt（同样含完整日志）。
 */
object LogCleanup {

    /** 日志文件保留天数：今天+昨天必留，更早的按 mtime 超过此天数删除。 */
    const val KEEP_DAYS = 3

    /**
     * 自动清理判定：今天/昨天的文件无论 mtime 都保留（用户可能还没发），
     * 其余文件 mtime 早于 now - KEEP_DAYS 天才删。
     */
    fun isExpiredLogFile(
        name: String,
        lastModified: Long,
        now: Long,
        todayName: String,
        yesterdayName: String,
    ): Boolean {
        if (name == todayName || name == yesterdayName) return false
        if (name == "$todayName.old" || name == "$yesterdayName.old") return false
        return lastModified < now - KEEP_DAYS * 86_400_000L
    }

    /** 分享导出的日志缓存文件（cacheDir/mumusic-log-<时间>.txt）。 */
    fun isExportedLogFile(name: String): Boolean =
        name.startsWith("mumusic-log-") && name.endsWith(".txt")

    data class Result(val deletedFiles: Int, val deletedBytes: Long, val failedFiles: Int)

    /**
     * 彻底清除：debug 目录下全部文件（含子目录）、崩溃文件、
     * cacheDir 里的导出日志文件。返回删除统计供 UI 反馈。
     */
    fun clearAll(debugDir: File, crashFile: File, cacheDir: File?): Result {
        var files = 0
        var bytes = 0L
        var failed = 0
        fun delete(f: File) {
            if (!f.exists()) return
            if (f.isDirectory) {
                f.listFiles()?.forEach(::delete)
                if (f != debugDir && !f.delete() && f.exists()) failed++
                return
            }
            val len = f.length()
            if (f.delete()) {
                files++
                bytes += len
            } else {
                failed++
            }
        }
        delete(debugDir)
        delete(crashFile)
        cacheDir?.listFiles()?.filter { isExportedLogFile(it.name) }?.forEach(::delete)
        return Result(files, bytes, failed)
    }

    /** 自动清理过期日志文件，返回删除个数。 */
    fun cleanExpired(
        debugDir: File,
        now: Long,
        todayName: String,
        yesterdayName: String,
    ): Int {
        var deleted = 0
        debugDir.listFiles()?.forEach { f ->
            if (f.isFile && isExpiredLogFile(f.name, f.lastModified(), now, todayName, yesterdayName)) {
                if (f.delete()) deleted++
            }
        }
        return deleted
    }
}
