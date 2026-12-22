package com.legion.orion.rebuild.ui.shell

import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-local revision shared by settings windows. No plaintext enters the revision or saved state. */
internal class LiveKeyStore(
    private val read: () -> String,
    private val write: (String) -> Unit,
) {
    enum class Status { Empty, Ready, Unavailable }
    private var fingerprint: ByteArray? = null
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    private val state = MutableStateFlow<Revision?>(null)
    val revisions = state.asStateFlow()

    inner class Revision internal constructor(val status: Status) {
        private val invalidated = CompletableDeferred<Unit>()
        fun onInvalidated(stop: () -> Unit) = invalidated.invokeOnCompletion { stop() }
        internal fun revoke() { invalidated.complete(Unit) }

        val current get() = state.value === this
        val canStart get() = current && status == Status.Ready

        // IO thread only. Serialize key resolution and socket creation with replacement/removal.
        fun start(open: (String) -> Unit): Boolean = synchronized(this@LiveKeyStore) {
            if (!canStart) return false
            val token = try { read() } catch (_: Exception) { "" }
            if (token.isBlank() || !MessageDigest.isEqual(fingerprint, digest(token))) {
                publish(Status.Unavailable)
                return false
            }
            open(token)
            true
        }
    }

    private fun publish(status: Status, value: String = ""): Revision {
        invalidate()
        fingerprint = if (status == Status.Ready) digest(value) else null
        return Revision(status).also { state.value = it }
    }

    // Invalidate before writing, even if the write fails. Do not wait for UI recomposition.
    private fun invalidate() {
        val old = state.value ?: return
        state.value = null
        fingerprint = null
        old.revoke()
    }

    private fun verified(value: String) = publish(if (value.isBlank()) Status.Empty else Status.Ready, value)

    @Synchronized fun load(): Revision {
        // A failed SharedPreferences commit may still change its in-memory value.
        // Do not trust that value again until a successful verified update.
        state.value?.let { return it }
        return try { verified(read()) } catch (_: Exception) { publish(Status.Unavailable) }
    }

    @Synchronized fun update(expected: Revision, value: String): Revision? {
        if (expected !== state.value) return null
        invalidate()
        return try {
            write(value)
            check(read() == value)
            verified(value)
        } catch (_: Exception) { publish(Status.Unavailable) }
    }
}
