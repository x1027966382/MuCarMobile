package com.mucar.player.audio

/**
 * 一次混音衔接的计时汇总（纯逻辑，可单测）。
 *
 * 以前交接日志是十几条埋点散在各处，真机日志里要人工拼时间线，
 * 还分不清「卡在次级出声 / 曲线停滞 / 主 seek 出声 / 纠偏 / 换手」哪一段。
 * 现在衔接结束（成功或保持次级）时打一行汇总，关键段一目了然。
 */
data class AutoMixTiming(
    /** 是否有智能混音计划；无计划时 [noPlanReason] 说明回退原因 */
    val hasPlan: Boolean = false,
    val noPlanReason: String = "",
    /** 次级是否预加载热启动 */
    val warm: Boolean = false,
    /** 触发 -> 次级出声 */
    val secondaryAudibleMs: Long = -1L,
    /** 交叉曲线实际时长（含停滞重启） */
    val curveMs: Long = -1L,
    /** 曲线阶段主停滞恢复次数 */
    val stallRecoveries: Int = 0,
    /** 交接 seek -> 主出声 */
    val startupMs: Long = -1L,
    /** 纠偏前漂移（次级位置 - 主位置） */
    val driftBeforeMs: Long = 0L,
    /** 是否做了纠偏 seek 及其耗时，-1 = 未纠偏 */
    val correctionMs: Long = -1L,
    /** 换手后最终漂移 */
    val driftAfterMs: Long = 0L,
    /** 换手期间重缓冲恢复次数 */
    val handoverRecoveries: Int = 0,
    /** 触发 -> 交接完成总耗时 */
    val totalMs: Long = -1L,
    /** 结果：完成 / 保持次级 / 失败原因 */
    val outcome: String = "",
) {
    fun summary(): String = buildString {
        append("衔接汇总 结果=").append(outcome.ifBlank { "未知" })
        append(" 计划=").append(if (hasPlan) "有" else "无(${noPlanReason.ifBlank { "未记录" }})")
        append(" 热启动=").append(if (warm) "是" else "否")
        append(" 次级出声=").append(ms(secondaryAudibleMs))
        append(" 曲线=").append(ms(curveMs))
        if (stallRecoveries > 0) append(" 曲线停滞恢复=").append(stallRecoveries).append("次")
        append(" 主出声=").append(ms(startupMs))
        append(" 漂移=").append(driftBeforeMs).append("->").append(driftAfterMs).append("ms")
        append(" 纠偏=").append(if (correctionMs >= 0) "${correctionMs}ms" else "无")
        if (handoverRecoveries > 0) append(" 换手重缓冲=").append(handoverRecoveries).append("次")
        append(" 总=").append(ms(totalMs))
    }

    private fun ms(v: Long): String = if (v >= 0) "${v}ms" else "未达"
}
