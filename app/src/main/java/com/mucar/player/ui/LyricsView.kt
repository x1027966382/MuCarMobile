package com.mucar.player.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.LrcLine
import com.mucar.player.data.Lyrics
import kotlinx.coroutines.isActive
import kotlin.math.abs

/** 歌词可选填色，索引存 Prefs.lyricsColor */
val LyricAccentColors = listOf(
    Color(0xFF9C8CFF), // 紫（默认）
    Color(0xFF4ED8C0), // 青
    Color(0xFFFF7EB6), // 粉
    Color(0xFFFFB86B), // 橙
    Color(0xFF6EC1FF), // 蓝
    Color(0xFF8FE388), // 绿
    Color(0xFFF2F2F7), // 白
)

/**
 * 歌词区。
 *
 * 时间轴：显示时间 = 播放进度 + offsetMs（正数=歌词提前）。
 *
 * 关键修复（1.7.1）：
 * - 行级 LRC 的填色时长以前写死 8 秒，一句只唱 3 秒时填色还在慢慢爬，
 *   视觉上就是「跟不上、然后猛地跳到下一句」。现在用「下一句的时间戳」当本句结束时间，
 *   填色速度和实际演唱长度对齐。
 * - 时钟改成「以播放器进度为锚点 + 帧间最多外推 200ms」：进度每 100ms 来一次，
 *   帧间补齐但绝不长期外推，既平滑又不会越飘越远。
 * - 当前行居中；跨行数 > 6 直接跳，避免长动画追不上。
 */
