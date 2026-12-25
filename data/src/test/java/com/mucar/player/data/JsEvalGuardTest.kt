package com.mucar.player.data

import com.mucar.player.data.online.AbandonableEval
import com.mucar.player.data.online.JsInstanceGate
import com.mucar.player.data.online.SerialPriorityQueue
import com.mucar.player.data.online.retryGateBusy
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/** 1.4.15 闪退修复：延迟 close + JS 实例并发上限 + 崩溃段过滤。 */
class JsEvalGuardTest {

    @Test
    fun timeoutAbandonsWaitButCleanupWaitsForBlock() = runBlocking {
        val cleaned = AtomicBoolean(false)
        val outcome = AbandonableEval.run(timeoutMs = 100, cleanup = { cleaned.set(true) }) {
            delay(600) // 模拟同步 HTTP 阻塞中的 native evaluate
            "late"
        }
        assertTrue(outcome is AbandonableEval.Outcome.TimedOut)
        // 超时返回时绝不能已 close（旧实现 finally 立即 close 的竞态）
        assertFalse(cleaned.get())
        delay(800)
        assertTrue(cleaned.get())
    }

    @Test
    fun completedReturnsValueAndCleansUp() = runBlocking {
        val cleaned = AtomicBoolean(false)
        val outcome = AbandonableEval.run(timeoutMs = 2_000, cleanup = { cleaned.set(true) }) { "ok" }
        assertEquals("ok", (outcome as AbandonableEval.Outcome.Completed).value)
        delay(100)
        assertTrue(cleaned.get())
    }

    @Test
    fun failedPropagatesAndCleansUp() = runBlocking {
        val cleaned = AtomicBoolean(false)
        val outcome = AbandonableEval.run<String>(timeoutMs = 2_000, cleanup = { cleaned.set(true) }) {
            throw IllegalStateException("boom")
        }
        assertTrue(outcome is AbandonableEval.Outcome.Failed)
        delay(100)
        assertTrue(cleaned.get())
    }

    @Test
    fun callerCancellationDoesNotCleanupEarly() = runBlocking {
        val cleaned = AtomicBoolean(false)
        val job = launch {
            runCatching {
                AbandonableEval.run(timeoutMs = 5_000, cleanup = { cleaned.set(true) }) {
                    delay(600)
                    "late"
                }
            }
        }
        delay(100)
        job.cancel() // 模拟竞速硬超时取消 attempt
        job.join()
        assertFalse(cleaned.get())
        delay(800)
        assertTrue(cleaned.get())
    }

    @Test
    fun forceReleaseAfterGraceWhenBlockStuck() = runBlocking {
        val forced = AtomicBoolean(false)
        val cleaned = AtomicBoolean(false)
        val outcome = AbandonableEval.run(
            timeoutMs = 100,
            cleanup = { cleaned.set(true) },
            forceRelease = { forced.set(true) },
            forceAfterMs = 200,
        ) {
            delay(2_000) // 卡死实例：永不 resolve 的 Promise
            "late"
        }
        assertTrue(outcome is AbandonableEval.Outcome.TimedOut)
        assertFalse(forced.get())
        delay(500)
        // 宽限后回收名额，但 cleanup（close）仍等 block 真结束
        assertTrue(forced.get())
        assertFalse(cleaned.get())
    }

    @Test
    fun forceReleaseSkippedWhenBlockEndsInGrace() = runBlocking {
        val forced = AtomicBoolean(false)
        AbandonableEval.run(
            timeoutMs = 100,
            cleanup = {},
            forceRelease = { forced.set(true) },
            forceAfterMs = 600,
        ) {
            delay(300)
            "late"
        }
        delay(900)
        assertFalse(forced.get())
    }

    @Test
    fun gateCapsConcurrencyAndFastFails() = runBlocking {
        val gate = JsInstanceGate(2)
        assertTrue(gate.acquire(100))
        assertTrue(gate.acquire(100))
        assertEquals(0, gate.available)
        assertFalse(gate.acquire(150)) // 超限排队超时快速失败
        gate.release()
        assertTrue(gate.acquire(100))
    }

