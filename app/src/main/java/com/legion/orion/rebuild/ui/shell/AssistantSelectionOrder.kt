package com.legion.orion.rebuild.ui.shell

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One ordering domain per desktop preferences file. Reserve on intent, never after slow draft IO. */
internal class AssistantSelectionOrder {
    private val sequence = AtomicLong()
    private val writes = Mutex()

    fun reserve(): Ticket = Ticket(sequence.incrementAndGet())

    inner class Ticket internal constructor(private val version: Long) {
        private val current get() = sequence.get() == version

        /** Only selection writers queue here. Reserving a newer choice never waits for IO.
         * Keep rollback in the same write slot so it cannot undo the next choice. */
        suspend fun persist(
            write: () -> Boolean,
            canPublish: () -> Boolean = { true },
            rollback: () -> Unit = {},
            publish: () -> Unit,
        ): Boolean = withContext(NonCancellable) {
            writes.withLock {
                if (!current || !withContext(Dispatchers.IO) { current && write() }) return@withLock false
                var published = false
                try {
                    if (current && canPublish()) {
                        publish()
                        published = true
                    }
                    published
                } finally {
                    if (!published) withContext(Dispatchers.IO) { rollback() }
                }
            }
        }
    }
}
