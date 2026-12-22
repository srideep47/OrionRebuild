package com.legion.orion.rebuild.ui

import android.util.Log
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Two bounded segments per job. Recent terminal output can be read after a cold restart. */
internal class JobTranscripts(files: File) {
    private val directory = File(files, "shell-logs")
    private val ansi = Regex("\\u001b(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007\\u001b]*(?:\\u0007|\\u001b\\\\))")
    private val writers = ConcurrentHashMap<String, Writer>()

    fun writer(id: String) = Writer(File(directory, id)) { writer -> writers.remove(id, writer) }
        .also { writers[id] = it }

    fun read(id: String): String {
        if (!id.matches(Regex("[A-Za-z0-9_-]+"))) return ""
        writers[id]?.flush()
        val file = File(directory, id)
        val text = listOf(File(directory, "$id.prev"), file).joinToString("") {
            try { if (it.isFile) it.readText() else "" } catch (_: IOException) { "" }
        }
        return ansi.replace(text.takeLast(65536), "").replace("\r\n", "\n").replace('\r', '\n')
    }

    class Writer(private val file: File, private val onClose: (Writer) -> Unit) : Closeable {
        val id: String get() = file.name
        private var stream: BufferedOutputStream? = null
        private var size = 0
        private var disabled = false

        @Synchronized fun append(bytes: ByteArray) {
            if (disabled) return
            try {
                if (size >= 65536) {
                    closeStream()
                    android.system.Os.rename(file.path, file.path + ".prev")
                    size = 0
                }
                val output = stream ?: run {
                    file.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(file, true), 8192).also { stream = it }
                }
                output.write(bytes)
                size += bytes.size
            } catch (error: Exception) {
                failed(error)
            }
        }

        @Synchronized fun flush() {
            try { stream?.flush() } catch (error: IOException) { failed(error) }
        }

        private fun failed(error: Exception) {
            Log.w("Orion", "Could not save job output", error)
            close()
        }

        private fun closeStream() {
            try { stream?.close() } catch (_: IOException) { } finally { stream = null }
        }

        @Synchronized override fun close() {
            disabled = true
            closeStream()
            onClose(this)
        }
    }
}