    @Test
    fun crashSectionKeptInErrorAndOnlineFilters() {
        val log = listOf(
            "=== MuMusic diagnostic log ===",
            "app: 1.4.15",
            "=== last crash ===",
            "=== MuMusic 崩溃日志 ===",
            "时间: 2026-12-22 13:32:00",
            "java.lang.OutOfMemoryError: boom",
            "\tat com.mucar.player.Foo.bar(Foo.kt:1)",
            "=== today ===",
            "13:32:01.000 I/歌词: 内嵌歌词加载完成",
        ).joinToString("\n")
        val err = AppLog.filterExport(log, LogFilter.ERROR)
        assertTrue(err.contains("OutOfMemoryError"))
        assertTrue(err.contains("Foo.bar"))
        assertFalse(err.contains("内嵌歌词"))
        val online = AppLog.filterExport(log, LogFilter.ONLINE)
        assertTrue(online.contains("OutOfMemoryError"))
    }

    @Test
    fun exitReasonNamesDistinguishNativeAndOom() {
        assertTrue(CrashReporter.exitReasonName(5).contains("NATIVE"))
        assertTrue(CrashReporter.exitReasonName(3).contains("LOW_MEMORY"))
        assertTrue(CrashReporter.exitReasonName(6).contains("ANR"))
        assertEquals("REASON_99", CrashReporter.exitReasonName(99))
    }

    @Test
    fun gateReservesPrioritySlotsFromBackground() = runBlocking {
        val gate = JsInstanceGate(6, reservedForPriority = 4)
        // 后台最多占 2 个，第三个后台快速失败，优先通道仍可进 4 个
        assertTrue(gate.acquire(100))
        assertTrue(gate.acquire(100))
        assertFalse(gate.acquire(150))
        repeat(4) { assertTrue(gate.acquire(100, priority = true)) }
        assertEquals(0, gate.available)
        // 释放一个优先名额后，后台仍不能侵占预留，优先可再进
        gate.release(priority = true)
        assertFalse(gate.acquire(150))
        assertTrue(gate.acquire(100, priority = true))
    }

    @Test
    fun gatePriorityWaiterJumpsBackgroundQueue() = runBlocking {
        val gate = JsInstanceGate(1)
        assertTrue(gate.acquire(100))
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        val bg = launch {
            if (gate.acquire(3_000)) { order += "bg"; gate.release() }
        }
        delay(100)
        val pri = launch {
            if (gate.acquire(3_000, priority = true)) {
                order += "pri"; gate.release(priority = true)
            }
        }
        delay(100)
        gate.release()
        bg.join(); pri.join()
        assertEquals(listOf("pri", "bg"), order.toList())
    }

    @Test
    fun retryGateBusyOnlyRetriesBusy() = runBlocking {
        // 繁忙两轮后成功：重试到拿到结果
        var calls = 0
        val ok = retryGateBusy(3, 1L, isBusy = { it == "JS 引擎繁忙" }) {
            calls++
            if (calls < 3) "JS 引擎繁忙" else "ok"
        }
        assertEquals("ok", ok)
        assertEquals(3, calls)
        // 一直繁忙：到上限返回繁忙，不无限重试
        calls = 0
        val busy = retryGateBusy(3, 1L, isBusy = { it == "JS 引擎繁忙" }) {
            calls++; "JS 引擎繁忙"
        }
        assertEquals("JS 引擎繁忙", busy)
        assertEquals(3, calls)
        // 插件真失败不重试
        calls = 0
        val failed = retryGateBusy(3, 1L, isBusy = { it == "JS 引擎繁忙" }) {
            calls++; "插件异常"
        }
        assertEquals("插件异常", failed)
        assertEquals(1, calls)
    }

    @Test
    fun serialQueuePriorityJumpsBackground() = runBlocking {
        val q = SerialPriorityQueue()
        assertTrue(q.acquire(priority = false, timeoutMs = 1_000))
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        val bg = async {
            if (q.acquire(priority = false, timeoutMs = 5_000)) {
                order += "bg"; q.release()
            }
        }
        delay(50)
        val pri = async {
            if (q.acquire(priority = true, timeoutMs = 5_000)) {
                order += "pri"; q.release()
            }
        }
        delay(50)
        q.release()
        bg.await(); pri.await()
        assertEquals(listOf("pri", "bg"), order.toList())
    }

    @Test
    fun serialQueueTimeoutDoesNotExecute() = runBlocking {
        val q = SerialPriorityQueue()
        assertTrue(q.acquire(priority = false, timeoutMs = 1_000))
        assertTrue(!q.acquire(priority = true, timeoutMs = 100))
        q.release()
        // 超时等待者已移除，队列可正常再获取
        assertTrue(q.acquire(priority = false, timeoutMs = 1_000))
        q.release()
    }
}
