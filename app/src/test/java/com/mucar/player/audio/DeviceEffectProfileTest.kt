package com.mucar.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceEffectProfileTest {

    @Test
    fun classifyDevices() {
        assertEquals(DeviceEffectProfile.Kind.SPEAKER,
            DeviceEffectProfile.classify(2, ""))
        assertEquals(DeviceEffectProfile.Kind.WIRED,
            DeviceEffectProfile.classify(4, ""))
        assertEquals(DeviceEffectProfile.Kind.BLUETOOTH_HEADSET,
            DeviceEffectProfile.classify(8, "AirPods Pro"))
        assertEquals(DeviceEffectProfile.Kind.BLUETOOTH_SPEAKER,
            DeviceEffectProfile.classify(8, "JBL Speaker"))
        assertEquals(DeviceEffectProfile.Kind.CAR,
            DeviceEffectProfile.classify(8, "BYD Car Audio"))
        assertEquals(DeviceEffectProfile.Kind.CAR,
            DeviceEffectProfile.classify(8, "车载蓝牙"))
    }

    @Test
    fun keyStableAndDistinct() {
        val k1 = DeviceEffectProfile.key(8, "AirPods Pro")
        assertEquals(k1, DeviceEffectProfile.key(8, " airpods pro "))
        assertTrue(k1 != DeviceEffectProfile.key(8, "Sony WH-1000XM5"))
        // 扬声器不带名字哈希，档案恒定
        assertEquals("SPEAKER", DeviceEffectProfile.key(2, "whatever"))
        assertTrue(DeviceEffectProfile.label(8, "AirPods Pro").contains("AirPods Pro"))
    }
}
