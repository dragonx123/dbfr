import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1
val appVersion = "1.6"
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
}
