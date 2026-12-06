package com.legion.orion.rebuild.ui

import android.util.Log
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Two bounded segments per job. Recent terminal output can be read after a cold restart. */
internal class JobTranscripts(files: File) {
    private val directory = File(files, "shell-logs")
    private val ansi = Regex("\\u001b(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007\\u001b]*(?:\\u0007|\\u001b\\\\))")

    fun writer(id: String) = Writer(File(directory, id))

    fun read(id: String): String {
        if (!id.matches(Regex("[A-Za-z0-9_-]+"))) return ""
        val file = File(directory, id)
        val text = listOf(File(directory, "$id.prev"), file).joinToString("") {
            try { if (it.isFile) it.readText() else "" } catch (_: IOException) { "" }
        }
        return ansi.replace(text.takeLast(65536), "").replace("\r\n", "\n").replace('\r', '\n')
    }

    class Writer(private val file: File) : Closeable {
        val id: String get() = file.name
        private var stream: FileOutputStream? = null
        private var size = 0
        private var disabled = false

        @Synchronized fun append(bytes: ByteArray) {
            if (disabled) return
            try {
                if (size >= 65536) {
                    close()
                    android.system.Os.rename(file.path, file.path + ".prev")
                    size = 0
                }
                val output = stream ?: run {
                    file.parentFile?.mkdirs()
                    FileOutputStream(file, true).also { stream = it }
                }
                output.write(bytes)
                size += bytes.size
            } catch (error: Exception) {
                disabled = true
                Log.w("Orion", "Could not save job output", error)
                close()
            }
        }

        @Synchronized override fun close() {
            try { stream?.close() } catch (_: IOException) { } finally { stream = null }
        }
    }
}
