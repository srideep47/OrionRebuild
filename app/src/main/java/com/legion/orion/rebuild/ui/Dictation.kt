package com.legion.orion.rebuild.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Main-thread lifetime of one recognizer. Invalidate before calling back into the platform. */
internal class Dictation(
    private val stop: () -> Unit,
    private val release: (cancel: Boolean) -> Unit,
    private val complete: (String?, String?) -> Unit,
) {
    enum class Phase(val timeoutMs: Long) {
        Starting(10_000), Listening(90_000), Finishing(6_000), Closed(0)
    }

    var phase by mutableStateOf(Phase.Starting)
        private set
    var status by mutableStateOf("Starting microphone…")
        private set

    fun ready() {
        if (phase != Phase.Starting) return
        phase = Phase.Listening
        status = "Listening…"
    }

    fun partial(text: String) {
        ready()
        if (phase == Phase.Listening && text.isNotBlank()) status = "“$text”"
    }

    fun finish(requestStop: Boolean) {
        if (phase == Phase.Closed || phase == Phase.Finishing) return
        phase = Phase.Finishing
        status = "Finishing…"
        if (requestStop) runCatching(stop).onFailure { fail("Could not finish dictation. Try again.") }
    }

    fun result(text: String) {
        val words = text.trim()
        if (words.isEmpty()) fail("No speech detected. Try again.")
        else close(words, null, false)
    }

    fun fail(message: String) = close(null, message, true)
    fun cancel() = close(null, null, true)

    fun timeout(expected: Phase) {
        if (phase != expected) return
        if (phase == Phase.Listening) finish(requestStop = true)
        else fail("Dictation timed out. Try again or type.")
    }

    private fun close(words: String?, message: String?, cancel: Boolean) {
        if (phase == Phase.Closed) return
        phase = Phase.Closed
        runCatching { release(cancel) }
        complete(words, message)
    }
}
