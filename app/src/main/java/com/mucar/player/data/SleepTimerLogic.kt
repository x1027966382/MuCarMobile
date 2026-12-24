package com.mucar.player.data

/**
 * 睡眠定时纯逻辑（无 Android 依赖，可单测）：
 * 到点时是立刻暂停，还是等当前曲放完再停。
 *
 * 等曲终的实现（VM 侧）：到点只挂「待停」标记 +
 * ExoPlayer.setPauseAtEndOfMediaItems(true)，并让混音衔接引擎
 * 在待停期间不启动交叉（否则下一首会先叠进来）；
 * 自动切歌/单曲循环重播/播完时真正暂停并清标记，
 * 用户手动切歌则取消待停（人还醒着，不该被定时偷袭暂停）。
 */
object SleepTimerLogic {

    enum class ExpireAction { PAUSE_NOW, WAIT_TRACK_END }

    /** 定时到点：开着「等当前曲放完」且正在播放才等；已暂停/无曲直接停。 */
    fun onExpire(waitTrackEnd: Boolean, isPlaying: Boolean): ExpireAction =
        if (waitTrackEnd && isPlaying) ExpireAction.WAIT_TRACK_END
        else ExpireAction.PAUSE_NOW

    enum class TransitionAction { PAUSE_AND_CLEAR, CLEAR_ONLY, IGNORE }

    /**
     * 待停期间发生切歌：
     * - 自动切到下一首 / 单曲循环重播（[autoOrRepeat]=true）→ 立刻暂停并清标记；
     * - 手动切歌/拖动跳转 → 只清标记，继续播放；
     * - 不在待停状态 → 不管。
     */
    fun onTransition(pending: Boolean, autoOrRepeat: Boolean): TransitionAction =
        when {
            !pending -> TransitionAction.IGNORE
            autoOrRepeat -> TransitionAction.PAUSE_AND_CLEAR
            else -> TransitionAction.CLEAR_ONLY
        }

    /**
     * 待停期间用户把「等当前曲放完」关掉：等于是改回立刻停，
     * 返回 true 表示应立即暂停。没在待停时改开关只是改偏好。
     */
    fun shouldPauseWhenWaitDisabled(pending: Boolean, newWaitTrackEnd: Boolean): Boolean =
        pending && !newWaitTrackEnd
}
