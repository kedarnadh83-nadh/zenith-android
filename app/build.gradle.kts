plugins {
    id("com.android.application") version "8.5.2"
    id("org.jetbrains.kotlin.android") version "1.9.24"
}

android {
    namespace = "com.zenith.agent"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.zenith.agent"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Skydive/Joyride live transport and embedded command runtime. Both are
    // integrated behind Android 11-compatible ZENITH adapters.
    implementation("io.github.webrtc-sdk:android:150.7871.10")
    implementation("io.github.dokar3:quickjs-kt-android:1.0.3")
    testImplementation("junit:junit:4.13.2")
}
