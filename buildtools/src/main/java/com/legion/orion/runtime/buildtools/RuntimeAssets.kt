package com.legion.orion.runtime.buildtools

import android.content.res.AssetManager
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.security.MessageDigest

/** Resolves APK assets and SHA-256-pinned developer runtime packs in private app storage. */
class RuntimeAssets(private val assets: AssetManager, filesDir: File) {
    private val packDirectory = File(filesDir, "runtime-packs/v1")
    val compactBuild by lazy { assets.list("orion")?.contains(LOCK_NAME) == true }
    private val pinnedAssets by lazy {
        if (!compactBuild) emptyMap() else assets.open("orion/$LOCK_NAME").bufferedReader().useLines { lines ->
            lines.filter(String::isNotBlank).map { line ->
                val (sha256, source) = line.trim().split(Regex("\\s+"), limit = 2)
                check(sha256.matches(Regex("[0-9a-f]{64}"))) { "Invalid runtime asset checksum." }
                source.substringAfter("/assets/") to sha256
            }.toMap()
        }
    }

    fun hasBundledOrStaged(path: String): Boolean {
        val folder = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        return assets.list(folder)?.contains(name) == true ||
            (path in pinnedAssets && File(packDirectory, path).isFile)
    }

    fun open(path: String): InputStream {
        try {
            return assets.open(path)
        } catch (missing: FileNotFoundException) {
            val expected = pinnedAssets[path] ?: throw missing
            val pack = if (path.startsWith("vm/")) "VM" else "Android build tools"
            val message = "$pack pack v1. Stage it with tools/runtime_packs.py stage."
            val file = File(packDirectory, path)
            if (!file.isFile) throw FileNotFoundException("Missing $message")
            val input = file.inputStream()
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                check(actual == expected) { "Checksum mismatch in $message" }
                input.channel.position(0)
                return input
            } catch (error: Throwable) {
                input.close()
                throw error
            }
        }
    }

    private companion object {
        const val LOCK_NAME = "runtime_assets.sha256"
    }
}
