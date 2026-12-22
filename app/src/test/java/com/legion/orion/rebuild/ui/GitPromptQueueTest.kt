package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.GitAccount
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GitPromptQueueTest {
    private fun prompt(id: String, local: Boolean = true) = GitAccountPromptState(
        id = id, projectId = id, projectName = id, title = "Review", actionSummary = "git fetch",
        allowLocalFallback = local,
    )

    @Test fun orderedChoicesArePrivateAndCannotBeReplayed() = runBlocking {
        var visible: GitAccountPromptState? = null
        val queue = GitPromptQueue(Dispatchers.Unconfined) { visible = it }
        val first = async(start = CoroutineStart.UNDISPATCHED) { queue.await(prompt("a", false)) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { queue.await(prompt("b")) }
        val local = GitAccountPromptChoice(null)
        val account = GitAccount(label = "Sample", secret = "synthetic-token")
        val choice = GitAccountPromptChoice(account, true)
        assertEquals("a", visible?.id)
        assertEquals(1, visible?.waiting)
        assertFalse(queue.respond("b", choice))
        assertFalse(queue.respond("a", local))
        assertTrue(queue.respond("a", choice))
        assertFalse(queue.respond("a", null))
        assertSame(choice, first.await())
        assertEquals("b", visible?.id)
        assertEquals(0, visible?.waiting)
        assertFalse(visible.toString().contains(account.secret))
        assertTrue(queue.respond("b", local))
        assertSame(local, second.await())
        assertNull(visible)
    }

    @Test fun cancellationRemovesOnlyItsOwnRequest() = runBlocking {
        var visible: GitAccountPromptState? = null
        val queue = GitPromptQueue(Dispatchers.Unconfined) { visible = it }
        val jobs = (1..4).map { id -> async(start = CoroutineStart.UNDISPATCHED) { queue.await(prompt("$id")) } }
        jobs[1].cancelAndJoin()
        assertEquals(2, visible?.waiting)
        assertEquals("1", visible?.id)
        jobs[0].cancelAndJoin()
        assertFalse(queue.respond("1", GitAccountPromptChoice(null)))
        assertEquals("3", visible?.id)
        assertTrue(queue.respond("3", null))
        assertNull(jobs[2].await())
        assertEquals("4", visible?.id)
        jobs[3].cancelAndJoin()
        assertNull(visible)
    }

    @Test fun burstPreservesFifoOrderAcrossManyProjects() = runBlocking {
        var visible: GitAccountPromptState? = null
        val queue = GitPromptQueue(Dispatchers.Unconfined) { visible = it }
        val jobs = List(33) { id -> async(start = CoroutineStart.UNDISPATCHED) { queue.await(prompt("$id")) } }
        for ((index, job) in jobs.withIndex()) {
            assertEquals(index.toString(), visible?.id)
            assertEquals(32 - index, visible?.waiting)
            assertTrue(queue.respond(index.toString(), null))
            assertNull(job.await())
        }
        assertNull(visible)
    }
}
