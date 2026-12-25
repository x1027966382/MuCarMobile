plugins {
    id("com.android.library")
}

android {
    namespace = "com.mucar.player.core"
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

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
