import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1
val brainVersion = (findProperty("brainVersion") as String?) ?: "0"
val keystoreFile = System.getenv("ANDROID_KEYSTORE_FILE")?.takeIf { file(it).exists() }
val keystorePass = System.getenv("ANDROID_KEYSTORE_PASS")

android {
    namespace = "dev.brain.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.brain.app"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "$brainVersion.$buildNumber"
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
    // Android has org.json built in, so don't bundle a second copy.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")      // scan a login code; needs no camera permission
    implementation(project(":core")) { exclude(group = "org.json", module = "json") }
}
