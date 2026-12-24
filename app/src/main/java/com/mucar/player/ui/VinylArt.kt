package com.mucar.player.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mucar.player.data.AlbumArtStore
import com.mucar.player.data.Song

/**
 * 竖屏播放页「黑胶唱片」封面（借鉴 LMplayer 视觉，用 MuCar 自己的 Compose 实现）。
 *
 * - 职权只在显示：深色唱片底盘 + 同心纹路 + 反光，中心圆形放当前专辑封面；
 * - 播放时整张唱片缓慢旋转（33⅓ RPM 约 1.8s/圈，取 6s/圈观感更稳），暂停即停在当前角度；
 * - 封面仍走 [AlbumArtStore]（系统缩略图 → 内嵌 → 在线缓存），不发新网络请求；
 * - 没有封面时中心显示音符占位，和 [AlbumArt] 的行为一致。
 */
@Composable
fun VinylArt(
    song: Song?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    accent: Color = Color.Transparent,
) {
    val context = LocalContext.current
    var bitmap by remember(song?.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(song?.id) {
        bitmap = song?.let { AlbumArtStore.load(context, it) }
    }

    // 播放时匀速旋转；暂停时停在当前角度（不跳回 0），恢复播放接着转。
    val spin = remember { Animatable(0f) }
    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            spin.animateTo(
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 6_000, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            )
        }
    }

    val discColor = Color(0xFF141416)
    val grooveColor = Color(0xFF2C2C30)
    val labelColor = if (accent != Color.Transparent) accent else Color(0xFF3A3A40)

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxSize(0.92f)
                .graphicsLayer { rotationZ = spin.value },
            contentAlignment = Alignment.Center,
        ) {
            // 唱片底盘 + 纹路
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val c = Offset(r, r)
                drawCircle(color = discColor, radius = r, center = c)
                // 外圈pressed亮边
                drawCircle(color = grooveColor, radius = r, center = c, style = Stroke(width = r * 0.02f))
                // 同心纹路：从 52% 到 96% 半径，每 3.5% 一条
                var rr = r * 0.52f
                while (rr < r * 0.96f) {
                    drawCircle(
                        color = grooveColor.copy(alpha = 0.55f),
                        radius = rr,
                        center = c,
                        style = Stroke(width = 1.2.dp.toPx()),
                    )
                    rr += r * 0.035f
                }
                // 反光扇形（两条细线模拟高光）
                drawLine(
                    color = Color.White.copy(alpha = 0.10f),
                    start = Offset(c.x - r * 0.62f, c.y - r * 0.62f),
                    end = Offset(c.x + r * 0.30f, c.y - r * 0.86f),
                    strokeWidth = r * 0.05f,
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.06f),
                    start = Offset(c.x - r * 0.40f, c.y + r * 0.70f),
                    end = Offset(c.x + r * 0.55f, c.y + r * 0.55f),
                    strokeWidth = r * 0.03f,
                )
            }

            // 中心标签（放封面），直径约唱片 46%（按比例适配大小屏）
            Box(
                modifier = Modifier
                    .fillMaxSize(0.46f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(labelColor),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize(0.9f)
                            .clip(CircleShape),
                    )
                    // 中心轴孔
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(discColor),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxSize(0.45f),
                    )
                }
            }
        }
    }
}
