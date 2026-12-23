plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.netprotect.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "com.netprotect.app"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Where debug builds find the emulators. For a real phone on USB, build with
        // -PemulatorHost=127.0.0.1 and run `adb reverse` for each port.
        // -PrelayOnly=true forces live video through the relay, to test it.
        buildConfigField("boolean", "RELAY_ONLY", "${providers.gradleProperty("relayOnly").getOrElse("false").toBoolean()}")
        buildConfigField("String", "EMULATOR_HOST", "\"${providers.gradleProperty("emulatorHost").getOrElse("10.0.2.2")}\"")
    }

    // The model is read straight from the app package.
    androidResources { noCompress += "tflite" }

    // The instrumented tests use the sample videos.
    sourceSets.getByName("androidTest").assets.directories.add("../../sample-data/videos")

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/** Copies the built 3D page from house/ into the app's assets, so it works offline. */
abstract class CopyHouseAssets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @get:javax.inject.Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        val dist = source.singleFile
        if (!dist.resolve("index.html").isFile) {
            throw GradleException("The 3D page is not built. Run: npm --prefix house ci && npm --prefix house run build")
        }
        files.sync {
            from(dist)
            into(output.dir("house"))
        }
    }
}

val copyHouseAssets = tasks.register<CopyHouseAssets>("copyHouseAssets") {
    source.from(rootProject.file("../house/dist"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyHouseAssets, CopyHouseAssets::output)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.webkit)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.functions)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.coroutines.play.services)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.zxing.core)
    implementation(libs.webrtc)
    implementation(libs.litert)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.storage)
    implementation(libs.work.runtime)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.lifecycle.service)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.rules)
    debugImplementation(libs.compose.ui.test.manifest)
}
