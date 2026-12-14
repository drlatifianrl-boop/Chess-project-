plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.chessbubble"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.chessbubble"
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // Needed so the bundled Stockfish binary (libstockfish.so) is extracted to
    // disk and can be executed.
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}
