plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.daman.brawlready"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daman.brawlready"
        minSdk = 30          // 접근성 스크린샷(takeScreenshot)이 Android 11부터 지원
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    // 개인용 고정 서명 키 — 빌드마다 같은 키라서 업데이트 설치(덮어쓰기)가 됨
    signingConfigs {
        create("fixed") {
            storeFile = file("brawlready.jks")
            storePassword = "brawlready"
            keyAlias = "brawlready"
            keyPassword = "brawlready"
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

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
}
