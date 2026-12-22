// Throwaway code for task 0.4. Delete this module once docs/results/camera-test.md is filled in.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.netprotect.cameratest"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "com.netprotect.cameratest"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources { noCompress += "tflite" }
}

dependencies {
    implementation(libs.activity.compose)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.litert)
    implementation(libs.webrtc)
}
