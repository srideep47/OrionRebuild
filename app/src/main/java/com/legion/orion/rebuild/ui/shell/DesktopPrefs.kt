package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.runtime.WorkstationBudget
import com.legion.orion.rebuild.runtime.WorkstationReading
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.ShellState
import android.content.Context
import android.content.SharedPreferences
import android.os.StatFs
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.legion.orion.rebuild.ui.Agent
import java.util.Locale
import com.legion.orion.rebuild.runtime.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class CustomAgentConfig(
    val endpoint: String = "",
    val model: String = "",
    val apiKey: String = "",
    val temperature: String = "0.2",
) {
    val configured: Boolean get() = endpoint.isNotBlank() && model.isNotBlank()
}

internal class ConnectionInUse : IllegalStateException("Stop active model requests before changing the connection.")

@Stable
internal class DesktopPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("desktop", Context.MODE_PRIVATE)
    private val bindings = com.legion.orion.rebuild.ui.AgentBindings(
        context.applicationContext.getSharedPreferences("agent-conversations", Context.MODE_PRIVATE))

    fun bindingRevision(window: ShellWindow): Long {
        val agent = Agent.entries.firstOrNull { it.name == window.ui["provider"] } ?: return 0
        return bindings.revision(window, agent)
    }
    private val agentPrefs = context.applicationContext.getSharedPreferences("orion_agent", Context.MODE_PRIVATE)

    var layoutMode by mutableStateOf(
        DeskLayoutMode.entries.getOrElse(prefs.getInt("desk_layout_mode", 0)) { DeskLayoutMode.Auto }
    )
        private set

    var deskScale by mutableFloatStateOf(
        prefs.getFloat("desk_scale", 1f).takeIf { it in 0.85f..1.75f } ?: 1f
    )
        private set

    var dockPinned by mutableStateOf(prefs.getBoolean("dock_pinned", true))
        private set

    var showWidgets by mutableStateOf(prefs.getBoolean("show_widgets", true))
        private set

    var pinnedWorkbenchIds by mutableStateOf(prefs.getStringSet("pinned_workbench", emptySet()).orEmpty().toSet())
        private set

    private fun readAssistantProvider() = prefs.getString("assistant_provider", Agent.Claude.name).orEmpty()
        .takeIf { name -> name == "Orion" || Agent.entries.any { it.name == name } } ?: Agent.Claude.name

    // Publish provider and per-provider chats together to all live desktops. The weak map
    // values must never hold the preferences key or an activity.
    private data class Selection(val provider: String, val windows: Map<String, String>)
    private class SelectionStore(initial: Selection) {
        val order = AssistantSelectionOrder()
        var current by mutableStateOf(initial)
    }

    val assistantProvider get() = selectionStore.current.provider
    val assistantProviderChosen get() = prefs.contains("assistant_provider")

    // All windows and activity instances share the same preferences file.
    private companion object {
        val connectionLock = Mutex()
        val selectionStores = java.util.WeakHashMap<SharedPreferences, SelectionStore>()
        // Android shares one preferences instance per file. Unrelated synthetic stores stay independent.
        val activeTurns = mutableMapOf<SharedPreferences, Int>()
        const val REVISION = "connection_revision"
    }

    var connectionRevision by mutableStateOf(agentPrefs.getLong(REVISION, 0L))
        private set
    var customAgent by mutableStateOf(loadCustomAgent())
        private set
    var keyState by mutableStateOf("loading")
        private set

    fun updateLayoutMode(mode: DeskLayoutMode) {
        layoutMode = mode
        prefs.edit().putInt("desk_layout_mode", mode.ordinal).apply()
    }

    fun updateDeskScale(scale: Float) {
        val clamped = scale.coerceIn(0.85f, 1.75f)
        deskScale = clamped
        prefs.edit().putFloat("desk_scale", clamped).apply()
    }

    fun updateDockPinned(pinned: Boolean) {
        dockPinned = pinned
        prefs.edit().putBoolean("dock_pinned", pinned).apply()
    }

    fun updateShowWidgets(show: Boolean) {
        showWidgets = show
        prefs.edit().putBoolean("show_widgets", show).apply()
    }

    fun togglePinnedWorkbench(id: String) {
        val next = if (id in pinnedWorkbenchIds) pinnedWorkbenchIds - id else pinnedWorkbenchIds + id
        pinnedWorkbenchIds = next
        prefs.edit().putStringSet("pinned_workbench", next).apply()
    }

    private val selectionStore = synchronized(selectionStores) {
        selectionStores.getOrPut(prefs) {
            val windows = (Agent.entries.map { it.name } + "Orion").mapNotNull { name ->
                prefs.getString("assistant_window_$name", null)?.let { name to it }
            }.toMap()
            SelectionStore(Selection(readAssistantProvider(), windows))
        }
    }
    private val selectionOrder get() = selectionStore.order

    fun assistantSelection(provider: String): String? = selectionStore.current.windows[provider]

    fun selectedReviewCurrent(provider: String, expected: String?): Boolean {
        val stored = prefs.getString("assistant_window_$provider", null)
        return stored == assistantSelection(provider) && (stored == null || stored == expected)
    }

    private suspend fun saveSelection(
        ticket: AssistantSelectionOrder.Ticket,
        provider: String,
        windowId: String?,
        canPublish: () -> Boolean = { true },
        valid: () -> Boolean = { true },
    ): Boolean {
        val key = "assistant_window_$provider"
        var previousProvider: String? = null
        var previousWindow: String? = null
        fun restore() {
            // putString(null) removes an originally absent key. Leave unrelated preferences alone.
            val edit = prefs.edit().putString("assistant_provider", previousProvider)
            if (windowId != null) edit.putString(key, previousWindow)
            if (!edit.commit()) android.util.Log.w("Orion", "Could not restore the previous chat selection on disk")
        }
        return ticket.persist(write = {
            if (!valid()) false else {
                previousProvider = prefs.getString("assistant_provider", null)
                previousWindow = prefs.getString(key, null)
                val edit = prefs.edit().putString("assistant_provider", provider)
                if (windowId != null) edit.putString(key, windowId)
                // A failed disk commit may have already changed Android's in-memory reader.
                edit.commit().also { saved -> if (!saved) restore() }
            }
        }, canPublish = canPublish, rollback = ::restore) {
            val id = windowId ?: previousWindow
            val windows = selectionStore.current.windows
            selectionStore.current = Selection(provider,
                if (id == null) windows - provider else windows + (provider to id))
        }
    }

    suspend fun selectAssistant(provider: String, windowId: String) =
        saveSelection(selectionOrder.reserve(), provider, windowId)

    suspend fun selectConversation(choice: ConversationSelection, snapshot: () -> ShellState): Boolean {
        val provider = choice.provider ?: return false
        // Reject stale taps before reserving an order and again after waiting for earlier writes.
        val revision = bindingRevision(choice.window)
        fun current() = choice.currentIn(snapshot()) && bindingRevision(choice.window) == revision
        if (!current()) return false
        return saveSelection(selectionOrder.reserve(), provider, choice.window.id, ::current, ::current)
    }

    fun draftSelection(provider: String, windowId: String, valid: () -> Boolean = { true }): suspend () -> Boolean {
        val ticket = selectionOrder.reserve()
        fun current() = readAssistantProvider() == provider && valid()
        return { saveSelection(ticket, provider, windowId, ::current, ::current) }
    }

    /** Another desktop can change the provider while the project review is in the background. */
    fun providerReviewCurrent(provider: String, revision: Long?): Boolean =
        provider == assistantProvider && provider == readAssistantProvider() && reviewCurrent(revision)

    fun projectReviewCurrent(draft: ProjectDraft): Boolean =
        providerReviewCurrent(draft.provider, draft.endpoint?.revision) && draft.endpoint == draftEndpoint(draft.provider)

    fun reserveHandoffSelection() = selectionOrder.reserve()

    suspend fun selectSavedHandoff(source: ShellWindow, saved: SavedHandoff): Boolean {
        val provider = source.ui["provider"] ?: return false
        return saveSelection(saved.selection ?: return false, saved.provider, saved.window) {
            readAssistantProvider() == provider &&
                prefs.getString("assistant_window_$provider", null)?.let { it != source.id } != true
        }
    }

    suspend fun updateAssistantProvider(name: String) =
        saveSelection(selectionOrder.reserve(), name, null)

    suspend fun unlockAgent() = connectionLock.withLock { reloadAgent() }

    private suspend fun reloadAgent() {
        try {
            val current = loadCustomAgent()
            val loaded = withContext(Dispatchers.IO) {
                val purpose = "custom-api:" + current.endpoint.trim()
                val sealed = agentPrefs.getString("key_v2", null)
                if (sealed != null) SecretBox.device.open(purpose, sealed)
                else {
                    val old = agentPrefs.getString("api_key", null)
                        ?: SecretBox.device.open("custom-api", agentPrefs.getString("key_v1", "").orEmpty())
                    if (agentPrefs.contains("api_key") || agentPrefs.contains("key_v1")) {
                        val migrated = SecretBox.device.seal(purpose, old)
                        check(SecretBox.device.open(purpose, migrated) == old)
                        check(agentPrefs.edit().putString("key_v2", migrated).remove("key_v1").remove("api_key").commit())
                    }
                    old
                }
            }
            customAgent = current.copy(apiKey = loaded)
            connectionRevision = agentPrefs.getLong(REVISION, 0L)
            keyState = "ready"
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            keyState = "locked"
        }
    }

    private fun matchesRevision(expected: Long) =
        connectionRevision == expected && agentPrefs.getLong(REVISION, 0L) == expected

    /** Local staging must not proceed from a stale preferences reader. CLI reviews have no revision. */
    fun reviewCurrent(expected: Long?): Boolean =
        expected == null || matchesRevision(expected)

    /** Admit multiple turns, but never change their connection during a stream or tool review. */
    suspend fun withCurrentConnection(
        expected: Long, reviewed: CustomAgentConfig, turn: suspend () -> Unit,
    ): Boolean {
        connectionLock.withLock {
            if (!matchesRevision(expected)) {
                reloadAgent()
                return false
            }
            if (keyState != "ready" || !reviewed.configured || reviewed != customAgent) return false
            activeTurns[agentPrefs] = (activeTurns[agentPrefs] ?: 0) + 1
        }
        try {
            turn()
            return true
        } finally {
            withContext(NonCancellable) {
                connectionLock.withLock {
                    val count = activeTurns.getValue(agentPrefs)
                    if (count == 1) activeTurns.remove(agentPrefs) else activeTurns[agentPrefs] = count - 1
                }
            }
        }
    }

    /** Compare against the revision actually reviewed, including after another window's commit. */
    suspend fun saveCustomAgent(config: CustomAgentConfig, expectedRevision: Long): Boolean =
        connectionLock.withLock {
            check(keyState == "ready")
            if (!matchesRevision(expectedRevision)) {
                reloadAgent()
                return@withLock false
            }
            if (agentPrefs in activeTurns) throw ConnectionInUse()
            val next = config.copy(endpoint = config.endpoint.trim(), model = config.model.trim(),
                apiKey = config.apiKey.trim(), temperature = config.temperature.trim())
            // Once started, finish publishing the same version to disk and the shared UI.
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    val sealed = SecretBox.device.seal("custom-api:" + next.endpoint, next.apiKey)
                    check(agentPrefs.edit()
                        .putLong(REVISION, expectedRevision + 1)
                        .putString("endpoint", next.endpoint)
                        .putString("model", next.model)
                        .remove("api_key").remove("key_v1").putString("key_v2", sealed)
                        .putString("temperature", next.temperature)
                        .commit())
                }
                customAgent = next
                connectionRevision = expectedRevision + 1
            }
            true
        }

    private fun loadCustomAgent() = CustomAgentConfig(
        endpoint = agentPrefs.getString("endpoint", "").orEmpty(),
        model = agentPrefs.getString("model", "").orEmpty(),
        temperature = agentPrefs.getString("temperature", "0.2").orEmpty().ifBlank { "0.2" },
    )
}

@Composable
internal fun rememberDesktopPrefs(): DesktopPrefs {
    val context = LocalContext.current
    val desktop = remember(context) { DesktopPrefs(context) }
    androidx.compose.runtime.LaunchedEffect(desktop) { desktop.unlockAgent() }
    return desktop
}

internal data class SystemTelemetry(
    val usedRamGb: String,
    val totalRamGb: String,
    val freeStorageGb: String,
    val cores: Int,
    val batteryPct: Int,
    val thermalLabel: String?,
)

internal fun readSystemTelemetry(context: Context, reading: WorkstationReading = WorkstationBudget.read(context)): SystemTelemetry {
    val total = reading.totalBytes
    val used = (total - reading.availableBytes).coerceAtLeast(0L)
    val freeStorage = runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(0L)
    val pct = context.batterySnapshot().batteryPercent()
    fun gb(bytes: Long) = String.format(Locale.US, "%.1f GB", bytes / 1_073_741_824.0)
    return SystemTelemetry(
        usedRamGb = gb(used),
        totalRamGb = gb(total),
        freeStorageGb = gb(freeStorage),
        cores = reading.cores,
        batteryPct = pct,
        thermalLabel = reading.thermal?.label,
    )
}
