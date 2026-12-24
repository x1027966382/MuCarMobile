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
import com.mucar.player.data.Prefs

/**
 * 悬浮歌词双形态（TYPE_APPLICATION_OVERLAY，与 App 同进程）：
 * - 桌面卡：胶囊卡，可拖动（位置持久化）、可锁定位置、可点击穿透，
 *   字号/底色/底色透明度/是否显示歌名可调；
 * - 状态栏条：贴顶单行条，恒点击穿透，距顶偏移/对齐/字号/阴影/底色可调。
 * 设置改动后调 [refresh] 即时重建窗口。
 */
object FloatingLyrics {

    private var added = false
    private var root: View? = null
    private var titleText: TextView? = null
    private var lyricText: TextView? = null
    private var wm: WindowManager? = null
    private var lastTitle: String? = null
    private var lastLyric: String? = null

    fun canShow(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun show(context: Context) {
        if (added || !canShow(context)) return
        build(context)
    }

    /** 设置变更后重建（未显示时无操作）。 */
    fun refresh(context: Context) {
        if (!added) return
        hide(context)
        if (canShow(context)) build(context)
    }

    private fun build(context: Context) {
        runCatching {
            val app = context.applicationContext
            val mode = FloatingLyricLogic.normalizeMode(Prefs.floatingMode)
            if (mode == FloatingLyricLogic.MODE_STATUS_BAR) buildBar(app)
            else buildCard(app)
            added = true
            update(lastTitle, lastLyric)
        }
    }

    private fun buildCard(app: Context) {
        val bg = Prefs.floatingCardBg
        val container = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 20)
            background = GradientDrawable().apply {
                cornerRadius = 44f
                setColor(
                    FloatingLyricLogic.backgroundArgb(bg, Prefs.floatingCardBgAlpha),
                )
            }
        }
        titleText = TextView(app).apply {
            setTextColor(FloatingLyricLogic.subTextArgb(bg))
            textSize = (Prefs.floatingCardFontSp - 4).coerceAtLeast(10).toFloat()
            maxLines = 1
            visibility = View.GONE
        }
        lyricText = TextView(app).apply {
            setTextColor(FloatingLyricLogic.textArgb(bg))
            textSize = Prefs.floatingCardFontSp.toFloat()
            maxLines = 1
            setShadowLayer(4f, 0f, 2f, 0x99000000.toInt())
        }
        container.addView(titleText)
        container.addView(lyricText)

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (Prefs.floatingCardTouchThrough) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        val metrics = app.resources.displayMetrics
        val (cx, cy) = FloatingLyricLogic.clampPosition(
            Prefs.floatingCardX, Prefs.floatingCardY,
            metrics.widthPixels, metrics.heightPixels,
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = cx
            y = cy
        }

        if (!Prefs.floatingCardLocked && !Prefs.floatingCardTouchThrough) {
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
                        val (nx, ny) = FloatingLyricLogic.clampPosition(
                            origX + (ev.rawX - downX).toInt(),
                            origY + (ev.rawY - downY).toInt(),
                            metrics.widthPixels, metrics.heightPixels,
                        )
                        params.x = nx
                        params.y = ny
                        runCatching { wm?.updateViewLayout(v, params) }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        // 拖完落盘，下次打开还在原位置
                        Prefs.floatingCardX = params.x
                        Prefs.floatingCardY = params.y
                        true
                    }
                    else -> false
                }
            }
        }

        wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm?.addView(container, params)
        root = container
    }

    private fun buildBar(app: Context) {
        val bg = Prefs.floatingBarBg
        val density = app.resources.displayMetrics.density
        val container = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = when (Prefs.floatingBarAlign) {
                FloatingLyricLogic.ALIGN_LEFT -> Gravity.START or Gravity.CENTER_VERTICAL
                FloatingLyricLogic.ALIGN_RIGHT -> Gravity.END or Gravity.CENTER_VERTICAL
                else -> Gravity.CENTER
            }
            setPadding(
                (16 * density).toInt(), (4 * density).toInt(),
                (16 * density).toInt(), (4 * density).toInt(),
            )
            setBackgroundColor(
                FloatingLyricLogic.backgroundArgb(bg, Prefs.floatingBarBgAlpha),
            )
        }
        titleText = null
        lyricText = TextView(app).apply {
            setTextColor(FloatingLyricLogic.textArgb(bg))
            textSize = Prefs.floatingBarFontSp.toFloat()
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (Prefs.floatingBarShadow) {
                setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
            }
        }
        container.addView(lyricText)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = (Prefs.floatingBarTopDp * density).toInt()
        }
        wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm?.addView(container, params)
        root = container
    }

    fun update(title: String?, lyric: String?) {
        lastTitle = title
        lastLyric = lyric
        if (!added) return
        runCatching {
            val isBar = FloatingLyricLogic.normalizeMode(Prefs.floatingMode) ==
                FloatingLyricLogic.MODE_STATUS_BAR
            lyricText?.text = when {
                !lyric.isNullOrBlank() -> lyric
                isBar && !title.isNullOrBlank() -> title
                else -> "♪"
            }
            titleText?.apply {
                if (title.isNullOrBlank() || !Prefs.floatingShowTitle) {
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
        titleText = null
        lyricText = null
        added = false
    }
}
