package com.mucar.player.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import com.mucar.player.data.FrameRatePolicy

/**
 * 把 [FrameRatePolicy] 的目标刷新率投给窗口。
 *
 * 用 Window.attributes.preferredRefreshRate 做投票（不强制改显示模式，
 * HyperOS 的 LTPO 调度仍有最终决定权）；目标没变就不重复设置，避免无谓 relayout。
 */
internal fun Context.applyRefreshRateVote(highRefresh: Boolean) {
    val activity = findActivity() ?: return
    val window = activity.window ?: return
    val rates = runCatching {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION") window.windowManager.defaultDisplay
        }
        display?.supportedModes?.map { it.refreshRate } ?: emptyList()
    }.getOrDefault(emptyList())
    val target = FrameRatePolicy.targetHz(rates, highRefresh) ?: return
    val attrs = window.attributes
    if (kotlin.math.abs(attrs.preferredRefreshRate - target) < 0.5f) return
    attrs.preferredRefreshRate = target
    window.attributes = attrs
}

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return ctx as? Activity
}
