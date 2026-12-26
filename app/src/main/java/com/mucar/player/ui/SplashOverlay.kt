package com.mucar.player.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mucar.player.R

/**
 * B 版启动动画（Logo + 应用名），冷启动首帧衔接层。
 *
 * 系统启动屏（values-v31 主题）只负责进程起来前的第一帧：纯黑底 + 白 Logo。
 * 本层与之同底同图，首帧无跳变；动画只做视觉衔接，不阻塞内容：
 * AppRoot 在本层下方同步组合/加载，本层不拦截触摸，播完即移除。
 *
 * 时间线（总计约 700ms）：
 * - 0–300ms   Logo 淡入 + 0.96→1.0 轻微放大（ease-out）
 * - 120–420ms 应用名 + 英文小字上移 12dp 淡入（ease-out）
 * - 420–520ms 静置
 * - 520–700ms 整层淡出，露出已加载的首页
 */
@Composable
internal fun SplashOverlay(onFinished: () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(durationMillis = 700, easing = LinearEasing))
        onFinished()
    }
    val t = progress.value * 700f // 毫秒

    val logoT = easeOut((t / 300f).coerceIn(0f, 1f))
    val textT = easeOut(((t - 120f) / 300f).coerceIn(0f, 1f))
    val fadeOut = 1f - ((t - 520f) / 180f).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(fadeOut)
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                painter = painterResource(R.drawable.ic_splash_logo),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .size(96.dp)
                    .alpha(logoT)
                    .graphicsLayer {
                        val s = 0.96f + 0.04f * logoT
                        scaleX = s
                        scaleY = s
                    },
            )
            Spacer(Modifier.height(20.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .alpha(textT)
                    .offset(y = (12f * (1f - textT)).dp),
            ) {
                Text(
                    text = "MuMusic",
                    color = Color.White,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.5.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "LOCAL MUSIC PLAYER",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 11.sp,
                    letterSpacing = 3.sp,
                )
            }
        }
    }
}

private fun easeOut(x: Float): Float = 1f - (1f - x) * (1f - x) * (1f - x)
