package com.legion.orion.rebuild.ui.shell

import java.util.concurrent.Semaphore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal class ScreenCopyFailure(message: String) : Exception(message)

/** Allow a replacement capture while one retired copy is still owned by Android. */
internal class ScreenCopyBudget {
    private val slots = Semaphore(2)

    fun <T> allocate(create: () -> T, recycle: (T) -> Unit): ScreenCopyTarget<T> {
        if (!slots.tryAcquire()) throw ScreenCopyFailure("Previous screen copies are still pending.")
        try {
            return ScreenCopyTarget(create()) {
                try { recycle(it) } finally { slots.release() }
            }
        } catch (failure: Throwable) {
            slots.release()
            throw failure
        }
    }
}

/** PixelCopy cannot cancel a submitted write. Only its matching callback returns the buffer. */
internal class ScreenCopyTarget<T>(val value: T, private val recycle: (T) -> Unit) : AutoCloseable {
    private var retired = false
    private var writing: CompletableDeferred<Int>? = null

    suspend fun copy(timeoutMs: Long, request: (T, (Int) -> Unit) -> Unit): Int {
        currentCoroutineContext().ensureActive()
        val ticket = CompletableDeferred<Int>()
        synchronized(this) {
            check(!retired && writing == null)
            writing = ticket
        }
        try {
            request(value) { result -> complete(ticket, result) }
        } catch (failure: Throwable) {
            // A synchronously rejected request never transferred ownership to Android.
            complete(ticket, -1)
            throw failure
        }
        return withTimeoutOrNull(timeoutMs) { ticket.await() }
            ?: throw ScreenCopyFailure("Screen capture timed out.")
    }

    private fun complete(ticket: CompletableDeferred<Int>, result: Int) {
        val release = synchronized(this) {
            if (writing !== ticket) return
            writing = null
            retired
        }
        if (release) recycle(value)
        ticket.complete(result)
    }

    override fun close() {
        val release = synchronized(this) {
            if (retired) return
            retired = true
            writing == null
        }
        if (release) recycle(value)
    }
}
