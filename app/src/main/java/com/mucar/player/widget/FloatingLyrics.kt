package com.mucar.player.widget

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 桌面浮动歌词（参考 MusicFree 的悬浮歌词）：
 * TYPE_APPLICATION_OVERLAY 窗口，半透明胶囊样式，可拖动，
 * 只显示当前一行歌词 + 歌曲名。与 App 同进程，进程被杀窗口自动消失。
 */
object FloatingLyrics {

    private var added = false
    private var root: View? = null
    private var titleText: TextView? = null
    private var lyricText: TextView? = null
    private var wm: WindowManager? = null

    fun canShow(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun show(context: Context) {
        if (added || !canShow(context)) return
        runCatching {
            val app = context.applicationContext
            val container = LinearLayout(app).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(32, 20, 32, 20)
                background = GradientDrawable().apply {
                    cornerRadius = 44f
                    setColor(0xB314102B.toInt())
                }
            }
            titleText = TextView(app).apply {
                setTextColor(0xFF9A96AE.toInt())
                textSize = 11f
                maxLines = 1
                visibility = View.GONE
            }
            lyricText = TextView(app).apply {
                setTextColor(0xFFEDEAF6.toInt())
                textSize = 15f
                maxLines = 1
                setShadowLayer(4f, 0f, 2f, 0x99000000.toInt())
            }
            container.addView(titleText)
            container.addView(lyricText)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 48
                y = 240
            }

            var downX = 0f
            var downY = 0f
            var origX = 0
            var origY = 0
            container.setOnTouchListener { v, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX; downY = ev.rawY
                        origX = params.x; origY = params.y
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = origX + (ev.rawX - downX).toInt()
                        params.y = origY + (ev.rawY - downY).toInt()
                        runCatching { wm?.updateViewLayout(v, params) }
                        true
                    }
                    else -> false
                }
            }

            wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm?.addView(container, params)
            root = container
            added = true
        }
    }

    fun update(title: String?, lyric: String?) {
        if (!added) return
        runCatching {
            lyricText?.text = lyric?.takeIf { it.isNotBlank() } ?: "♪"
            titleText?.apply {
                if (title.isNullOrBlank()) {
                    visibility = View.GONE
                } else {
                    visibility = View.VISIBLE
                    text = title
                }
            }
        }
    }

    fun hide(context: Context) {
        if (!added) return
        runCatching { wm?.removeView(root) }
        root = null
        added = false
    }
}
