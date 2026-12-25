package com.mucar.player.data

import com.mucar.player.data.online.DownloadQueueLogic
import com.mucar.player.data.online.DownloadStatus
import com.mucar.player.data.online.DownloadTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQueueTest {
    private fun task(id: String, s: DownloadStatus, at: Long) =
        DownloadTask(id = id, key = id, title = id, artist = "a",
            quality = "320k", status = s, createdAt = at)

    @Test fun `并发归一到1到5`() {
        assertEquals(1, DownloadQueueLogic.normalizeConcurrency(0))
        assertEquals(2, DownloadQueueLogic.normalizeConcurrency(2))
        assertEquals(5, DownloadQueueLogic.normalizeConcurrency(99))
    }

    @Test fun `调度按入队顺序且不超过并发`() {
        val tasks = listOf(
            task("c", DownloadStatus.Queued, 3),
            task("a", DownloadStatus.Running, 1),
            task("b", DownloadStatus.Queued, 2),
            task("d", DownloadStatus.Paused, 4),
        )
        assertEquals(listOf("b"), DownloadQueueLogic.nextRunnable(tasks, 2))
        assertEquals(listOf("b", "c"), DownloadQueueLogic.nextRunnable(tasks, 3))
        assertEquals(emptyList<String>(), DownloadQueueLogic.nextRunnable(tasks, 1))
    }

    @Test fun `状态迁移合法性`() {
        assertTrue(DownloadQueueLogic.canPause(DownloadStatus.Running))
        assertFalse(DownloadQueueLogic.canPause(DownloadStatus.Done))
        assertTrue(DownloadQueueLogic.canResume(DownloadStatus.Paused))
        assertTrue(DownloadQueueLogic.canRetry(DownloadStatus.Failed))
        assertFalse(DownloadQueueLogic.canRetry(DownloadStatus.Running))
        assertFalse(DownloadQueueLogic.canCancel(DownloadStatus.Done))
    }

    @Test fun `断点续传决策`() {
        val m = DownloadQueueLogic.ResumeMode::class
        assertEquals(DownloadQueueLogic.ResumeMode.Fresh,
            DownloadQueueLogic.resumeMode(0, null, "320k", 200))
        assertEquals(DownloadQueueLogic.ResumeMode.Append,
            DownloadQueueLogic.resumeMode(1000, "320k", "320k", 206))
        assertEquals(DownloadQueueLogic.ResumeMode.Restart,
            DownloadQueueLogic.resumeMode(1000, "320k", "320k", 200))
        assertEquals(DownloadQueueLogic.ResumeMode.Restart,
            DownloadQueueLogic.resumeMode(1000, "128k", "flac", 206))
        @Suppress("UNUSED_EXPRESSION") m
    }

    @Test fun `重启恢复下载中变暂停排队保持`() {
        assertEquals(DownloadStatus.Paused,
            DownloadQueueLogic.restoredStatus(DownloadStatus.Running))
        assertEquals(DownloadStatus.Queued,
            DownloadQueueLogic.restoredStatus(DownloadStatus.Queued))
        assertEquals(DownloadStatus.Failed,
            DownloadQueueLogic.restoredStatus(DownloadStatus.Failed))
    }
}
