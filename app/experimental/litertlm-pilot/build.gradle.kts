plugins {
    id("com.android.application") version "8.5.2"
    id("org.jetbrains.kotlin.android") version "2.4.21"
}

android {
    namespace = "com.lola.litertpilot"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.lola.litertpilot"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-experimental"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
