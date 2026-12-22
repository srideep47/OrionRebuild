package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.ui.theme.FieldCursor
import androidx.compose.ui.text.TextRange
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.archivedAt
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue

// Android parcel strings use UTF-16. Reserve at most 64 KiB of text plus bundle overhead.
internal const val MAX_RESTORE_UNITS = 32 * 1024

/** Retain both editors across rotation. Only the existing typed slot enters Android saved state. */
internal class AssistantEditors(handle: androidx.lifecycle.SavedStateHandle) : androidx.lifecycle.ViewModel() {
    private val typed = mutableStateOf(handle.get<android.os.Bundle>("composer")?.getString("typed").orEmpty())
    val drafts = AssistantDrafts(typed, handle.get<android.os.Bundle>("composer")?.getBoolean("tooLarge") == true)

    init {
        handle.setSavedStateProvider("composer") {
            android.os.Bundle().apply {
                putString("typed", drafts.restorableText())
                if (drafts.oversizedTypedDraft) putBoolean("tooLarge", true)
            }
        }
    }
}

// A retained chat can change under an open review without changing its window ID.
// Ignore presentation changes such as scroll position, title and minimization.
internal data class ChatRoute(val open: Boolean, val archivedAt: Long?, val view: String?, val job: String?)

internal val ShellWindow.chatRoute get() = ChatRoute(open, archivedAt, ui["view"], ui["jobId"])

internal data class DraftDestination(
    val provider: String, val window: String?, val model: String, val endpoint: String,
    val project: String? = null, val connectionRevision: Long? = null,
    val agentBuild: String? = null, val route: ChatRoute? = null, val bindingRevision: Long = 0,
)

internal fun DesktopPrefs.draftDestination(conversation: ShellWindow?): DraftDestination {
    val name = assistantProvider
    val custom = customAgent.takeIf { name == "Orion" }
    return DraftDestination(name, conversation?.id, custom?.model.orEmpty(), custom?.endpoint.orEmpty(),
        conversation?.assistantProjectId, if (custom != null) connectionRevision else null,
        conversation?.ui?.get("agentBuild"), conversation?.chatRoute, conversation?.let(::bindingRevision) ?: 0)
}

internal fun DesktopPrefs.draftDestination(shell: ShellState): DraftDestination =
    draftDestination(shell.assistantHistory(assistantProvider).assistantConversation(assistantSelection(assistantProvider)))

internal enum class StageResult { Saved, Changed, Unconfirmed }

/** Bind a receipt to the actual destination after the new window has an ID. */
internal class StageReceipt(private val complete: (StageResult, DraftDestination?) -> Unit) : (Boolean) -> Unit {
    private var target: DraftDestination? = null

    fun bind(destination: DraftDestination): StageReceipt {
        check(target == null && destination.window != null)
        target = destination
        return this
    }

    override fun invoke(saved: Boolean) = finish(if (saved) StageResult.Saved else StageResult.Unconfirmed)
    fun finish(result: StageResult) = complete(result, target)
}

internal fun DraftDestination.recoveryWindow(shell: ShellState): ShellWindow? =
    shell.assistantHistory(provider).singleOrNull {
        it.id == window && it.assistantProjectId == project && it.ui["agentBuild"] == agentBuild
    }

internal class DestinationReview(
    val text: String, val prompt: String, val origin: DraftDestination?,
    val destination: DraftDestination, val existing: Boolean, val command: Boolean = false,
) {
    fun current(query: String, target: DraftDestination): Boolean =
        query == text && prompt.isNotBlank() && target == destination && (!existing || target.window != null)
}

internal sealed interface VoiceDecision {
    data object Opened : VoiceDecision
    data object Busy : VoiceDecision
    data object Full : VoiceDecision
    data object Changed : VoiceDecision
    class Choice(val old: String, val incoming: String, val target: DraftDestination, val ticket: Any,
                 val live: LiveDraft? = null) : VoiceDecision
}

/** Keep the two editors distinct, including their in-flight callbacks. Speech stays in memory. */
internal class AssistantDrafts(private val typed: MutableState<String>, sizeWarning: Boolean = false) {
    var searchReview by mutableStateOf<AssistantSearchReview?>(null)
    var omittedOnRestore by mutableStateOf(sizeWarning)
        private set
    val oversizedTypedDraft get() = !dictated && typed.value.length > MAX_RESTORE_UNITS

