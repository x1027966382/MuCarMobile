package com.mucar.player.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mucar.player.data.AlbumArtStore
import com.mucar.player.data.Song

/**
 * 三根跳动的均衡器条。当前歌曲正在播放时动画，暂停时静止在低位。
 */
@Composable
fun EqualizerBars(
    color: Color,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "eq")
    val speeds = listOf(420, 560, 340)
    val bars = speeds.mapIndexed { i, ms ->
        transition.animateFloat(
            initialValue = 0.2f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(ms, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bar$i",
        ).value
    }
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val gap = size.width * 0.22f
        val barW = (size.width - gap * 2) / 3
        bars.forEachIndexed { i, h ->
            val barH = size.height * (if (playing) h else 0.22f)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barW + gap), size.height - barH),
                size = androidx.compose.ui.geometry.Size(barW, barH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2, barW / 2),
            )
        }
    }}

/**
 * 旋转的圆形封面（唱片效果）。播放时匀速旋转，切歌后回到 0 度。
 */
@Composable
fun RotatingAlbumArt(
    song: Song?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var bitmap by remember(song?.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(song?.id) {
        bitmap = song?.let { AlbumArtStore.load(context, it) }
    }

    val rotation = remember { Animatable(0f) }
    LaunchedEffect(song?.id) { rotation.snapTo(0f) }
    LaunchedEffect(isPlaying, song?.id) {
        if (isPlaying) {
            while (true) {
                rotation.animateTo(
                    rotation.value + 360f,
                    animationSpec = tween(24000, easing = LinearEasing),
                )
            }
        }
    }

    val bmp = bitmap
    Box(
        modifier = modifier
            .graphicsLayer { rotationZ = rotation.value }
            .clip(androidx.compose.foundation.shape.CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF2A2440), Color(0xFF171427)),
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxSize(0.35f),
                )
            }
        }
        // 中心孔 + 内圈装饰，营造唱片感
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxSize(0.34f)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color.Black.copy(alpha = 0.32f)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize(0.28f)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color(0xFF14102B).copy(alpha = 0.9f)),
            )
        }
    }
}

/**
 * 播放页背景：LMplayer 浅色磨砂风格。
 * 封面高斯模糊（API 31+）铺满全屏，上面压一层浅灰白渐变保证深色文字可读；
 * API 31 以下退化为「低透明封面 + 浅色渐变」，同样清晰。
 */
