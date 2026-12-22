package com.legion.orion.rebuild.ui

import org.junit.Assert.*
import org.junit.Test

class ApprovalGuardTest {
    private var time = 10L
    private val guard = ApprovalGuard({ time }, 300L)
    private val always = PermissionOption("persistent", "Trust this tool", "allow_always")
    private val once = PermissionOption("yes", "Allow once", "allow_once")
    private val first = PermissionItem("first", "Orbit", listOf(always, once))
    private val answers = mutableListOf<String>()
    private val send: (String) -> Unit = { answers += it }

    @Test fun persistentDecisionRequiresExactReviewAndSeparateTap() {
        guard.attach(first)
        guard.select(first, always, send)
        val review = checkNotNull(guard.review)
        guard.confirm(first, review, send)
        guard.select(first, once, send)
        assertTrue(answers.isEmpty())
        time += 300
        guard.confirm(first, review, send)
        guard.confirm(first, review, send)
        guard.select(first, once, send)
        assertEquals(listOf(always.id), answers)
    }

    @Test fun lateCancelAndLateConfirmCannotAffectNewChoice() {
        guard.attach(first)
        guard.select(first, always, send)
        val old = checkNotNull(guard.review)
        guard.cancel(old)
        guard.select(first, always, send)
        val next = checkNotNull(guard.review)
        time += 400
        guard.cancel(old)
        guard.confirm(first, old, send)
        assertSame(next, guard.review)
        guard.detach(first)
        guard.attach(first.copy())
        guard.confirm(first, next, send)
        guard.select(first, once, send)
        assertTrue(answers.isEmpty())
    }

    @Test fun doubleTapCannotApproveSecondPrompt() {
        guard.attach(first)
        guard.select(first, once, send)
        val second = first.copy(key = "second")
        guard.attach(second)
        time += 299
        guard.select(second, once, send)
        assertEquals(listOf(once.id), answers)
        time++
        guard.select(second, once, send)
        assertEquals(listOf(once.id, once.id), answers)
    }

    @Test fun unknownAndAlwaysDenyOptionsRequireReview() {
        for (kind in listOf("reject_always", "provider_specific")) {
            val option = always.copy(kind = kind)
            val card = first.copy(options = listOf(option))
            guard.attach(card)
            guard.select(card, always, send)
            assertNull(guard.review)
            guard.select(card, option, send)
            assertEquals(option, guard.review?.option)
            guard.detach(card)
        }
        assertTrue(answers.isEmpty())
    }
}
