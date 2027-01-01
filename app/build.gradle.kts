import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.hassasin.music"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.hassasin.music"
        minSdk = 28
        targetSdk = 35
        // The same number in every version, so any version installs over any other and Settings can go back to an older one.
        // Never raise it: Android would refuse all versions made before. The app itself compares versionName.
        versionCode = 100
        versionName = "0.31.0"
        // -Pemu: a build for the PC emulator only, which cannot run the ARM libraries. Never released.
        ndk { abiFilters += if (project.hasProperty("emu")) setOf("x86_64") else setOf("arm64-v8a", "armeabi-v7a") }
    }

    // Direct USB DAC output: the native engine from Hassasin's Stream 1.6 (raw usbfs, no libusb).
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs { useLegacyPackaging = true; excludes += setOf("lib/armeabi-v7a/libonnxruntime.so", "lib/armeabi-v7a/libonnxruntime4j_jni.so") }
        resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/INDEX.LIST") }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    // Software decoders for formats the phone has none for (ALAC, APE, DSD, WMA...).
    implementation(libs.jellyfin.media3.ffmpeg)
    implementation(libs.okhttp)
    // Runs the network that takes a song apart into voice, drums, bass and the rest (MIT).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    // naux.party in a browser tab inside the app.
    implementation("androidx.browser:browser:1.8.0")
    // 3D tilt layers: the cover's main subject and its printed text, found on the phone (Google Play services
    // downloads the models once; nothing is uploaded).
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-devanagari:16.0.1")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}
