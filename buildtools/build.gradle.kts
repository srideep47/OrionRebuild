plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val slimRuntime = providers.gradleProperty("orion.slimRuntime").map { it.toBooleanStrict() }.orElse(false).get()

if (slimRuntime) layout.buildDirectory.set(layout.projectDirectory.dir("build/slim-runtime"))

android {
    namespace = "com.legion.orion.runtime.buildtools"
    compileSdk = 35
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    if (slimRuntime) sourceSets.getByName("main").assets.setSrcDirs(emptyList<String>())
}

dependencies {
    implementation(project(":terminal"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.9")
}
