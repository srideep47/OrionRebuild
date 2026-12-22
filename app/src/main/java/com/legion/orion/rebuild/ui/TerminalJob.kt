package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.CommandOutput
import com.legion.orion.rebuild.runtime.LinuxRuntime
import com.legion.orion.rebuild.runtime.ShellResult
import com.legion.orion.terminal.TerminalSession
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

// Capture the child before IO returns so cancellation during startup still reaps it.
internal suspend fun terminalJob(create: suspend () -> TerminalSession, ready: (TerminalSession) -> Unit): Int {
    var child: TerminalSession? = null
    try {
        val terminal = withContext(Dispatchers.IO) { create().also { child = it } }
        ready(terminal)
        return terminal.awaitExit()
    } finally {
        child?.closeAndWait()
    }
}

internal suspend fun TerminalSession.closeAndWait() {
    if (isRunning) {
        close()
        withContext(NonCancellable) { awaitExit() }
    }
}

internal suspend fun TerminalSession.awaitExit(): Int = suspendCancellableCoroutine { continuation ->
    onExit { continuation.resume(it) }
}

internal suspend fun LinuxRuntime.runCancellable(project: File, command: List<String>): ShellResult =
    captureCommand { record -> commandSession(project, command, record) }

// Waiting for a prior fork must remain cancellable. Release the gate as soon as exec finishes.
private val commandLaunch = Mutex()

internal suspend fun captureCommand(start: ((ByteArray) -> Unit) -> TerminalSession): ShellResult {
    val output = CommandOutput()
    val code = terminalJob({
        commandLaunch.withLock {
            currentCoroutineContext().ensureActive()
            start(output::append)
        }
    }) {}
    return output.result(code)
}

/** A graphical launcher can be running while its X server is still starting. */
internal suspend fun awaitDisplaySocket(
    running: () -> Boolean, socket: suspend () -> Boolean, timeoutMs: Long = 18_000, pollMs: Long = 150,
): Boolean = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
    while (running() && !socket()) kotlinx.coroutines.delay(pollMs)
    running()
} == true
