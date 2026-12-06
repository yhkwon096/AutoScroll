plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.autoscroll"
    compileSdk = 34

    // 모든 빌드를 같은 키로 서명해야 기존 앱 위에 업데이트 설치가 됩니다.
    // (app/debug.keystore 파일을 저장소에 올려 두세요)
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storeType = "pkcs12"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    defaultConfig {
        applicationId = "com.example.autoscroll"
        minSdk = 26
        targetSdk = 34
        // GitHub Actions 실행 번호를 버전 코드로 써서 새로 빌드할 때마다 숫자가 커지게 함
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionCode = run
        versionName = "1.0.$run"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
