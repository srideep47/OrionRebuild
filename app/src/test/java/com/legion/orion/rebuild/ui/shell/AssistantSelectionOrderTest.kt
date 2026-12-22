package com.legion.orion.rebuild.ui.shell

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AssistantSelectionOrderTest {
    @Test fun delayedDraftCannotReplaceNewSelection() = runBlocking {
        val order = AssistantSelectionOrder()
        val draft = order.reserve()
        val choice = order.reserve()
        var selected = ""
        assertTrue(choice.persist({ true }) { selected = "new" })
        assertFalse(draft.persist({ error("stale write") }) { fail() })
        assertEquals("new", selected)
    }

    @Test fun newerChoiceWinsWhileOldCommitRunsOnWorker() = runBlocking {
        val caller = Thread.currentThread()
        val order = AssistantSelectionOrder()
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val writes = mutableListOf<String>()
        val older = order.reserve()
        val first = async {
            older.persist({
                assertNotSame(caller, Thread.currentThread())
                started.complete(Unit)
                check(release.await(10, TimeUnit.SECONDS))
                writes += "old"
                true
            }) { error("stale publish") }
        }
        withTimeout(5000) { started.await() }
        val newer = order.reserve()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            newer.persist({ writes += "new"; true }) {
                assertSame(caller, Thread.currentThread())
                writes += "published"
            }
        }
        release.countDown()
        assertFalse(first.await())
        assertTrue(second.await())
        assertEquals(listOf("old", "new", "published"), writes)
    }

    @Test fun failedWritesCannotPublishOrBlockLaterRequests() = runBlocking {
        val order = AssistantSelectionOrder()
        assertFalse(order.reserve().persist({ false }) { fail() })
        assertTrue(order.reserve().persist({ true }) {})
    }

    @Test fun invalidCommitIsUndoneBeforeNewerChoiceRuns() = runBlocking {
        val order = AssistantSelectionOrder()
        val caller = Thread.currentThread()
        val events = mutableListOf<String>()
        val restoring = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val old = order.reserve()
        val first = async {
            old.persist({ events += "commit"; true }, canPublish = {
                assertSame(caller, Thread.currentThread())
                false
            }, rollback = {
                assertNotSame(caller, Thread.currentThread())
                restoring.complete(Unit)
                check(release.await(10, TimeUnit.SECONDS))
                events += "restore"
            }) { error("stale publish") }
        }
        withTimeout(5000) { restoring.await() }
        val fresh = order.reserve()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            fresh.persist({ events += "new"; true }) { events += "published" }
        }
        release.countDown()
        assertFalse(first.await())
        assertTrue(second.await())
        assertEquals(listOf("commit", "restore", "new", "published"), events)
    }

    @Test fun supersededCommitCannotLeakIntoProviderOnlyPick() = runBlocking {
        val order = AssistantSelectionOrder()
        var disk = "original"
        lateinit var next: AssistantSelectionOrder.Ticket
        assertFalse(order.reserve().persist({
            disk = "stale"
            next = order.reserve()
            true
        }, rollback = { disk = "original" }) { fail() })
        assertTrue(next.persist({ true }) { assertEquals("original", disk) })
    }
}
