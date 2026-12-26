plugins {
    alias(libs.plugins.android.application)
    // AGP 9.0+ 内置 Kotlin，不再需要 org.jetbrains.kotlin.android
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.mucar.player"
    compileSdk = 37
    // API 37 仅以 minor 版本平台发布（android-37.0）；compileSdkMinor 需 AGP 9.1.0+
    compileSdkMinor = 0
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.mucar.player.mobile"
        minSdk = 26
        targetSdk = 37
        versionCode = 71
        versionName = "1.4.46"
    }

    // 固定签名：密钥文件由 CI 从 ci-keystore.p12.b64（加密的 PKCS12，可公开）
    // 解码到仓库根目录，密码只从 Secrets 环境变量读取，不写死在仓库。
    // 没有密钥文件时 release 回退 debug 签名，保证本地能构建（不可覆盖正式版）。
    val ciKeystorePath = System.getenv("CI_KEYSTORE_PATH")
    val ciKeystoreFile = when {
        ciKeystorePath != null && rootProject.file(ciKeystorePath).exists() -> rootProject.file(ciKeystorePath)
        ciKeystorePath != null && file(ciKeystorePath).exists() -> file(ciKeystorePath)
        ciKeystorePath != null -> throw GradleException("CI_KEYSTORE_PATH=$ciKeystorePath not found (checked repo root and app/)")
        rootProject.file("ci-release.keystore").exists() -> rootProject.file("ci-release.keystore")
        else -> file("ci-release.keystore")
    }
    signingConfigs {
        create("ciRelease") {
            storeFile = ciKeystoreFile
            storeType = "PKCS12"
            storePassword = System.getenv("CI_KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("CI_KEY_ALIAS") ?: "mucar"
            keyPassword = System.getenv("CI_KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        release {
            signingConfig = when {
                ciKeystoreFile.exists() -> signingConfigs.getByName("ciRelease")
                System.getenv("CI") == "true" -> throw GradleException("CI signing keystore missing: ${ciKeystoreFile.absolutePath}")
                else -> signingConfigs.getByName("debug")
            }
            // R8 压缩+混淆+资源裁剪：material-icons-extended 未用图标靠这里裁掉，
            // 故不单独换按需图标（65 种 Rounded 图标逐个替换改动面大、收益已被 R8 覆盖）。
            // keep 规则见 proguard-rules.pro（QuickJS JNI / liquid / 枚举）。
            // 真机回归重点：JS 音源解析、在线播放、通知/小部件、液态玻璃。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // AGP 9 内置 Kotlin：jvmTarget 默认跟随 targetCompatibility(17)，无需 kotlinOptions

    buildFeatures {
        compose = true
    }

    // lint 仅为静态检查，不影响 APK 功能。
    // AGP 9 的 lintVitalAnalyzeRelease 会去解析 KMP desktop 变体依赖（*-desktop），
    // 在国内网络下容易因 DNS/仓库波动导致 release 构建失败，故 release 不跑 lint。
    lint {
        checkReleaseBuilds = false
        disable += listOf("NullSafeMutableLiveData")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":audio"))
    implementation(project(":data"))
    implementation(project(":player"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.kotlinx.coroutines.play.services)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)

    // 液态玻璃（真 AGSL 折射/色散/边缘高光），Apache-2.0，AndroidX Compose，AGSL 需 API 33+
    implementation(libs.liquid)

    // Baseline Profile 运行时安装：让 Compose/Media3 等库自带的 baseline profile
    // 在 Android 13 以下也能在安装后生效（冷启动/首屏滚动）。本项目自己的 profile
    // 需真机/模拟器采集生成（baselineprofile 模块），生成前先把运行时就位，
    // 库自带 profile 已能覆盖大部分启动路径。
    implementation(libs.androidx.profileinstaller)


    testImplementation(libs.junit)
    // 插件目录/订阅清单解析是 org.json 纯函数，单测需要真实现（android.jar 是 stub）
    testImplementation(libs.org.json)
}
