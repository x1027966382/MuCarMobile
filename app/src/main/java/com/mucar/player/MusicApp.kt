package com.mucar.player

import android.app.Application
import com.mucar.player.data.AppLog
import com.mucar.player.data.CrashReporter
import com.mucar.player.data.PlaylistStore
import com.mucar.player.data.Prefs
import com.mucar.player.data.AccountStore
import kotlinx.coroutines.launch

class MusicApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        AppLog.init(this)
        CrashReporter.logLastExit(this)
        app = this
        Prefs.init(this)
        PlaylistStore.init(this)
        AccountStore.init(this)
        // 插件启动自动更新（设置页开关，默认关）：延迟数秒避开启动
        // 扫描/恢复，后台同步订阅源与 srcUrl，防降级不覆盖新版
        if (Prefs.pluginEnabled && Prefs.pluginAutoUpdate) {
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() +
                    kotlinx.coroutines.Dispatchers.IO,
            ).launch {
                kotlinx.coroutines.delay(5_000L)
                runCatching {
                    com.mucar.player.data.online.PluginSync
                        .autoUpdateOnStartup()
                }
            }
        }
    }

    companion object {
        @Volatile private var app: Application? = null

        /** Activity 是否在前台（MainActivity onStart/onStop 维护）：后台降轮询频率省电 */
        @Volatile var foreground: Boolean = false
        fun ctx(): android.content.Context = app ?: error("MusicApp 未初始化")
    }
}
