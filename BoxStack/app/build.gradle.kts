plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.daman.boxstack"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daman.boxstack"
        minSdk = 30
        targetSdk = 35
        versionCode = 3
        versionName = "2.1"
    }

    // 개인용 고정 서명 키 — 같은 키라서 새 빌드를 덮어쓰기 설치 가능
    signingConfigs {
        create("fixed") {
            storeFile = file("boxstack.jks")
            storePassword = "boxstack"
            keyAlias = "boxstack"
            keyPassword = "boxstack"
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
