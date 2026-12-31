import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1
val appVersion = "2.6"
val keystoreFile = System.getenv("ANDROID_KEYSTORE_FILE")?.takeIf { file(it).exists() }
val keystorePass = System.getenv("ANDROID_KEYSTORE_PASS")

android {
    namespace = "dev.hiddenshot.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.hiddenshot.app"
        minSdk = 29
        targetSdk = 35
        versionCode = buildNumber
        versionName = "$appVersion.$buildNumber"
        // Phones, and the emulator that tests every build.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        if (keystoreFile != null && keystorePass != null) {
            create("release") {
                storeFile = file(keystoreFile)
                storePassword = keystorePass
                keyAlias = "brain"
                keyPassword = keystorePass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Same key every build, so each APK installs over the last one. Without it: a debug key.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // Smaller to download.
    packaging { jniLibs.useLegacyPackaging = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    // Runs the recognition model on the phone. It has no internet permission either.
    implementation("com.google.ai.edge.litert:litert:1.4.0")
}
