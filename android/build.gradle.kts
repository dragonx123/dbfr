// The Android plugin is only put on the build's classpath where the Android SDK exists (GitHub Actions,
// Android Studio). Elsewhere only :core builds, so nothing needs Google's Maven repository.
val hasAndroidSdk = System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").exists()

buildscript {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.21")
        if (System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null ||
            file("local.properties").exists()) {
            classpath("com.android.tools.build:gradle:8.7.3")
        }
    }
}

tasks.register("printSdk") { doLast { println("Android SDK: $hasAndroidSdk") } }
