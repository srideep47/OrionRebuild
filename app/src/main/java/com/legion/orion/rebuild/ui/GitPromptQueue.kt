package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.GitAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The account snapshot belongs only to the waiting operation. Never put it in the prompt or job.
internal class GitAccountPromptChoice(
    val account: GitAccount?,
    val remember: Boolean = false,
) {
    val useLocalFallback get() = account == null
}

/** UI callbacks and queue mutations share Main. A cancelled caller removes only its own entry. */
internal class GitPromptQueue(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val show: (GitAccountPromptState?) -> Unit,
) {
    private class Request(val prompt: GitAccountPromptState) {
        val reply = CompletableDeferred<GitAccountPromptChoice?>()
    }

    private val pending = LinkedHashMap<String, Request>()

    private fun publish() {
        show(pending.values.firstOrNull()?.prompt?.copy(waiting = pending.size - 1))
    }

    suspend fun await(prompt: GitAccountPromptState): GitAccountPromptChoice? = withContext(dispatcher) {
        check(prompt.id !in pending)
        val request = Request(prompt)
        pending[prompt.id] = request
        try {
            publish()
            request.reply.await()
        } finally {
            if (pending[prompt.id] === request) {
                pending.remove(prompt.id)
                publish()
            }
        }
    }

    // Called by the visible sheet only. Retired and queued IDs must never resolve another request.
    fun respond(id: String, choice: GitAccountPromptChoice?): Boolean {
        val first = pending.values.firstOrNull() ?: return false
        if (first.prompt.id != id || (choice?.useLocalFallback == true && !first.prompt.allowLocalFallback)) return false
        pending.remove(id)
        publish()
        return first.reply.complete(choice)
    }
}
