package com.legion.orion.rebuild.runtime

import java.io.ByteArrayOutputStream

private const val OUTPUT_LIMIT = 240_000

/** Keep draining after the cap so a verbose child cannot fill its pipe and deadlock. */
internal fun Process.readCommandResult(): ShellResult {
    outputStream.close()
    val output = inputStream.bufferedReader().use { reader ->
        val result = StringBuilder()
        val buffer = CharArray(8192)
        var truncated = false
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            val retained = minOf(count, OUTPUT_LIMIT - result.length)
            result.append(buffer, 0, retained)
            if (retained < count) truncated = true
        }
        if (truncated) result.append("\n[Output truncated]")
        result.toString()
    }
    return ShellResult(waitFor(), output)
}

/** Decode once after joining chunks. At most three UTF-8 bytes per UTF-16 code unit plus lookahead. */
internal class CommandOutput {
    private val bytes = ByteArrayOutputStream()
    fun append(chunk: ByteArray) {
        val remaining = OUTPUT_LIMIT * 3 + 4 - bytes.size()
        if (remaining > 0) bytes.write(chunk, 0, minOf(remaining, chunk.size))
    }

    fun result(code: Int): ShellResult {
        val text = bytes.toString("UTF-8")
        return ShellResult(code, if (text.length > OUTPUT_LIMIT) text.take(OUTPUT_LIMIT) + "\n[Output truncated]" else text)
    }
}
