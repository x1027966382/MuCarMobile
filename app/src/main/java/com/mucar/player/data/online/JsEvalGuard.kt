package com.mucar.player.data.online

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull

/**
 * JS 实例并发闸门（1.4.15 闪退修复）：全局限制同时存在的 QuickJS 实例数。
 *
 * 背景：竞速硬超时放弃 attempt 后，被放弃的 evaluate 仍在后台跑同步 HTTP
 * （脚本内部重试可达 90s+），实例不能提前 close（与 native 执行并发关闭
 * 是 use-after-free 风险，疑似 1.4.14 native 闪退根因）。放弃等待但实例
 * 继续占用名额，直到真正结束才释放——闸门保证被放弃实例无限堆积时新
 * 调用快速失败/排队，而不是无限新建 native 实例耗尽资源。
 */
class JsInstanceGate(maxInstances: Int) {
    private val semaphore = Semaphore(maxInstances)

    /** 排队等名额，超时返回 false（调用方快速失败）。取消会正常传播。 */
    suspend fun acquire(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) {
            semaphore.acquire()
            true
        } ?: false

    fun release() = semaphore.release()

    val available: Int get() = semaphore.availablePermits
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
        block: suspend () -> T,
    ): Outcome<T> {
        val job = CoroutineScope(Dispatchers.IO + SupervisorJob()).async { block() }
        job.invokeOnCompletion { runCatching { cleanup() } }
        return try {
            val value = withTimeoutOrNull(timeoutMs) { job.await() }
            if (value == null && !job.isCompleted) {
                Outcome.TimedOut
            } else {
                @Suppress("UNCHECKED_CAST")
                Outcome.Completed(value as T)
            }
        } catch (t: CancellationException) {
            // 调用方被取消（竞速硬超时/切歌）：放弃等待，block 与 cleanup
            // 在后台自然收尾，取消继续向上传播。
            throw t
        } catch (t: Throwable) {
            Outcome.Failed(t)
        }
    }
}
