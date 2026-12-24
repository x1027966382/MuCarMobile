plugins {
    id("com.android.application")
    // AGP 9.0+ 内置 Kotlin，不再需要 org.jetbrains.kotlin.android
    id("org.jetbrains.kotlin.plugin.compose")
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
        versionCode = 49
        versionName = "1.4.24"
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
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")

    // 液态玻璃（真 AGSL 折射/色散/边缘高光），Apache-2.0，AndroidX Compose，AGSL 需 API 33+
    implementation("io.github.fletchmckee.liquid:liquid:0.3.1")

    // MusicFree 插件宿主（QuickJS 引擎）。
    // 1.4.10 换 dokar3 quickjs-kt：旧 taoweiji 绑定从不推进 Promise 任务，
    // async 脚本的 musicUrl 必然超时（在线歌曲能搜到播不了）。
    // 版本锁定 1.0.5：其 Kotlin 元数据 2.3，AGP 内置 Kotlin 2.2 可读；
    // 1.0.8+ 元数据 2.4 会编译失败，升级引擎前先升级 Kotlin。
    implementation("io.github.dokar3:quickjs-kt:1.0.5")

    testImplementation("junit:junit:4.13.2")
    // 插件目录/订阅清单解析是 org.json 纯函数，单测需要真实现（android.jar 是 stub）
    testImplementation("org.json:json:20240303")
}
