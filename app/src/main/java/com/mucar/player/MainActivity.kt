package com.mucar.player

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mucar.player.ui.AppRoot
import com.mucar.player.ui.SplashOverlay
import com.mucar.player.ui.hig.rememberCoverSwatch
import com.mucar.player.ui.theme.MusicTheme

class MainActivity : ComponentActivity() {

    /**
     * 用 Activity 作用域持有同一个 ViewModel：
     * onStart 时才能主动确认播放服务还活着（服务被系统回收后重新拉起会话与通知）。
     */
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 启动屏主题的 windowBackground 带居中 Logo，只服务冷启动第一帧；
        // 进来后换纯黑，避免 Compose 透明区域透出 Logo 残影。
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
        val coldStart = savedInstanceState == null
        com.mucar.player.data.ExternalOpenBus.offer(intent)
        // 通知栏 / 锁屏 / 小米焦点通知都依赖这个权限，启动就问，别等第一次播放
        ensureNotificationPermission()
        setContent {
            val dynamicColor by vm.dynamicColor.collectAsStateWithLifecycle()
            val currentSong by vm.currentSong.collectAsStateWithLifecycle()
            val coverSwatch = rememberCoverSwatch(currentSong)
            // 「封面动态取色」开关关闭时回退到默认暖珊瑚，主题不再随封面变化
            val swatch = if (dynamicColor) coverSwatch else com.mucar.player.ui.hig.CoverPalette.Default
            MusicTheme(themeMode = 2, dynamicColor = dynamicColor, accent = swatch) {
                Box(Modifier.fillMaxSize()) {
                    AppRoot(vm)
                    // B 版启动动画：仅冷启动，内容在本层下方同步加载，不拖慢启动
                    var showSplash by remember { mutableStateOf(coldStart) }
                    if (showSplash) SplashOverlay { showSplash = false }
                }
            }
        }
    }

    /**
     * 通知权限。
     *
     * 之前的写法有个坑：用户第一次点了「不允许」之后，requestPermissions 不会再弹任何窗口，
     * 回调直接返回 false —— 结果就是播放能听、通知栏和锁屏永远是空的，而且自己毫无提示。
     * 这里按三种状态处理：没问过 → 问；问过且还能问 → 再问；彻底拒绝 → 直接跳系统设置页。
     */
    private fun ensureNotificationPermission() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                val canAsk = shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                when {
                    !com.mucar.player.data.Prefs.notifAsked -> {
                        com.mucar.player.data.Prefs.notifAsked = true
                        runCatching {
                            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
                        }
                    }
                    canAsk -> runCatching {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
                    }
                    else -> openNotificationSettings()
                }
                return
            }
        }
        // 权限有，但用户可能在系统里把通知总开关关了
        if (nm?.areNotificationsEnabled() == false) openNotificationSettings()
    }

    override fun onStop() {
        MusicApp.foreground = false
        super.onStop()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        com.mucar.player.data.ExternalOpenBus.offer(intent)
    }

    override fun onStart() {
        super.onStart()
        MusicApp.foreground = true
        // 回到前台：服务被回收过就拉起来，通知栏 / 锁屏 / 车机立刻恢复
        runCatching { vm.onAppForeground() }
    }

    private fun openNotificationSettings() {
        runCatching {
            startActivity(
                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private companion object {
        const val REQ_NOTIFY = 41
    }
}
