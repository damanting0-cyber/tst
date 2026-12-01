// 테스트 전용: 브롤스타즈 패키지명으로 노란 '플레이' 버튼만 그리는 가짜 앱 (배포하지 않음)
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.supercell.brawlstars"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.supercell.brawlstars"
        minSdk = 30
        targetSdk = 35
    }
    buildTypes { release { signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
