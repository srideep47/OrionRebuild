plugins {
    id("com.android.library")
}

android {
    namespace = "com.termux.view"
    compileSdk = 35
    defaultConfig { minSdk = 28 }
    sourceSets {
        getByName("main") {
            java.srcDirs("terminal-emulator/src/main/java", "terminal-view/src/main/java")
            res.srcDir("terminal-view/src/main/res")
        }
        getByName("test").java.srcDir("terminal-emulator/src/test/java")
    }
    testOptions.unitTests.isReturnDefaultValues = true
}

dependencies {
    compileOnly("androidx.annotation:annotation-jvm:1.8.1") { isTransitive = false }
    testImplementation("junit:junit:4.13.2")
}