@Composable
fun LyricsView(
    lyrics: Lyrics?,
    positionMs: Long,
    isPlaying: Boolean,
    colorIndex: Int,
    offsetMs: Long = 0L,
    playbackSpeed: Float = 1f,
    /** 是否在每行原文下方显示译文小字（播放页「译」胶囊 / 设置页开关） */
    showTranslation: Boolean = true,
    onSeek: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val sung = LyricAccentColors[colorIndex.coerceIn(0, LyricAccentColors.lastIndex)]
    // 3.0 流光沉浸深色背景：歌词用浅色文字，未唱行更淡，形成景深
    val onBg = Color(0xFFF2F2F5)
    val dim = Color.White.copy(alpha = 0.55f)

    if (lyrics == null || lyrics.lines.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "暂无歌词\n" +
                    "① 把与歌曲同名的 .lrc 放进同一目录\n" +
                    "② 或在设置里开启'所有文件访问'\n" +
                    "支持逐字歌词(增强版 LRC)",
                style = MaterialTheme.typography.bodySmall,
                color = dim,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    // ---- 平滑时钟：锚点 = 播放器进度，帧间最多外推 200ms ----
    var smoothMs by remember(lyrics) { mutableLongStateOf(positionMs + offsetMs) }
    LaunchedEffect(lyrics, positionMs, isPlaying, offsetMs, playbackSpeed) {
        val base = (positionMs + offsetMs).coerceAtLeast(0L)
        smoothMs = base
        if (!isPlaying) return@LaunchedEffect
        val start = SystemClock.elapsedRealtime()
        while (isActive) {
            withFrameNanos {
                val elapsed = ((SystemClock.elapsedRealtime() - start) * playbackSpeed).toLong()
                smoothMs = base + elapsed.coerceIn(0L, 200L)
            }
        }
    }

    if (!lyrics.synced) {
        LazyColumn(
            modifier = modifier.padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            itemsIndexed(lyrics.lines) { _, line ->
                val trans = if (showTranslation) line.translation?.takeIf { it.isNotBlank() } else null
                Column(
                    horizontalAlignment = Alignment.Start,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                ) {
                    Text(
                        text = line.text,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = onBg,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (trans != null) {
                        Text(
                            text = trans,
                            style = MaterialTheme.typography.bodySmall,
                            color = dim,
                            textAlign = TextAlign.Start,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        return
    }

    val listState = rememberLazyListState()
    val current = lyrics.lines.indexOfLast { it.timeMs <= smoothMs }

    LaunchedEffect(current, lyrics) {
        if (current < 0) return@LaunchedEffect
        val info = listState.layoutInfo
        val viewport = info.viewportSize.height
        if (viewport <= 0) return@LaunchedEffect
        val firstVisible = info.visibleItemsInfo.firstOrNull()?.index ?: 0
        var h = info.visibleItemsInfo.firstOrNull { it.index == current }?.size ?: 0
        if (h == 0 || abs(current - firstVisible) > 6) {
            listState.scrollToItem(current)
            h = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current }?.size ?: 0
        }
        if (h <= 0) return@LaunchedEffect
        // Apple Music 风 v3：当前行停在视口上三分之一，歌词从上方开始读
        listState.animateScrollToItem(current, h / 2 - viewport / 3)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        itemsIndexed(lyrics.lines, key = { i, _ -> i }) { i, line ->
            val isCurrent = i == current
            val nextStart = lyrics.lines.getOrNull(i + 1)?.timeMs
            // Apple Music 风纵深：当前行最亮最大，上下行按距离逐级变淡、缩小、轻微模糊
            val distance = if (current < 0) 3 else abs(i - current).coerceAtMost(4)
            val targetAlpha = when (distance) {
                0 -> 1f
                1 -> 0.62f
                2 -> 0.40f
                3 -> 0.26f
                else -> 0.16f
            }
            val targetScale = when (distance) {
                0 -> 1f
                1 -> 0.96f
                2 -> 0.93f
                else -> 0.90f
            }
            // Modifier.blur 需 API 31+；低版本只靠透明度/缩放营造纵深
            val targetBlur = if (android.os.Build.VERSION.SDK_INT >= 31) {
                when (distance) {
                    0, 1 -> 0f
                    2 -> 1.2f
                    3 -> 2.2f
                    else -> 3f
                }
            } else 0f
            val scale by animateFloatAsState(
                targetValue = targetScale,
                animationSpec = tween(320),
                label = "lyrScale",
            )
            val alpha by animateFloatAsState(
                targetValue = targetAlpha,
                animationSpec = tween(320),
                label = "lyrAlpha",
            )
            val blurDp by animateFloatAsState(
                targetValue = targetBlur,
                animationSpec = tween(320),
                label = "lyrBlur",
            )
            KaraokeLine(
                line = line,
                nextStartMs = nextStart,
                // 非当前行传固定值，避免每帧无谓重组
                nowMs = if (isCurrent) smoothMs else 0L,
                active = isCurrent,
                sung = sung,
                unsung = dim,
                fontSizeSp = if (isCurrent) 28f else 24f,
                showTranslation = showTranslation,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .alpha(alpha)
                    .scale(scale)
                    .blur(blurDp.dp)
                    .clickable { onSeek((line.timeMs - offsetMs).coerceAtLeast(0L)) },
            )
        }
    }
}

@Composable
private fun KaraokeLine(
    line: LrcLine,
    nextStartMs: Long?,
    nowMs: Long,
    active: Boolean,
    sung: Color,
    unsung: Color,
    fontSizeSp: Float,
    showTranslation: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val annotated = remember(line, nextStartMs, nowMs, active, sung, unsung) {
        buildAnnotatedString {
            append(line.text)
            if (!active) return@buildAnnotatedString

            var charIdx = 0
            if (line.words.isNotEmpty()) {
                for (w in line.words) {
                    val dur = (w.endMs - w.startMs).coerceAtLeast(1L)
                    val p = ((nowMs - w.startMs).toFloat() / dur).coerceIn(0f, 1f)
                    val n = w.text.length.coerceAtLeast(1)
                    for (c in 0 until w.text.length) {
                        val cp = (p * n - c).coerceIn(0f, 1f)
                        addStyle(SpanStyle(color = lerp(unsung, sung, cp)), charIdx, charIdx + 1)
                        charIdx++
                    }
                }
            } else {
                // 行级时间轴：本句填色时长 = 到下一句的时间（没有下一句就估 6 秒）
                val start = line.timeMs
                val end = (nextStartMs ?: (start + 6000L))
                    .coerceAtLeast(start + 800L)
                    .coerceAtMost(start + 20_000L)
                val span = (end - start).toFloat()
                val progress = ((nowMs - start).toFloat() / span).coerceIn(0f, 1f)
                val n = line.text.length.coerceAtLeast(1)
                val filledExact = progress * n
                for (c in 0 until line.text.length) {
                    val cp = (filledExact - c).coerceIn(0f, 1f)
                    addStyle(SpanStyle(color = lerp(unsung, sung, cp)), c, c + 1)
                }
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.Start,
        modifier = modifier,
    ) {
        Text(
            text = annotated,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = androidx.compose.ui.unit.TextUnit(
                    fontSizeSp,
                    androidx.compose.ui.unit.TextUnitType.Sp,
                )
            ),
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Start,
            lineHeight = androidx.compose.ui.unit.TextUnit(
                fontSizeSp * 1.45f,
                androidx.compose.ui.unit.TextUnitType.Sp,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        // 译文：原文下方一行小字，跟同一句一起高亮；Booming Music / Halcyon 的双语排法
        val trans = if (showTranslation) line.translation?.takeIf { it.isNotBlank() } else null
        if (trans != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = trans,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = androidx.compose.ui.unit.TextUnit(
                        kotlin.math.max(fontSizeSp * 0.64f, 12f),
                        androidx.compose.ui.unit.TextUnitType.Sp,
                    )
                ),
                color = if (active) unsung.copy(alpha = 0.98f) else unsung,
                textAlign = TextAlign.Start,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 0.dp),
            )
        }
    }
}
