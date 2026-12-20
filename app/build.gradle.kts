plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.rennan.standby"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.rennan.standby"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "4").toInt()
        versionName = "3.7." + (System.getenv("GITHUB_RUN_NUMBER") ?: "4")
        // só os processadores de celular (deixa o APK menor com o Vosk)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Chave de depuração fixa: assim cada APK novo instala por cima do anterior.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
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
    // Shizuku: permissão do ADB sem root (módulo Otimizar)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Aura: conexão em tempo real com a Gemini Live
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Aura: acordar pelo nome, reconhecimento de voz no próprio celular
    implementation("com.alphacephei:vosk-android:0.3.47")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
}
