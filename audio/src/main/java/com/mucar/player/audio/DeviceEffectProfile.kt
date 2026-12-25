package com.mucar.player.audio

/**
 * 输出设备分类与档案键（纯逻辑）。
 * 键 = 类型 + 设备名哈希，不保存蓝牙 MAC 等敏感标识。
 * 类型数值与 android.media.AudioDeviceInfo.TYPE_* 对齐，避免纯逻辑依赖 Android。
 */
object DeviceEffectProfile {
    // AudioDeviceInfo 类型常量（子集）
    const val TYPE_BUILTIN_SPEAKER = 2
    const val TYPE_WIRED_HEADSET = 3
    const val TYPE_WIRED_HEADPHONES = 4
    const val TYPE_BLUETOOTH_SCO = 7
    const val TYPE_BLUETOOTH_A2DP = 8
    const val TYPE_USB_DEVICE = 11
    const val TYPE_USB_ACCESSORY = 12
    const val TYPE_USB_HEADSET = 22
    const val TYPE_HEARING_AID = 23
    const val TYPE_BLE_HEADSET = 26
    const val TYPE_BLE_SPEAKER = 27
    const val TYPE_BLE_BROADCAST = 30

    enum class Kind(val label: String) {
        SPEAKER("手机扬声器"), WIRED("有线耳机"), USB("USB音频"),
        BLUETOOTH_HEADSET("蓝牙耳机"), BLUETOOTH_SPEAKER("蓝牙音箱"),
        CAR("车机"), OTHER("其他设备"),
    }

    /** 车机启发式：蓝牙设备名含车载关键词时归车机。 */
    private val CAR_HINTS = listOf(
        "car", "auto", "车载", "车机", "byd", "tesla", "bmw", "audi", "mercedes",
        "toyota", "honda", "volkswagen", "ford", "hyundai", "kia", "nissan",
        "xiaomi car", "li auto", "nio", "xpeng", "zeekr", "lynk", "haval",
    )
    private val SPEAKER_HINTS = listOf(
        "speaker", "soundbar", "homepod", "echo", "音箱", "音响",
    )

    fun classify(type: Int, name: String): Kind {
        val n = name.lowercase()
        return when (type) {
            TYPE_BUILTIN_SPEAKER -> Kind.SPEAKER
            TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES -> Kind.WIRED
            TYPE_USB_DEVICE, TYPE_USB_ACCESSORY, TYPE_USB_HEADSET -> Kind.USB
            TYPE_BLUETOOTH_A2DP, TYPE_BLUETOOTH_SCO, TYPE_HEARING_AID,
            TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER, TYPE_BLE_BROADCAST -> when {
                CAR_HINTS.any { n.contains(it) } -> Kind.CAR
                type == TYPE_BLE_SPEAKER || SPEAKER_HINTS.any { n.contains(it) } ->
                    Kind.BLUETOOTH_SPEAKER
                else -> Kind.BLUETOOTH_HEADSET
            }
            else -> Kind.OTHER
        }
    }

    /** 稳定档案键：同设备同名同类型命中同一档案。 */
    fun key(type: Int, name: String): String {
        val kind = classify(type, name)
        val clean = name.trim().lowercase()
        if (kind == Kind.SPEAKER || clean.isBlank()) return kind.name
        var h = 1125899906842597L
        for (c in clean) h = h * 31 + c.code
        return "${kind.name}_${(h and Long.MAX_VALUE).toString(16)}"
    }

    fun label(type: Int, name: String): String {
        val kind = classify(type, name)
        val clean = name.trim()
        return if (clean.isBlank() || kind == Kind.SPEAKER) kind.label
        else "${kind.label} · $clean"
    }
}
