package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Main-thread observer. Connecting is not a prompt and may never create a job.
 * Keep normal view switches available while waiting for this particular client. */
internal class AgentRecovery(private val scope: CoroutineScope, private val timeoutMs: Long = 60_000) {
    private val waiting = mutableMapOf<String, Job>()

    fun pending(window: String) = window in waiting
    fun cancel(window: String) { waiting.remove(window)?.cancel() }

    fun observe(window: String, state: StateFlow<AgentChatState>, current: () -> Boolean, ready: () -> Unit) {
        if (pending(window)) return
        lateinit var ticket: Job
        ticket = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val frame = withTimeoutOrNull(timeoutMs) { state.first { it.connected || it.ended } }
                if (frame?.connected == true && !frame.ended && waiting[window] === ticket && current() &&
                    state.value.let { it.connected && !it.ended }) ready()
            } finally {
                if (waiting[window] === ticket) waiting.remove(window)
            }
        }
        waiting[window] = ticket
        if (!ticket.start() && waiting[window] === ticket) waiting.remove(window)
    }
}
