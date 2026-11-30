package com.legion.orion.runtime.buildtools

import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** Isolate each tool in a Linux session so Stop also terminates Gradle's worker processes. */
internal suspend fun ProcessBuilder.runLogged(log: (String) -> Unit): Int {
    val line = ByteArrayOutputStream()
    fun flush() {
        log(line.toString("UTF-8").trimEnd('\r'))
        line.reset()
    }
    // All arguments cross the shell as positional parameters. Build tools never read user input.
    val argv = listOf("/system/bin/sh", "-c", "exec \"\$@\" </dev/null", "orion-build") + command()
    val task = TerminalSession(argv, environment(), requireNotNull(directory())) { bytes ->
        var start = 0
        for (index in bytes.indices) {
            if (bytes[index] != '\n'.code.toByte()) continue
            line.write(bytes, start, index - start)
            flush()
            start = index + 1
        }
        line.write(bytes, start, bytes.size - start)
        if (line.size() >= 65536) flush()
    }
    suspend fun awaitExit(): Int = suspendCancellableCoroutine { waiter -> task.onExit { waiter.resume(it) } }
    return try {
        awaitExit()
    } finally {
        if (task.isRunning) {
            task.close()
            withContext(NonCancellable) { awaitExit() }
        }
        if (line.size() > 0) flush()
    }
}
