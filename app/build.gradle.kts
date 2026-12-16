plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing comes from environment variables (set as GitHub Actions secrets).
// Without them, the release build falls back to the debug key.
val releaseStore = System.getenv("MR_KEYSTORE_FILE")

android {
    namespace = "app.morningroutine"
    // Compose BOM 2026.12 needs compileSdk 37.1+. targetSdk stays 36 (no new runtime behavior).
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "app.morningroutine"
        minSdk = 33
        // Keep at 36: the landscape-only opt-out stops working at targetSdk 37 (see AGENTS.md rule 7).
        targetSdk = 36
        // The build workflow's run number, so every CI build (tagged release or not) installs over the last.
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        // MR_VERSION is set by CI for tagged releases (v1.2.0 -> "1.2.0"); other builds are "0.1.<run>".
        versionName = System.getenv("MR_VERSION")?.takeIf { it.isNotBlank() }
            ?: ("0.1." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0"))
    }

    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = System.getenv("MR_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MR_KEY_ALIAS")
                keyPassword = System.getenv("MR_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (releaseStore != null) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    androidResources { generateLocaleConfig = false }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
}
