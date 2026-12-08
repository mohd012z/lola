plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    // Both Android builds compile the same policy and regression tests.
    sourceSets.getByName("main").java.srcDir("../../core/src/main/kotlin")
    sourceSets.getByName("test").java.srcDir("../../core/src/test/kotlin")
    namespace = "com.lola.aigentic"
    compileSdk = 34
    ndkVersion = "27.0.12077973"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }

    defaultConfig {
        applicationId = "com.lola.aigentic"
        minSdk = 24
        targetSdk = 34
        versionCode = 21
        versionName = "0.3.7-offline-runtime-staging"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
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
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
