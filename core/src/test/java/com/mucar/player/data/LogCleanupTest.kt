package com.mucar.player.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.4.15 调试日志清除与按天保留。 */
class LogCleanupTest {

    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private val today = "app-20261222.log"
    private val yesterday = "app-20261221.log"

    @Test
    fun todayAndYesterdayNeverExpire() {
        // 即使 mtime 很旧（系统时间被改过），今天/昨天也保留
        assertFalse(LogCleanup.isExpiredLogFile(today, now - 30 * day, now, today, yesterday))
        assertFalse(LogCleanup.isExpiredLogFile(yesterday, now - 30 * day, now, today, yesterday))
        assertFalse(LogCleanup.isExpiredLogFile("$today.old", now - 30 * day, now, today, yesterday))
    }

    @Test
    fun olderThanKeepDaysExpires() {
        assertTrue(LogCleanup.isExpiredLogFile("app-20261218.log", now - 4 * day, now, today, yesterday))
        assertFalse(LogCleanup.isExpiredLogFile("app-20261220.log", now - 2 * day, now, today, yesterday))
        // 恰好 3 天整不删，超过才删
        assertFalse(LogCleanup.isExpiredLogFile("app-20261219.log", now - 3 * day, now, today, yesterday))
        assertTrue(LogCleanup.isExpiredLogFile("app-20261219.log", now - 3 * day - 1, now, today, yesterday))
    }

    @Test
    fun exportedLogFileDetection() {
        assertTrue(LogCleanup.isExportedLogFile("mumusic-log-20261222-124403.txt"))
        assertFalse(LogCleanup.isExportedLogFile("mumusic-log-20261222.txt.bak"))
        assertFalse(LogCleanup.isExportedLogFile("other.txt"))
    }

    @Test
    fun clearAllDeletesDebugCrashAndExportedOnly() {
        val root = Files.createTempDirectory("logcleanup").toFile()
        try {
            val debug = File(root, "debug").apply { mkdirs() }
            File(debug, today).writeText("secret line\n")
            File(debug, "app-20261220.log").writeText("old\n")
            File(debug, "sub").apply { mkdirs() }
            File(debug, "sub/nested.log").writeText("nested\n")
            val crash = File(root, "crash_last.txt").apply { writeText("crash\n") }
            val cache = File(root, "cache").apply { mkdirs() }
            File(cache, "mumusic-log-20261222-124403.txt").writeText("exported secret\n")
            val keep = File(cache, "cover.jpg").apply { writeText("keep") }

            val r = LogCleanup.clearAll(debug, crash, cache)

            assertEquals(5, r.deletedFiles)
            assertEquals(0, r.failedFiles)
            assertTrue(r.deletedBytes > 0)
            assertFalse(File(debug, today).exists())
            assertFalse(crash.exists())
            assertFalse(File(cache, "mumusic-log-20261222-124403.txt").exists())
            assertTrue(keep.exists())
            // debug 目录本身保留，新日志可直接从空开始写
            assertTrue(debug.exists())
            assertEquals(0, debug.listFiles()?.size ?: 0)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun clearAllOnMissingDirsIsNoOp() {
        val root = Files.createTempDirectory("logcleanup-empty").toFile()
        try {
            val r = LogCleanup.clearAll(
                File(root, "debug"), File(root, "crash_last.txt"), File(root, "cache"),
            )
            assertEquals(0, r.deletedFiles)
            assertEquals(0, r.failedFiles)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun cleanExpiredKeepsTodayYesterday() {
        val root = Files.createTempDirectory("logcleanup-expire").toFile()
        try {
            val debug = File(root, "debug").apply { mkdirs() }
            val realNow = System.currentTimeMillis()
            File(debug, today).apply { writeText("t"); setLastModified(realNow - 30 * day) }
            File(debug, yesterday).apply { writeText("y"); setLastModified(realNow - 30 * day) }
            File(debug, "app-20261215.log").apply { writeText("old"); setLastModified(realNow - 7 * day) }
            File(debug, "app-20261221.log.old").apply { writeText("yold"); setLastModified(realNow - 30 * day) }

            val deleted = LogCleanup.cleanExpired(debug, realNow, today, yesterday)

            assertEquals(1, deleted)
            assertTrue(File(debug, today).exists())
            assertTrue(File(debug, yesterday).exists())
            assertTrue(File(debug, "app-20261221.log.old").exists())
            assertFalse(File(debug, "app-20261215.log").exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
