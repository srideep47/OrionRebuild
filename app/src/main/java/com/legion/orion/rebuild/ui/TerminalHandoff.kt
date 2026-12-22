package com.legion.orion.rebuild.ui

import androidx.compose.runtime.mutableStateMapOf
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

internal enum class HandoffResult { Waiting, Ready, Cancelled, Changed, Failed }

internal fun ShellState.latestAgentTerminal(windowId: String): ShellJob? =
    jobs.firstOrNull { it.windowId == windowId && it.details[AGENT_TERMINAL] == "true" }

internal fun ShellState.terminalExit(window: ShellWindow, agent: Agent, original: ShellJob): HandoffResult {
    val current = agentHandoffTarget(window, agent) ?: return HandoffResult.Changed
    // Jobs are newest first. A replacement may already have finished before the collector wakes.
    val latest = latestAgentTerminal(current.id) ?: return HandoffResult.Changed
    if (latest.id != original.id || latest.projectId != current.projectId ||
        latest.kind != JobKind.Agent || latest.details["provider"] != agent.name) return HandoffResult.Changed
    return when {
        latest.stopRequested || latest.details[TERMINAL_STOPPED] == "true" -> HandoffResult.Cancelled
        latest.active -> HandoffResult.Waiting
        latest.state == OrionJobState.Finished -> HandoffResult.Ready
        else -> HandoffResult.Failed
    }
}

/** Main thread only. Cancel the switch independently of the PTY and its running work. */
internal class TerminalHandoffs(private val states: StateFlow<ShellState>) {
    private val waiting = mutableStateMapOf<String, CompletableDeferred<Unit>>()

    fun pending(id: String) = id in waiting
    fun cancel(id: String) { waiting[id]?.complete(Unit) }

    suspend fun await(window: ShellWindow, agent: Agent, job: ShellJob): HandoffResult = coroutineScope {
        if (pending(window.id)) return@coroutineScope HandoffResult.Cancelled
        val cancel = CompletableDeferred<Unit>()
        waiting[window.id] = cancel
        val exit = async {
            states.first { it.terminalExit(window, agent, job) != HandoffResult.Waiting }
                .terminalExit(window, agent, job)
        }
        try {
            val result = select<HandoffResult> {
                cancel.onAwait { HandoffResult.Cancelled }
                exit.onAwait { it }
            }
            when {
                cancel.isCompleted -> HandoffResult.Cancelled
                result == HandoffResult.Ready -> states.value.terminalExit(window, agent, job)
                else -> result
            }
        } finally {
            exit.cancel()
            waiting.remove(window.id)
        }
    }
}
