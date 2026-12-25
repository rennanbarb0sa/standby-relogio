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
        versionName = "4.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "4")
    }

    // Chave do Tempus: só existe na compilação do GitHub (descriptografada com o segredo
    // TEMPUS_SIGNING_PASSWORD). Sem ela, a compilação local usa a chave de depuração do PC.
    val tempusKeystore = System.getenv("TEMPUS_KEYSTORE")
    signingConfigs {
        if (tempusKeystore != null) {
            create("tempus") {
                storeFile = file(tempusKeystore)
                storePassword = System.getenv("TEMPUS_SIGNING_PASSWORD")
                keyAlias = "tempus"
                keyPassword = System.getenv("TEMPUS_SIGNING_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (tempusKeystore != null) signingConfig = signingConfigs.getByName("tempus")
        }
        getByName("release") {
            isMinifyEnabled = false
            if (tempusKeystore != null) signingConfig = signingConfigs.getByName("tempus")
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
}
