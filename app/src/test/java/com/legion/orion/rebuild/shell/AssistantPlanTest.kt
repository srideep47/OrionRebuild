package com.legion.orion.rebuild.shell

import org.junit.Assert.*
import org.junit.Test

class AssistantPlanTest {
    private val plan = AssistantPlan.of("Ship the shop", listOf("Create it", "Test it", "Publish it"), 1)

    @Test fun `a saved plan comes back exactly`() {
        val moved = plan.mark(1, PlanStep.DONE, "in Projects/Shop", 2).mark(2, PlanStep.STARTED, "", 3)
        assertEquals(moved, AssistantPlan.read(moved.json().toString()))
        assertEquals(1, moved.done)
        assertEquals(1, moved.next)
        assertFalse(moved.finished)
    }

    @Test fun `a finished step is never started again`() {
        val moved = plan.mark(1, PlanStep.DONE, "", 2)
        assertThrows(IllegalArgumentException::class.java) { moved.mark(1, PlanStep.STARTED, "", 3) }
        assertThrows(IllegalArgumentException::class.java) { moved.mark(4, PlanStep.DONE, "", 3) }
    }

    @Test fun `broken or empty plans are refused`() {
        assertNull(AssistantPlan.read(null))
        assertNull(AssistantPlan.read("{"))
        assertNull(AssistantPlan.read("""{"goal":"x","steps":[]}"""))
        assertThrows(IllegalArgumentException::class.java) { AssistantPlan.of("x", emptyList(), 0) }
        assertThrows(IllegalArgumentException::class.java) { AssistantPlan.of(" ", listOf("a"), 0) }
    }
}
