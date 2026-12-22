package com.legion.orion.rebuild.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** A local credential file is a hint, never proof of a valid remote session. */
internal enum class ProviderReadiness(val label: String, val saved: Boolean? = null) {
    Checking("Checking setup"),
    LinuxStarting("Preparing Ubuntu"),
    LinuxFailed("Ubuntu unavailable"),
    Pending("Setup queued"),
    Installing("Setting up"),
    Optional("Optional install"),
    Offline("Waiting for internet"),
    Failed("Setup failed"),
    SigningIn("Signing in"),
    Saved("Saved sign-in", true),
    Missing("No saved sign-in", false),
    Unknown("Check in CLI"),
}

internal data class ProviderSetup(
    val ready: Boolean,
    val failed: Boolean,
    val tools: Map<Agent, SetupPhase>,
)

internal fun ProviderSetup.readiness(
    agent: Agent, signingIn: Agent?, probe: (Agent) -> Boolean?,
): ProviderReadiness {
    if (!ready) return if (failed) ProviderReadiness.LinuxFailed else ProviderReadiness.LinuxStarting
    return when (tools[agent]) {
        null -> ProviderReadiness.Checking
        SetupPhase.Pending -> ProviderReadiness.Pending
        SetupPhase.Running -> ProviderReadiness.Installing
        SetupPhase.Optional -> ProviderReadiness.Optional
        SetupPhase.WaitingForNetwork -> ProviderReadiness.Offline
        SetupPhase.Failed -> ProviderReadiness.Failed
        SetupPhase.Ready -> when {
            signingIn == agent -> ProviderReadiness.SigningIn
            agent.signInPlan().credentials.isEmpty() -> ProviderReadiness.Unknown
            else -> when (try { probe(agent) } catch (_: SecurityException) { null }) {
                true -> ProviderReadiness.Saved
                false -> ProviderReadiness.Missing
                null -> ProviderReadiness.Unknown
            }
        }
    }
}

/** Share one off-main scan across desktops. Ignore output fragments, browser codes and chat frames. */
internal fun providerReadinessFlow(
    workspace: Flow<WorkspaceUiState>,
    signIn: Flow<SignInState?>,
    refresh: Flow<Long>,
    probe: (Agent) -> Boolean?,
): Flow<Map<Agent, ProviderReadiness>> {
    val setup = workspace.distinctUntilChanged { a, b ->
        a.ready == b.ready && a.setupFailed == b.setupFailed && a.startup.agents === b.startup.agents
    }.map { state ->
        ProviderSetup(state.ready, state.setupFailed, state.startup.agents.mapValues { it.value.phase })
    }.distinctUntilChanged()
    val login = signIn.map { state ->
        state?.agent?.takeIf { state.phase == SignInPhase.Starting || state.phase == SignInPhase.Waiting }
    }.distinctUntilChanged()
    return combine(setup, login, refresh) { current, pending, _ ->
        Agent.entries.associateWith { current.readiness(it, pending, probe) }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)
}
