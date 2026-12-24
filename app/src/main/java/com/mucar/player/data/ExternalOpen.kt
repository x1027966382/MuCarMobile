package com.mucar.player.data

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 外部打开音频（VIEW intent）通道：MainActivity 收到 intent 后放这里，
 * AppRoot 监听并交给 ViewModel 播放，播完清掉防重播。
 */
object ExternalOpenBus {
    data class Request(val uri: Uri, val mimeType: String?)

    private val _pending = MutableStateFlow<Request?>(null)
    val pending: StateFlow<Request?> = _pending.asStateFlow()

    fun offer(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        _pending.value = Request(uri, intent.type)
    }

    fun consume(): Request? {
        val r = _pending.value
        _pending.value = null
        return r
    }
}
