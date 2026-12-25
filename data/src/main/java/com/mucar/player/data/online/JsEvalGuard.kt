package com.mucar.player.data.online

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * JS 实例并发闸门（1.4.15 闪退修复）：全局限制同时存在的 QuickJS 实例数。
 *
 * 背景：竞速硬超时放弃 attempt 后，被放弃的 evaluate 仍在后台跑同步 HTTP
 * （插件内部重试可达 90s+），实例不能提前 close（与 native 执行并发关闭
 * 是 use-after-free 风险，疑似 1.4.14 native 闪退根因）。放弃等待但实例
 * 继续占用名额，直到真正结束才释放——闸门保证被放弃实例无限堆积时新
 * 调用快速失败/排队，而不是无限新建 native 实例耗尽资源。
 */
class JsInstanceGate(
    private val maxInstances: Int,
    /** 为优先通道（当前曲目竞速）预留的名额：后台最多占 max-reserved 个。 */
    private val reservedForPriority: Int = 0,
) {
    private class Waiter(val priority: Boolean) {
        val deferred = CompletableDeferred<Boolean>()
        var granted = false
    }

    private val lock = Any()
    private var active = 0
    private var activeBackground = 0
    private val waiters = ArrayDeque<Waiter>()

    private fun canGrant(priority: Boolean): Boolean {
        if (active >= maxInstances) return false
        // 后台通道不得侵占优先预留名额：当前曲目头部插件永远有位可进，
        // 不会被预热/补全/测试的慢插件占满闸门后排队耗预算。
        if (!priority && activeBackground >= maxInstances - reservedForPriority) return false
        return true
    }

    private fun grantLocked(w: Waiter) {
        w.granted = true
        active++
        if (!w.priority) activeBackground++
        w.deferred.complete(true)
    }

    /** 按优先优先、同级 FIFO 依次放行可放行者（调用方持锁）。 */
    private fun pumpLocked() {
        while (true) {
            val next = waiters.firstOrNull { it.priority && canGrant(true) }
                ?: waiters.firstOrNull { !it.priority && canGrant(false) }
                ?: return
            waiters.remove(next)
            grantLocked(next)
        }
    }

    private fun returnLocked(priority: Boolean) {
        if (active > 0) active--
        if (!priority && activeBackground > 0) activeBackground--
        pumpLocked()
    }

    /**
     * 排队等名额，超时返回 false（调用方快速失败）。取消正常传播。
     * [priority]=true 走当前曲目优先通道：预留名额 + 排队插到后台前面。
     */
    suspend fun acquire(timeoutMs: Long, priority: Boolean = false): Boolean {
        val waiter = Waiter(priority)
        synchronized(lock) {
            // 有优先等待者时后台不得越队直接占位
            val priorityWaiting = waiters.any { it.priority }
            if (canGrant(priority) && (priority || !priorityWaiting)) {
                grantLocked(waiter)
                return true
            }
            waiters.addLast(waiter)
        }
        val got = try {
            withTimeoutOrNull(timeoutMs) { waiter.deferred.await() } ?: false
        } catch (t: CancellationException) {
            synchronized(lock) {
                if (waiter.granted) returnLocked(waiter.priority)
                else waiters.remove(waiter)
            }
            throw t
        }
        if (!got) {
            synchronized(lock) {
                if (waiter.granted) return true // 超时与放行竞态：已拿到就用
                waiters.remove(waiter)
            }
        }
        return got
    }

    /** 归还名额；[priority] 须与 acquire 时一致，后台计数才准确。 */
    fun release(priority: Boolean = false) {
        synchronized(lock) { returnLocked(priority) }
    }

    val available: Int get() = synchronized(lock) {
        (maxInstances - active).coerceAtLeast(0)
    }

    /** 诊断快照：繁忙日志带上占位构成，定位是被放弃实例还是真并发。 */
    fun stats(): String = synchronized(lock) {
        "active=$active/$maxInstances bg=$activeBackground " +
            "waiters=${waiters.size}(pri=${waiters.count { it.priority }})"
    }
}

/**
 * 闸门繁忙重试：只对「JS 引擎繁忙」（没拿到名额、根本没执行）重试，
 * 插件真执行后失败/超时不重试，避免重复跑插件顶层逻辑。
 * 导入校验是用户主动操作，宁可多等几轮也不能整批报繁忙。
 */