    // Memory only. Retain picker state across rotation without saving prompts, filters or callbacks.
    var projectPicker by mutableStateOf<ProjectPicker?>(null)
    var projectReview by mutableStateOf<ProjectDraft?>(null, referentialEqualityPolicy())

    fun clearProjectFlow() {
        projectPicker = null
        projectReview = null
    }

    fun takeProjectReview(expected: ProjectDraft): Boolean {
        if (projectReview !== expected) return false
        projectReview = null
        return true
    }

    // Keep the original in its editor until the new chat and encrypted text are durable.
    // The receipt must never clear a later edit, even if the text happens to match again.
    private var pendingStage by mutableStateOf<Any?>(null)
    val staging get() = pendingStage != null
    // Keep a failed receipt visible after the destination window takes focus. No text is copied.
    // Both slots can contain independent Live drafts. Track the receipt per slot, not per input type.
    private data class Issue(val target: DraftDestination, val result: StageResult)
    private var issue by mutableStateOf<Issue?>(null)
    private var otherFailure: Issue? = null
    val failedDestination get() = issue?.target
    val savedBeforeChange get() = issue?.result == StageResult.Changed
    val unconfirmed get() = issue?.result == StageResult.Unconfirmed

    fun tryStage(destination: DraftDestination, start: (StageReceipt) -> Boolean): Boolean {
        if (staging || current.value.isBlank()) return false
        val token = Any()
        pendingStage = token
        val source = current
        val submitted = source.value
        val receipt = StageReceipt { result, target ->
            if (pendingStage === token) {
                pendingStage = null
                if (current === source && source.value == submitted) {
                    if (result == StageResult.Saved) edit(source, "", destination)
                    else issue = Issue(target ?: destination.copy(window = null, route = null, bindingRevision = 0), result)
                }
            }
        }
        var accepted = false
        try {
            accepted = start(receipt)
            return accepted
        } finally {
            // A rejected request never attempted storage.
            if (!accepted && pendingStage === token) pendingStage = null
        }
    }

    var handoff by mutableStateOf<HandoffRequest?>(null)
        private set

    fun beginHandoff(source: ShellWindow, endpoint: DraftEndpoint) {
        if (handoff?.saving == true) return
        handoff?.clear()
        handoff = HandoffRequest(source, endpoint)
    }

    fun renewHandoff(request: HandoffRequest, endpoint: DraftEndpoint) {
        if (handoff !== request || request.saving) return
        handoff = request.renew(endpoint)
        request.clear()
    }

    fun endHandoff(request: HandoffRequest) {
        if (handoff !== request || request.saving) return
        handoff = null
        request.clear()
    }

    // A confirmation belongs to this editor and this review, even if the user retypes identical text.
    private var reviewTicket: Any? = null
    var current by mutableStateOf(typed, referentialEqualityPolicy())
        private set
    private var other by mutableStateOf<MutableState<String>?>(null, referentialEqualityPolicy())
    val hasOther get() = !other?.value.isNullOrEmpty()
    var origin by mutableStateOf<DraftDestination?>(null)
        private set
    var cursor = FieldCursor()
        private set
    private var otherCursor: FieldCursor? = null
    private var otherOrigin: DraftDestination? = null
    val voiceDraft get() = current !== typed
    private var dictated by mutableStateOf(false)
    val temporary get() = voiceDraft || dictated

    // Never restore a partial command after removing spoken words. A mixed draft
    // remains in the activity ViewModel until cleared, just like a Live draft.
    fun restorableText(): String = if (dictated || oversizedTypedDraft) "" else typed.value

    // The recognizer may finish after a provider change or editor swap.
    fun beginDictation(editor: MutableState<String>, target: DraftDestination): (String) -> Unit =
        { words -> appendDictation(editor, words, target) }

    fun appendDictation(editor: MutableState<String>, words: String, target: DraftDestination) {
        if (editor !== current || words.isBlank()) return
        // New typing may have started in a different chat while recognition was pending.
        // Neither destination alone can authorize this combined prompt.
        if (editor.value.isNotBlank() && origin != target) origin = null
        if (editor === typed) dictated = true
        edit(editor, (editor.value.trimEnd() + " " + words.trim()).trimStart(), target)
    }

