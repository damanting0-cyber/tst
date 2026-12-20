plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.daman.keycursor"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daman.keycursor"
        minSdk = 30
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        ndk { abiFilters += if (project.hasProperty("emu")) listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a") }
    }

    // 개인용 고정 서명 키 — 같은 키라서 새 버전을 덮어 설치할 수 있음
    signingConfigs {
        create("fixed") {
            storeFile = file("keycursor.jks")
            storePassword = "keycursor"
            keyAlias = "keycursor"
            keyPassword = "keycursor"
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
