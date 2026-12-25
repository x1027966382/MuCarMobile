package com.mucar.player.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import org.json.JSONObject

/**
 * 小米澎湃 OS 的「焦点通知 / 超级岛」适配。
 *
 * 事实（来自小米官方《小米超级岛开发指南》）：
 * - 岛通知就是普通通知 + extras 里塞一个 `miui.focus.param` 的 JSON；
 * - 媒体播放类场景，系统会在收到「媒体通知」（带 android.mediaSession / MediaStyle）时自动上岛，
 *   所以关键还是先把媒体通知发出来；
 * - 是否真的能上岛取决于系统白名单与「焦点通知」权限，第三方侧载包大概率拿不到，
 *   这里只做尽力而为：能上就上，不能上不影响通知本身。
 *
 * 查询接口是官方文档给的三个：
 * 1. Settings.System "notification_focus_protocol" → 1/2/3
 * 2. SystemProperties "persist.sys.feature.island" → 是否支持超级岛
 * 3. content://miui.statusbar.notification.public 的 canShowFocus → 是否有焦点通知权限
 */
object XiaomiFocus {

    /** 0=不支持，1=OS1 焦点通知，2=OS2 焦点通知，3=OS3 超级岛 */
    fun protocolVersion(context: Context): Int = runCatching {
        android.provider.Settings.System.getInt(
            context.contentResolver,
            "notification_focus_protocol",
            0,
        )
    }.getOrDefault(0)

    /** 是否支持超级岛（OS3+） */
    fun isIslandSupported(): Boolean = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getDeclaredMethod(
            "getBoolean",
            String::class.java,
            java.lang.Boolean.TYPE,
        )
        method.invoke(null, "persist.sys.feature.island", false) as? Boolean ?: false
    }.getOrDefault(false)

    @Volatile private var permissionCacheAt = 0L
    @Volatile private var permissionCache = false

    /** 本应用是否被系统授予「焦点通知」权限（60s 缓存，通知构建路径可安全调用） */
    fun hasFocusPermission(context: Context): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - permissionCacheAt < 60_000L && permissionCacheAt != 0L) return permissionCache
        val result = queryFocusPermission(context)
        permissionCache = result
        permissionCacheAt = now
        return result
    }

    private fun queryFocusPermission(context: Context): Boolean = runCatching {
        val uri = Uri.parse("content://miui.statusbar.notification.public")
        val extras = Bundle().apply { putString("package", context.packageName) }
        val bundle = context.contentResolver.call(uri, "canShowFocus", null, extras)
        bundle?.getBoolean("canShowFocus", false) ?: false
    }.getOrDefault(false)

    fun isXiaomi(): Boolean =
        Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.equals("Xiaomi", true) ||
            Build.BRAND.equals("Redmi", true) || Build.BRAND.equals("POCO", true)

    /**
     * 媒体通知里附带的岛参数。只放官方文档里明确可选、解析失败的代价最小的字段
     * （ticker / aodTitle / 更新策略），不手写 bigIslandArea 模板，避免 JSON 不合规导致整条通知被系统丢掉。
     */
    fun mediaParamJson(ticker: String, aodTitle: String): String = runCatching {
        JSONObject()
            .put(
                "param_v2",
                JSONObject()
                    .put("ticker", ticker)
                    .put("aodTitle", aodTitle)
                    .put("enableFloat", true)
                    .put("islandFirstFloat", false)
                    .put("updatable", true)
                    .put("timeout", 720),
            )
            .toString()
    }.getOrElse { "" }

    /** 设置页展示的一行状态 */
    fun statusLine(context: Context): String = buildString {
        if (!isXiaomi()) {
            append("非小米设备，超级岛不适用")
            return@buildString
        }
        val proto = protocolVersion(context)
        append("焦点通知协议: ")
        append(
            when (proto) {
                0 -> "不支持"
                1 -> "OS1"
                2 -> "OS2"
                3 -> "OS3(超级岛)"
                else -> "未知($proto)"
            }
        )
        append(" · 超级岛: ")
        append(if (isIslandSupported()) "支持" else "不支持")
        append(" · 焦点通知权限: ")
        append(if (hasFocusPermission(context)) "已开启" else "未开启")
    }
}
