package com.legion.orion.runtime.buildtools

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Builds an Android starter with platform APIs and the installed ARM64 SDK. */
class OfflineAndroidBuilder(private val tools: BuildToolchain) {
    suspend fun build(project: File, output: File, log: (String) -> Unit): File = withContext(Dispatchers.IO) {
        val manifest = File(project, "app/src/main/AndroidManifest.xml")
        val sources = File(project, "app/src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "java" }.map { it.path }.toList()
        val resources = File(project, "app/src/main/res")
        val api = File(tools.androidSdk, "platforms/android-34/android.jar")
        val sdk = tools.buildToolsDir()
        val classes = File(output, "classes")
        val dex = File(output, "dex")
        output.deleteRecursively()
        classes.mkdirs()
        dex.mkdirs()
        require(manifest.isFile && sources.isNotEmpty()) { "The Android starter needs a manifest and Java sources." }

        fun stage(name: String, args: List<String>) {
            log(name)
            val result = ProcessBuilder(args)
                .directory(project)
                .redirectErrorStream(true)
                .apply {
                    val jdkLib = File(tools.javaHome, "lib")
                    val temp = File(tools.root, "tmp").apply { mkdirs() }
                    environment()["HOME"] = tools.root.path
                    environment()["TMPDIR"] = temp.path
                    environment()["JAVA_HOME"] = tools.javaHome.path
                    environment()["LD_LIBRARY_PATH"] = "${jdkLib.path}/server:${jdkLib.path}"
                }.start()
            try {
                result.inputStream.bufferedReader().useLines { it.forEach(log) }
                val status = result.waitFor()
                check(status == 0) { "$name failed with exit code $status." }
            } finally {
                if (result.isAlive) result.destroyForcibly()
            }
        }

        fun java(vararg args: String) = listOf(
            tools.javaBin.path, "-Xmx768m", "-XX:ActiveProcessorCount=4",
            "-Djava.io.tmpdir=${File(tools.root, "tmp").path}", "-Duser.home=${tools.root.path}",
        ) + args

        val linked = File(output, "linked.apk")
        val resourceArgs = if (resources.isDirectory) {
            val compiled = File(output, "resources.zip")
            stage("Compiling resources", listOf(tools.aapt2().path, "compile", "--dir", resources.path, "-o", compiled.path))
            listOf(compiled.path)
        } else emptyList()
        val generated = File(output, "generated").apply { mkdirs() }
        stage("Linking Android manifest", listOf(
            tools.aapt2().path, "link", "-o", linked.path, "-I", api.path,
            "--manifest", manifest.path, "--java", generated.path,
        ) + resourceArgs)

        stage("Compiling Java", java(
            "--add-modules", "jdk.compiler", "com.sun.tools.javac.Main",
            "--release", "8", "-classpath", api.path, "-d", classes.path,
        ) + sources + generated.walkTopDown().filter { it.extension == "java" }.map { it.path }.toList())

        stage("Generating DEX", java(
            "-cp", File(sdk, "lib/d8.jar").path, "com.android.tools.r8.D8",
            "--min-api", "28", "--lib", api.path, "--output", dex.path,
        ) + classes.walkTopDown().filter { it.extension == "class" }.map { it.path }.toList())

        val unsigned = File(output, "unsigned.apk")
        ZipOutputStream(unsigned.outputStream().buffered()).use { archive ->
            ZipFile(linked).use { source ->
                for (linkedEntry in source.entries()) {
                    val entry = ZipEntry(linkedEntry.name)
                    // Android 11 and later require an uncompressed, aligned resource table.
                    if (linkedEntry.method == ZipEntry.STORED || entry.name == "resources.arsc") {
                        entry.method = ZipEntry.STORED
                        entry.size = linkedEntry.size
                        entry.compressedSize = linkedEntry.size
                        entry.crc = linkedEntry.crc
                    }
                    archive.putNextEntry(entry)
                    source.getInputStream(linkedEntry).use { it.copyTo(archive) }
                    archive.closeEntry()
                }
            }
            dex.listFiles { file -> file.extension == "dex" }.orEmpty().forEach { file ->
                archive.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(archive) }
                archive.closeEntry()
            }
        }

        val aligned = File(output, "aligned.apk")
        stage("Aligning APK", listOf(File(sdk, "zipalign").path, "-f", "4", unsigned.path, aligned.path))
        val key = File(tools.root, "orion-debug.p12")
        if (!key.isFile) stage("Creating the debug signing key", java(
            "--add-modules", "jdk.crypto.ec", "sun.security.tools.keytool.Main", "-genkeypair",
            "-storetype", "PKCS12", "-keystore", key.path, "-storepass", "android",
            "-alias", "orion", "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
            "-dname", "CN=Orion Debug",
        ))
        val apk = File(output, "app-debug.apk")
        stage("Signing APK", java(
            "-jar", File(sdk, "lib/apksigner.jar").path, "sign", "--ks", key.path,
            "--ks-pass", "pass:android", "--out", apk.path, aligned.path,
        ))
        stage("Verifying APK", java("-jar", File(sdk, "lib/apksigner.jar").path, "verify", apk.path))
        apk
    }
}
