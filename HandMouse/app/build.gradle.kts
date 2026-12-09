plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.handmouse"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.handmouse"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "4.3"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // 고정 서명키: 새 버전을 기존 앱 위에 덮어 설치할 수 있게 함 (개인용 디버그 키)
    signingConfigs {
        getByName("debug") {
            storeFile = file("handmouse-debug.keystore")
            storePassword = "android"
            keyAlias = "handmouse"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
        }
    }
    // MediaPipe 모델은 압축하지 않아야 바로 읽힘
    androidResources {
        noCompress += "task"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
}
