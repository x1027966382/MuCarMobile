package com.mucar.player.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class BassMaxDspTest {

    private fun sineRms(freqHz: Double, amp: Double, seconds: Double = 1.0): Double {
        val sr = 48000
        val frames = (sr * seconds).toInt()
        val buf = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val v = (amp * sin(2 * PI * freqHz * i / sr)).toFloat()
            buf[i * 2] = v; buf[i * 2 + 1] = v
        }
        val dsp = BassMaxDsp().apply { configure(sr, 2) }
        dsp.process(buf, frames)
        // 只测后半段，避开滤波器/包络建立期
        var sum = 0.0; var n = 0
        for (i in frames / 2 until frames) { sum += buf[i * 2].toDouble().let { it * it }; n++ }
        return sqrt(sum / n)
    }

    @Test fun bassIsBoostedHard() {
        // 50Hz 小信号（不限幅）：净提升应 > +8dB（约 2.5 倍）
        val out = sineRms(50.0, 0.05)
        val inputRms = 0.05 / sqrt(2.0)
        assertTrue("50Hz gain ${out / inputRms}x", out / inputRms > 2.5)
    }

    @Test fun midsOnlyPreGainAttenuated() {
        // 1kHz 基本只吃前级 -5dB（约 0.56 倍），不被低频滤波器污染
        val out = sineRms(1000.0, 0.1)
        val ratio = out / (0.1 / sqrt(2.0))
        assertTrue("1kHz ratio $ratio", ratio in 0.45..0.70)
    }

    @Test fun limiterNeverClips() {
        // 满幅 40Hz + 满幅 1kHz 叠加：输出峰值永不越过软削波天花板
        val sr = 48000; val frames = sr
        val buf = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val v = (0.9 * sin(2 * PI * 40.0 * i / sr) +
                0.9 * sin(2 * PI * 1000.0 * i / sr)).toFloat()
            buf[i * 2] = v; buf[i * 2 + 1] = -v
        }
        BassMaxDsp().apply { configure(sr, 2) }.process(buf, frames)
        val peak = buf.maxOf { abs(it) }
        assertTrue("peak $peak", peak <= 0.98f)
        // 同时低频能量确实被抬起来了（RMS 不低于输入的一半，不是靠全压小声防削波）
        var sum = 0.0
        for (i in frames / 2 until frames) sum += buf[i * 2].toDouble().let { it * it }
        assertTrue("rms ${sqrt(sum / (frames / 2))}", sqrt(sum / (frames / 2)) > 0.35)
    }

    @Test fun softClipIdentityBelowThreshold() {
        assertTrue(BassMaxDsp.softClip(0.5) == 0.5)
        assertTrue(BassMaxDsp.softClip(-0.5) == -0.5)
        assertTrue(BassMaxDsp.softClip(10.0) <= 0.98)
        assertTrue(BassMaxDsp.softClip(-10.0) >= -0.98)
    }
}
