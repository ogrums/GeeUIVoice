plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "com.geeui.voice"
    compileSdk = 34
    // Face recognition JNI bridge (src/main/cpp) to the bundled NPU runtime.
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "com.geeui.voice"
        minSdk = 29
        targetSdk = 29
        versionCode = 1
        versionName = "0.1"
        // Robot is RK3566 / arm64-v8a. Keep libvosk.so off the other ABIs.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        aidl = true
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    packaging {
        jniLibs {
            // librknnrt.so (rknpu2 1.4.0) is dlopen()ed by path from nativeLibraryDir: keep libs extracted.
            useLegacyPackaging = true
        }
    }
    androidResources {
        // The .rknn models are read whole into memory; no need to compress them in the APK.
        noCompress += "rknn"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(project(":voice-core"))
    implementation(project(":emotion-core"))
    // Vosk (Apache-2.0) for the on-device « Hey Dobby » wake word.
    implementation("com.alphacephei:vosk-android:0.3.75")
}
