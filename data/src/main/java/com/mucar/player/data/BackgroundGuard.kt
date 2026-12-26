package com.mucar.player.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * 后台播放保障（小米 15 / HyperOS 重点，其它 ROM 同样适用）。
 *
 * HyperOS 杀后台主要靠三道：电池优化、自启动管理、省电策略（后台运行权限）。
 * App 侧能做的只有检测 + 深链引导用户去系统设置放行，无法替用户开关。
 * 所有跳转都带降级链：专有页面打不开就落到应用详情页，绝不崩。
 */
object BackgroundGuard {

    /** 是否已加入电池优化白名单（不受 Doze/待机限制） */
    fun batteryWhitelisted(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)

    fun statusLine(context: Context): String = buildString {
        append("电池优化白名单: ")
        append(if (batteryWhitelisted(context)) "已加入" else "未加入（后台可能被杀）")
        if (XiaomiFocus.isXiaomi()) append(" · HyperOS 另需自启动与省电策略放行")
    }

    /** 打开电池优化白名单申请页；失败逐级降级。返回是否成功拉起任一页面。 */
    fun openBatteryWhitelist(context: Context): Boolean {
        if (batteryWhitelisted(context)) return openAppDetails(context)
        val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${context.packageName}"))
        return tryStart(context, request) ||
            tryStart(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) ||
            openAppDetails(context)
    }

    /** HyperOS 自启动管理页（小米专有）；非小米或打不开时降级应用详情。 */
    fun openAutoStart(context: Context): Boolean {
        if (XiaomiFocus.isXiaomi()) {
            val intent = Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity",
                )
            )
            if (tryStart(context, intent)) return true
        }
        return openAppDetails(context)
    }

    /** HyperOS 省电策略（后台运行权限）页；打不开降级应用详情。 */
    fun openPowerPolicy(context: Context): Boolean {
        if (XiaomiFocus.isXiaomi()) {
            val intent = Intent().setComponent(
                ComponentName(
                    "com.miui.powerkeeper",
                    "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                )
            ).putExtra("package_name", context.packageName)
                .putExtra("package_label", "MuMusic")
            if (tryStart(context, intent)) return true
        }
        return openAppDetails(context)
    }

    fun openAppDetails(context: Context): Boolean = tryStart(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${context.packageName}")),
    )

    private fun tryStart(context: Context, intent: Intent): Boolean = runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)
}
