package com.legion.orion.rebuild.ui

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class ProviderReadinessTest {
    private val ready = ProviderSetup(true, false, Agent.entries.associateWith { SetupPhase.Ready })

    @Test fun runtimeAndInstallationPrecedeAccountHints() {
        val noProbe: (Agent) -> Boolean? = { error("Unexpected credential lookup") }
        val agent = Agent.Codex
        assertEquals(ProviderReadiness.LinuxStarting, ready.copy(ready = false).readiness(agent, null, noProbe))
        assertEquals(ProviderReadiness.LinuxFailed, ready.copy(ready = false, failed = true).readiness(agent, null, noProbe))
        for ((phase, result) in mapOf(
            SetupPhase.Pending to ProviderReadiness.Pending,
            SetupPhase.Optional to ProviderReadiness.Optional,
            SetupPhase.Running to ProviderReadiness.Installing,
            SetupPhase.WaitingForNetwork to ProviderReadiness.Offline,
            SetupPhase.Failed to ProviderReadiness.Failed,
        )) {
            assertEquals(result, ready.copy(tools = mapOf(agent to phase)).readiness(agent, agent, noProbe))
        }
        assertEquals(ProviderReadiness.SigningIn, ready.readiness(agent, agent, noProbe))
        assertEquals(ProviderReadiness.Unknown, ready.readiness(Agent.Antigravity, null, noProbe))
    }

    @Test fun savedMissingAndUnknownAreDistinct() {
        assertEquals(true, ready.readiness(Agent.Claude, null) { true }.saved)
        assertEquals(false, ready.readiness(Agent.Codex, null) { false }.saved)
        assertNull(ready.readiness(Agent.Grok, null) { null }.saved)
        assertEquals(ProviderReadiness.Unknown, ready.readiness(Agent.Grok, null) { throw SecurityException() })
    }

    @Test fun setupSignInAndExplicitRefreshUpdateOffTheSubscriberThread() = runBlocking {
        val workspace = MutableStateFlow(WorkspaceUiState())
        val login = MutableStateFlow<SignInState?>(null)
        val refresh = MutableStateFlow(0L)
        val saved = AtomicBoolean(false)
        val owner = Thread.currentThread()
        val results = Channel<ProviderReadiness>(Channel.UNLIMITED)
        val collector = launch {
            providerReadinessFlow(workspace, login, refresh) {
                check(it == Agent.Codex && Thread.currentThread() !== owner)
                saved.get()
            }.collect { results.send(it.getValue(Agent.Codex)) }
        }
        try {
            withTimeout(5000) {
                assertEquals(ProviderReadiness.LinuxStarting, results.receive())
                workspace.value = WorkspaceUiState(ready = true, startup = StartupSetup(
                    agents = mapOf(Agent.Codex to SetupStep(SetupPhase.Ready))))
                assertEquals(ProviderReadiness.Missing, results.receive())
                login.value = SignInState(Agent.Codex, 1)
                assertEquals(ProviderReadiness.SigningIn, results.receive())
                saved.set(true)
                login.value = null
                assertEquals(ProviderReadiness.Saved, results.receive())
                saved.set(false)
                refresh.value++
                assertEquals(ProviderReadiness.Missing, results.receive())
                workspace.value = WorkspaceUiState(setupFailed = true)
                assertEquals(ProviderReadiness.LinuxFailed, results.receive())
            }
        } finally {
            collector.cancelAndJoin()
        }
    }
}
