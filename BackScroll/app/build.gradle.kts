plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.backscroll"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.backscroll"
        minSdk = 30
        targetSdk = 35
        versionCode = 4
        versionName = "2.1"
    }

    // 고정 서명키: 새 버전을 기존 앱 위에 덮어 설치할 수 있게 함 (개인용 키)
    signingConfigs {
        getByName("debug") {
            storeFile = file("backscroll.keystore")
            storePassword = "android"
            keyAlias = "backscroll"
            keyPassword = "android"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
