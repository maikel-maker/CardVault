plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "be.maikel.cardvault"
    compileSdk = 34

    defaultConfig {
        applicationId = "be.maikel.cardvault"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("fixed") {
            storeFile = file("cardvault.jks")
            storePassword = "cardvault-2026"
            keyAlias = "cardvault"
            keyPassword = "cardvault-2026"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("fixed") }
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("fixed") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Lecture du texte des cartes directement sur le téléphone (gratuit, hors ligne)
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
