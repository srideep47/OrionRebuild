package com.legion.orion.rebuild.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Only explicitly reviewed user speech can cross into the regular assistant composer. */
// Identity matters even if a user clears and repeats exactly the same words.
internal class LiveDraft(
    val text: String = "",
    val full: Boolean = false,
    val origin: DraftDestination? = null,
) {
    companion object {
        const val LIMIT = 8192
        private const val WARN_AT = 1024
    }

    // Android text fields and the existing cap both measure UTF-16 units.
    val remaining get() = if (full) 0 else (LIMIT - text.length).coerceAtLeast(0)
    val warning: String? get() = when {
        full -> null
        remaining == 0 -> "At limit. Review before speaking more."
        remaining <= WARN_AT -> "Review soon. $remaining left."
        else -> null
    }

    fun append(fragment: String): LiveDraft = when {
        full || fragment.isEmpty() -> this
        fragment.length > remaining -> LiveDraft(full = true)
        else -> LiveDraft(text + fragment, origin = origin)
    }
}

/** One per call. Only capture() runs on the socket thread. Delivery and controls run on Main. */
internal class LiveInput(origin: DraftDestination? = null, private val valid: () -> Boolean = { true }) {
    private var closed = false
    @Volatile private var epoch: Any? = Any()
    var draft by mutableStateOf(LiveDraft(origin = origin), androidx.compose.runtime.referentialEqualityPolicy())
        private set

    fun capture(fragment: String): (() -> Unit)? {
        val ticket = epoch ?: return null
        return { if (ticket === epoch && valid()) draft = draft.append(fragment) }
    }

    fun mute(value: Boolean) {
        if (!closed) epoch = if (value) null else Any()
    }

    fun clear(origin: DraftDestination? = null) {
        if (epoch != null) epoch = Any()
        draft = LiveDraft(origin = origin)
    }

    fun finish(interrupted: Boolean): LiveDraft? {
        closed = true
        epoch = null
        val prior = draft
        clear()
        return prior.takeIf { interrupted && !it.full && it.text.isNotBlank() }
    }
}
