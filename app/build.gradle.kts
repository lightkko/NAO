import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 새 저장소로 옮기면서 빌드 번호가 1부터 다시 시작해서, 예전 저장소 마지막 번호(3)만큼 더해 준다.
// 그래야 폰에 깔린 0.1.3 위에 덮어 설치된다.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt() + 3

android {
    namespace = "com.light.nao"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.light.nao"
        minSdk = 31
        targetSdk = 36
        versionCode = buildNumber
        versionName = "0.4.${(System.getenv("GITHUB_RUN_NUMBER") ?: "25").toInt() - 25}"  // 0.4.0 = 25번째 빌드부터
    }

    // 서명 키는 저장소에 암호화된 파일(keystore/nao.jks.enc)로만 있다.
    // GitHub Actions가 비밀 금고(Secrets)의 NAO_SIGNING_PASSWORD로 풀어서 keystore/nao.jks를 만든다.
    val signPass = System.getenv("NAO_SIGNING_PASSWORD")
    val keyFile = rootProject.file("keystore/nao.jks")
    val canSign = signPass != null && keyFile.exists()

    signingConfigs {
        if (canSign) {
            create("nao") {
                storeFile = keyFile
                storePassword = signPass
                keyAlias = "nao"
                keyPassword = signPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (canSign) signingConfig = signingConfigs.getByName("nao")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts.add("**/liblitertlm_jni.so")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.addAll("-Xskip-metadata-version-check")
    }
}

dependencies {
    // 0.4.3: 0.18.1은 글자를 조각으로 보낼 때 한글·숫자가 빠지거나 겹치는 버그가 있음 (0.19.0에서 고쳐짐)
    implementation("com.google.ai.edge.litertlm:litertlm-android:[0.19.0, 0.21.0)")  // 0.19.0 이상 (버그 수정본) 중 가장 새것
    implementation("androidx.webkit:webkit:1.12.1")
    // PDF 글 읽기 (첨부 파일)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}
