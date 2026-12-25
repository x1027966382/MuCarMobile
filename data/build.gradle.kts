plugins {
    id("com.android.library")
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
    implementation("androidx.core:core-ktx:1.15.0")
    api("androidx.media3:media3-common:1.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // MusicFree 插件宿主 QuickJS（版本锁定理由见 app/build.gradle.kts 历史注释：1.0.5 元数据可读）
    implementation("io.github.dokar3:quickjs-kt:1.0.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
