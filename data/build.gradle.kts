plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.mucar.player.data"
    compileSdk = 37
    compileSdkMinor = 0
    buildToolsVersion = "37.0.0"

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
    }
}

dependencies {
    api(project(":core"))
    api(project(":audio"))
    implementation(libs.androidx.core.ktx)
    api(libs.androidx.media3.common)
    implementation(libs.kotlinx.coroutines.android)
    // MusicFree 插件宿主 QuickJS（版本锁定理由见 app/build.gradle.kts 历史注释：1.0.5 元数据可读）
    implementation(libs.quickjs.kt)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
