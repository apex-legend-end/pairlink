plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.pairlink.android"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.pairlink.android"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    // Keeps the phone-to-Mac connection (a WebSocket) open and reconnects when it drops.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
