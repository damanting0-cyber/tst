plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.daman.kakaorust"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daman.kakaorust"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // 개인용 고정 서명 키 — 빌드마다 같은 키라서 업데이트 설치(덮어쓰기)가 됨
    signingConfigs {
        create("fixed") {
            storeFile = file("kakaorust.jks")
            storePassword = "kakaorust"
            keyAlias = "kakaorust"
            keyPassword = "kakaorust"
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
