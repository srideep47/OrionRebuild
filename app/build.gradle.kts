import javax.inject.Inject
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val slimRuntime = providers.gradleProperty("orion.slimRuntime").map { it.toBooleanStrict() }.orElse(false).get()

abstract class StageSlimRuntimeAssets @Inject constructor(private val files: FileSystemOperations) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val assetLock: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun stage() {
        files.sync {
            from(sourceDirectory) { exclude("vm/debian-boot.tgz", "vm/qemu-arm64.tgz", "vm/seed.iso") }
            from(assetLock) { into("orion") }
            into(outputDirectory)
        }
    }
}

if (slimRuntime) layout.buildDirectory.set(layout.projectDirectory.dir("build/slim-runtime"))

android {
    namespace = "com.legion.orion.rebuild"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.legion.orion.rebuild"
        minSdk = 28
        // The sideload workspace runs ARM64 executables provisioned inside its private data directory.
        targetSdk = 28
        versionCode = 1
        versionName = "0.1.0"
        if (providers.gradleProperty("orionJobFixture").isPresent) {
            testInstrumentationRunner = "com.legion.orion.rebuild.JobFixture"
        }
        ndk { abiFilters += "arm64-v8a" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // Isolate measurements from live user data. This local benchmark artifact uses the developer key.
    buildTypes {
        getByName("release") {
            if (slimRuntime) applicationIdSuffix = ".compact"
        }
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = true
            matchingFallbacks += "release"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "benchmark-rules.pro")
        }
    }
    sourceSets.getByName("benchmark").java.srcDir("src/release/java")
    androidResources { noCompress += listOf("xz", "tgz") }
    if (slimRuntime) sourceSets.getByName("main").assets.setSrcDirs(emptyList<String>())
    lint {
        // This development APK is sideloaded to run provisioned Linux and Android toolchains.
        disable += "ExpiredTargetSdkVersion"
    }
}

if (slimRuntime) {
    val slimAssets = tasks.register<StageSlimRuntimeAssets>("stageSlimRuntimeAssets") {
        sourceDirectory.set(layout.projectDirectory.dir("src/main/assets"))
        assetLock.set(rootProject.layout.projectDirectory.file("tools/runtime_assets.sha256"))
        outputDirectory.set(layout.buildDirectory.dir("generated/orion/assets"))
    }
    androidComponents {
        // Only debug builds support staging optional runtime packs with adb run-as.
        onVariants { variant ->
            variant.sources.assets?.addGeneratedSourceDirectory(slimAssets, StageSlimRuntimeAssets::outputDirectory)
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.json:json:20090211")
    implementation(project(":terminal"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation(project(":buildtools"))
    implementation(platform("androidx.compose:compose-bom:2025.01.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.9")
    implementation("com.google.crypto.tink:tink-android:1.18.0")
}