suspend fun <T> retryGateBusy(
    maxAttempts: Int,
    delayMs: Long,
    isBusy: (T) -> Boolean,
    block: suspend (attempt: Int) -> T,
): T {
    var attempt = 1
    while (true) {
        val result = block(attempt)
        if (!isBusy(result) || attempt >= maxAttempts) return result
        delay(delayMs * attempt)
        attempt++
    }
}

/**
 * 可放弃等待的 evaluate 执行（1.4.15 闪退修复）。
 *
 * block 在独立作用域后台跑；调用方只等 [timeoutMs]，超时/被取消只放弃
 * 等待，绝不打断 block。[cleanup]（close 引擎、释放闸门名额）挂在
 * invokeOnCompletion 上，只在 block 真正结束后执行——修复旧 callAction
 * 超时后 finally 立即 qjs.close() 与 native evaluate 并发的竞态。
 */
object AbandonableEval {

    sealed interface Outcome<out T> {
        data class Completed<T>(val value: T) : Outcome<T>
        data object TimedOut : Outcome<Nothing>
        data class Failed(val error: Throwable) : Outcome<Nothing>
    }

    suspend fun <T> run(
        timeoutMs: Long,
        cleanup: () -> Unit,
        /**
         * 超时/取消放弃后宽限回收：block 卡死永不结束时调用（只回收
         * 闸门名额，不 close 引擎）。[forceAfterMs] 从放弃时刻起算；
         * block 在宽限内结束则不调用。调用方须保证与 cleanup 里的
         * 名额释放只生效一次。
         */
        forceRelease: (() -> Unit)? = null,
        forceAfterMs: Long = 0L,
        block: suspend () -> T,
    ): Outcome<T> {
        val job = CoroutineScope(Dispatchers.IO + SupervisorJob()).async { block() }
        job.invokeOnCompletion { runCatching { cleanup() } }
        fun scheduleForceRelease() {
            if (forceRelease == null || forceAfterMs <= 0L) return
            CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                delay(forceAfterMs)
                if (!job.isCompleted) runCatching { forceRelease() }
            }
        }
        return try {
            val value = withTimeoutOrNull(timeoutMs) { job.await() }
            if (value == null && !job.isCompleted) {
                scheduleForceRelease()
                Outcome.TimedOut
            } else {
                @Suppress("UNCHECKED_CAST")
                Outcome.Completed(value as T)
            }
        } catch (t: CancellationException) {
            // 调用方被取消（竞速硬超时/切歌）：放弃等待，block 与 cleanup
            // 在后台自然收尾，取消继续向上传播。
            scheduleForceRelease()
            throw t
        } catch (t: Throwable) {
            Outcome.Failed(t)
        }
    }
}

/**
 * 同插件串行优先级队列（常驻实例）：同时只跑一个调用，优先通道
 * （当前曲目）插队后台等待者（补全/预热/目录/测试），同级 FIFO。
 * 排队超时返回 false 且任务不执行——过期任务（旧搜索/已切歌解析）
 * 不积压执行，调用方按「JS 引擎繁忙」处理（不计自动关闭/健康）。
 */
class SerialPriorityQueue {
    private class Waiter(val priority: Boolean) {
        val deferred = CompletableDeferred<Boolean>()
        var granted = false
    }

    private val lock = Any()
    private var running = false
    private val waiters = ArrayDeque<Waiter>()

    suspend fun acquire(priority: Boolean, timeoutMs: Long): Boolean {
        val waiter = Waiter(priority)
        synchronized(lock) {
            val priorityWaiting = waiters.any { it.priority }
            if (!running && (priority || !priorityWaiting)) {
                running = true
                waiter.granted = true
                return true
            }
            waiters.addLast(waiter)
        }
        val got = try {
            withTimeoutOrNull(timeoutMs) { waiter.deferred.await() } ?: false
        } catch (t: CancellationException) {
            synchronized(lock) {
                if (waiter.granted) releaseLocked() else waiters.remove(waiter)
            }
            throw t
        }
        if (!got) {
            synchronized(lock) {
                if (waiter.granted) return true
                waiters.remove(waiter)
            }
        }
        return got
    }

    fun release() {
        synchronized(lock) { releaseLocked() }
    }

    private fun releaseLocked() {
        val next = waiters.firstOrNull { it.priority }
            ?: waiters.firstOrNull()
        if (next == null) {
            running = false
            return
        }
        waiters.remove(next)
        next.granted = true
        running = true
        next.deferred.complete(true)
    }
}
