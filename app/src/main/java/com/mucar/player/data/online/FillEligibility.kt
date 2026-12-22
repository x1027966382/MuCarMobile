package com.mucar.player.data.online

/**
 * 歌词/封面补全的脚本资格判定（纯函数，1.4.15）。
 *
 * 日志证据：补全对每个启用脚本无条件调 lyric(local)，没声明 lyric
 * action 或没声明 local 源的脚本全部抛「不支持」，一轮刷 22 次异常。
 * 官方 LX 协议（lx-music-mobile/desktop）：lyric/pic 只对 local 伪源
 * 可用，musicUrl 才按平台源分。规则：脚本必须同时声明 local 源与
 * 对应 action 才调用；同脚本同 action 本次运行失败过的不再重试
 * （由调用方维护失败集合传入）。
 */
object FillEligibility {

    fun eligible(
        sources: List<String>,
        actions: List<String>,
        action: String,
        alreadyFailed: Boolean = false,
    ): Boolean =
        !alreadyFailed && action in actions && "local" in sources
}
