plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    api(project(":terminal:termux"))
}

android {
    namespace = "com.legion.orion.terminal"
    compileSdk = 35
    ndkVersion = "27.2.12479018"
    // The terminal renders on Canvas. The historical WebView assets remain in the checkout.
    sourceSets.getByName("main").assets.setSrcDirs(emptyList<String>())
    defaultConfig {
        minSdk = 28
        ndk { abiFilters += "arm64-v8a" }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
