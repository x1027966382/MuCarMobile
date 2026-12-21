package com.mucar.player.ui.hig

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.mucar.player.data.AlbumArtStore
import com.mucar.player.data.Song

/**
 * 根据当前歌曲加载封面并提取主题色。取色结果在切歌时平滑更新（直接替换，
 * 背景层自身用 Crossfade 做过渡）。无封面 / 失败时用暖珊瑚默认色。
 */
@Composable
fun rememberCoverSwatch(song: Song?): CoverPalette.Swatch {
    val context = LocalContext.current
    var swatch by remember { mutableStateOf(CoverPalette.Default) }
    val songId = song?.id
    LaunchedEffect(songId) {
        val bitmap = song?.let { AlbumArtStore.load(context, it) }
        swatch = CoverPalette.extract(bitmap)
    }
    return swatch
}
