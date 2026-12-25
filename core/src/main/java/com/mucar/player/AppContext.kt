package com.mucar.player

import android.content.Context
import android.content.Intent

/**
 * :core 持有的应用级上下文与主 Activity 入口（拆模块后 data/player
 * 不能反向引用 :app 的 MusicApp/MainActivity，统一走这里）。
 * MusicApp.onCreate 注入，进程内单例。
 */
object AppContext {
    @Volatile private var app: Context? = null

    fun init(context: Context) {
        app = context.applicationContext
    }

    fun ctx(): Context = app ?: error("AppContext 未初始化")

    /** 主 Activity Intent（按类名，避免 :player 依赖 :app 的 MainActivity 类）。 */
    fun mainActivityIntent(context: Context): Intent =
        Intent().setClassName(context.packageName, "com.mucar.player.MainActivity")
}
