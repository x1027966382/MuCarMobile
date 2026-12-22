package com.mucar.player

import android.app.Application
import com.mucar.player.data.AppLog
import com.mucar.player.data.CrashReporter
import com.mucar.player.data.PlaylistStore
import com.mucar.player.data.Prefs
import com.mucar.player.data.AccountStore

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
    }

    companion object {
        @Volatile private var app: Application? = null
        fun ctx(): android.content.Context = app ?: error("MusicApp 未初始化")
    }
}