    fun needsReview(destination: DraftDestination) = origin != destination

    // A key can arrive at the activity or dialog after the field was composed.
    // A stale field must not overwrite the newer selection and text on first focus.
    var openingRevision by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    fun typeDuringOpen(editor: MutableState<String>, code: Int, destination: () -> DraftDestination): Boolean {
        if (editor !== current || code <= 0 || !Character.isValidCodePoint(code) ||
            Character.isISOControl(code) || code in 0xD800..0xDFFF) return false
        val target = origin ?: destination()
        val range = cursor.forText(editor.value)
        val inserted = String(Character.toChars(code))
        edit(editor, editor.value.replaceRange(range.min, range.max, inserted), target)
        cursor.range = TextRange(range.min + inserted.length)
        openingRevision++
        return true
    }

    // Search is only a shortcut into a blank composer. Never replace, submit or
    // rebind a pending draft, even if its contents changed just before the tap.
    fun offerSearch(text: String, target: DraftDestination) {
        if (text.isNotBlank() && current.value.isEmpty() && !staging && !temporary) edit(current, text, target)
    }

    fun edit(editor: MutableState<String>, text: String, target: DraftDestination) {
        if (editor !== current) return
        if (editor.value != text) {
            issue = null
            pendingStage = null
            reviewTicket = null
            clearProjectFlow()
        }
        if (editor === typed) {
            omittedOnRestore = false
            if (text.isBlank()) dictated = false
        }
        if (text.isBlank()) origin = null
        else if (current.value.isBlank()) origin = target
        cursor.range = null
        current.value = text
    }

    fun reviewLive(live: LiveDraft, target: DraftDestination, choice: VoiceDecision.Choice?, open: () -> Boolean) =
        reviewInput(live.text.trim(), target, choice, live, open)

    fun review(text: String, target: DraftDestination, choice: VoiceDecision.Choice?, open: () -> Boolean) =
        reviewInput(text, target, choice, null, open)

    private fun reviewInput(text: String, target: DraftDestination, choice: VoiceDecision.Choice?,
                            live: LiveDraft?, open: () -> Boolean): VoiceDecision {
        if (choice != null && choice.ticket !== reviewTicket) return VoiceDecision.Changed
        reviewTicket = null
        // A replacement call or clear can produce identical words. Authorize one exact snapshot.
        if (live?.full == true || (choice != null && choice.live !== live)) return VoiceDecision.Changed
        if (text.isBlank()) return VoiceDecision.Busy
        val previous = current.value
        if (choice != null && (choice.old != previous ||
                choice.target != target || choice.incoming != text))
            return VoiceDecision.Changed
        if (previous.isNotEmpty() && hasOther) return VoiceDecision.Full
        if (previous.isNotEmpty() && choice == null) return VoiceDecision.Choice(previous, text, target,
            Any().also { reviewTicket = it }, live)
        if (!open()) return VoiceDecision.Busy
        pendingStage = null
        clearProjectFlow()
        if (previous.isNotEmpty()) {
            other = current
            otherFailure = issue
            otherOrigin = origin
            otherCursor = cursor
        }
        // An unknown or changed origin must reach the normal destination review before Run.
        origin = if (live == null) target else live.origin
        cursor = FieldCursor()
        issue = null
        current = mutableStateOf(text)
        return VoiceDecision.Opened
    }

    fun switch() {
        val next = other?.takeIf { it.value.isNotEmpty() } ?: return
        reviewTicket = null
        pendingStage = null
        clearProjectFlow()
        other = current.takeIf { it.value.isNotEmpty() }
        val nextCursor = otherCursor
        otherCursor = if (other == null) null else cursor
        cursor = nextCursor ?: FieldCursor()
        val nextFailure = otherFailure
        otherFailure = if (other == null) null else issue
        issue = nextFailure
        val nextOrigin = otherOrigin
        otherOrigin = if (other == null) null else origin
        origin = nextOrigin
        current = next
    }

    fun resetEmpty() {
        if (current.value.isEmpty() && !hasOther && typed.value.isEmpty()) {
            cursor.range = null
            otherCursor = null
            current = typed
            other = null
            origin = null
            otherOrigin = null
            issue = null
            otherFailure = null
        }
    }
}
