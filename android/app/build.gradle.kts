plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.signa"
    compileSdk {
        // Compose 1.13 needs 37.1+. targetSdk stays 37 (runtime behaviour).
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.signa"
        minSdk = 28 // EDL-005 rev 2
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // MediaPipe memory-maps .task model files from assets; they must not be compressed.
        noCompress += "task"
    }

    buildFeatures {
        compose = true
    }

    sourceSets {
        // Shared glasses<->app protocol, defined once in /protocol (AGENTS.md §6).
        getByName("main").kotlin.srcDir("../../protocol/kotlin")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    // CameraX: phone camera frames (M1 §3.2). camera2 = backend + timestamp-source lookup.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)

    // MediaPipe Tasks Vision: hand (and optional face) landmarks (M1 §3.3).
    implementation(libs.mediapipe.tasks.vision)

    // WebSocket server for the glasses link (M2.1 §4.3, protocol §2). Small, no Android deps.
    implementation(libs.java.websocket)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}

// PinnedVersionsTest and ModelFilesTest read these files directly; declare them as inputs so the
// test re-runs (instead of staying UP-TO-DATE) whenever a version changes.
val versionGuardInputs = fileTree(rootDir) {
    include("gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties", "**/*.gradle.kts", "app/src/main/assets/*.task")
    exclude("**/build/**", ".gradle/**")
}
tasks.withType<Test>().configureEach {
    inputs.files(versionGuardInputs)
        .withPropertyName("versionGuardInputs")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // ProtocolVectorsTest reads the shared vectors (same file as the C test).
    inputs.file(rootDir.resolve("../protocol/test-vectors/v1.txt"))
        .withPropertyName("protocolVectors")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
