plugins {
    // The Android plugin's version lives in app/build.gradle.kts, so machines without the Android SDK
    // (which only build :core) never need to download it.
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.0.21" apply false
}
