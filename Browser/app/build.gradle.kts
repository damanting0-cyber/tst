plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.daman.coverbrowser"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daman.coverbrowser"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // 개인용 고정 서명 키 — 빌드마다 같은 키라서 업데이트 설치(덮어쓰기)가 됨
    signingConfigs {
        create("fixed") {
            storeFile = file("coverbrowser.jks")
            storePassword = "coverbrowser"
            keyAlias = "coverbrowser"
            keyPassword = "coverbrowser"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
