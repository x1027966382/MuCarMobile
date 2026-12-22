package com.mucar.player.data.online

/**
 * 脚本初始化等待判定（1.4.12，纯逻辑可单测）。
 *
 * 旧 initialize 必须等 evaluate 全部跑完才返回：脚本发完 inited 后若还有
 * 挂起的异步任务（如初始化时 lx.request 同步阻塞 HTTP，8s 超时×3 次重试），
 * 导入进度就长时间不动。改为收到 inited 立即成功返回，不等 evaluate 收尾。
 */
object InitWait {

    enum class Outcome { READY, FAILED, TIMEOUT, WAITING }

    /**
     * [inited] 是否已收到 inited；[evalDone] evaluate 是否已结束；
     * [timedOut] 是否已到等待上限。inited 优先于一切（哪怕同时超时）。
     */
    fun outcome(inited: Boolean, evalDone: Boolean, timedOut: Boolean): Outcome = when {
        inited -> Outcome.READY
        evalDone -> Outcome.FAILED
        timedOut -> Outcome.TIMEOUT
        else -> Outcome.WAITING
    }
}
