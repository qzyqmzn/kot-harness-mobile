plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.serialization")
    kotlin("plugin.compose")
}

android {
    namespace = "agent.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.kotharness.mobile"
        minSdk = 26
        // 28 is intentional (same as Termux/dsh-Go): Android 10+ blocks exec
        // from app data for targetSdk >= 29, which would break PRoot/Ubuntu.
        targetSdk = 28
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toIntOrNull() ?: 1
        versionName = System.getenv("VERSION_NAME") ?: "1.0.0"
    }

    // One APK per ABI so each only bundles its own Ubuntu rootfs (~30 MB).
    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            ndk { abiFilters += "arm64-v8a" }
            versionNameSuffix = "-arm64"
        }
        create("x64") {
            dimension = "abi"
            ndk { abiFilters += "x86_64" }
            versionNameSuffix = "-x64"
        }
    }

    signingConfigs {
        // Optional release signing via env vars; release builds without a
        // keystore are signed with the debug key so sideload APKs still install.
        val releaseKeystore = System.getenv("KOTHARNESS_KEYSTORE")?.let { file(it) }?.takeIf { it.isFile }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("KOTHARNESS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KOTHARNESS_KEY_ALIAS")
                keyPassword = System.getenv("KOTHARNESS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val releaseKeystore = System.getenv("KOTHARNESS_KEYSTORE")?.let { file(it) }?.takeIf { it.isFile }
            signingConfig = if (releaseKeystore != null) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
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
        compose = true
    }
    lint {
        // targetSdk=28 is intentional: Android 10+ blocks exec from app data
        // for newer targetSdk, which PRoot/Ubuntu needs. Don't fail releases on it.
        checkReleaseBuilds = false
        abortOnError = false
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // Extract lib*.so (PRoot + loader) into nativeLibraryDir so they are
            // executable files, not only mmap-able from the APK.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation("ai.koog:koog-agents:1.4.0")
    // Ktor engine must be a compile dependency (not runtimeOnly): we instantiate
    // its Factory explicitly instead of relying on ServiceLoader discovery,
    // which is unreliable on some Android runtimes.
    implementation("ai.koog:http-client-ktor:1.4.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended:1.7.5")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.core:core-ktx:1.13.1")
    // Tar extraction for the bundled Ubuntu rootfs (SELinux blocks hardlinks).
    implementation("org.apache.commons:commons-compress:1.27.1")
    // Background automation: WorkManager runs due scheduled tasks when the
    // app process/activity is gone and persists across reboots.
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
