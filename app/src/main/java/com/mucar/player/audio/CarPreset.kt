package com.mucar.player.audio

/**
 * 车载音效预设。
 *
 * 说明：酷狗的汽车音效是它自家的 DSP 算法，闭源、无法照搬。这里用系统自带的
 * AudioEffect 四件套（Equalizer / BassBoost / Virtualizer / LoudnessEnhancer）
 * 组出同类思路的车厢调音曲线——低频补偿、中频让人声站稳、高频适度抬升对抗路噪。
 *
 * 数值含义：50 为 0dB 基准，0 = -12dB，100 = +12dB；
 * surround 是虚拟环绕强度，loudness 是响度增益（补偿车内小声听不清）。
 */
data class CarPreset(
    val id: String,
    val name: String,
    val desc: String,
    val bass: Int,
    val mid: Int,
    val treble: Int,
    val surround: Int,
    val loudness: Int,
)

object CarPresets {

    const val OFF = "off"
    const val CUSTOM = "custom"

    val builtIn: List<CarPreset> = listOf(
        CarPreset(OFF, "关闭", "旁路全部音效，原声输出", 50, 50, 50, 0, 0),
        CarPreset("car_standard", "自然均衡", "轻低音补偿，久听不累耳", 62, 52, 58, 30, 25),
        CarPreset("car_bass", "重低音炮", "低频下潜更深，节奏更猛", 84, 44, 56, 45, 45),
        CarPreset("car_surround", "环绕声场", "拉开声场，人声居中", 58, 48, 62, 88, 30),
        CarPreset("car_vocal", "人声清晰", "中高频抬升，播客评书更清楚", 44, 68, 72, 12, 18),
        CarPreset("car_edm", "电音现场", "两头抬升，适合电子舞曲", 78, 40, 74, 62, 40),
        CarPreset("car_rock", "现场摇滚", "明亮有力，节奏更带感", 68, 56, 70, 34, 36),
    )

    fun find(id: String): CarPreset? = builtIn.firstOrNull { it.id == id }
}
