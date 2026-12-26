plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    // AGP 9.0+ 内置 Kotlin 支持，org.jetbrains.kotlin.android 必须移除
    // Compose 编译器插件版本需与 AGP 9.1.1 内置的 Kotlin 2.2.10 对齐
    alias(libs.plugins.kotlin.compose) apply false
}
