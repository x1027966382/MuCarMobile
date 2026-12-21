package com.mucar.player.data.online

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.mucar.player.data.LrcLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.coroutineContext

/** 模型由 ML Kit 管理；只下载模型，歌词文本仅在设备内交给 Translator。 */
object OnDeviceTranslation {
    fun language(lines: List<LrcLine>): String? {
        val code = com.mucar.player.data.LyricLanguage.detect(lines.take(40).joinToString("") { it.text })
        return code?.let { com.mucar.player.data.LyricLanguage.mlKitLanguage(it) }
    }

    fun label(language: String): String {
        // language 是 ML Kit 常量，转成检测器的语言码再取中文名
        val code = when (language) {
            TranslateLanguage.JAPANESE -> "ja"
            TranslateLanguage.KOREAN -> "ko"
            TranslateLanguage.ENGLISH -> "en"
            TranslateLanguage.RUSSIAN -> "ru"
            TranslateLanguage.ARABIC -> "ar"
            TranslateLanguage.HINDI -> "hi"
            TranslateLanguage.GREEK -> "el"
            TranslateLanguage.THAI -> "th"
            TranslateLanguage.HEBREW -> "he"
            TranslateLanguage.BENGALI -> "bn"
            else -> "en"
        }
        return com.mucar.player.data.LyricLanguage.label(code)
    }

    suspend fun translate(lines: List<LrcLine>, language: String): List<LrcLine> {
        val translator = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(language)
                .setTargetLanguage(TranslateLanguage.CHINESE)
                .build()
        )
        try {
            // 不设置 requireWifi：用户确认后移动网络也可下载。
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            com.mucar.player.data.AppLog.i("端侧翻译", "$language 模型已就绪，开始翻译 ${lines.count { it.text.isNotBlank() }} 行")
            return lines.map { line ->
                coroutineContext.ensureActive()
                if (line.text.isBlank() || !line.translation.isNullOrBlank()) line
                else line.copy(translation = translator.translate(line.text).await())
            }
        } catch (e: CancellationException) {
            com.mucar.player.data.AppLog.w("端侧翻译", "任务取消(切歌)")
            throw e
        } catch (e: Exception) {
            com.mucar.player.data.AppLog.e("端侧翻译", "失败 lang=$language", e)
            throw e
        } finally {
            translator.close()
        }
    }
}
