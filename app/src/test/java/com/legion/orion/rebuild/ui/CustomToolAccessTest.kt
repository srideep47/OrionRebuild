package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.workspace.DRIVE_ID
import org.junit.Assert.*
import org.junit.Test

class CustomToolAccessTest {
    @Test fun chatAndDriveNeverOfferProjectExecution() {
        for (ready in listOf(false, true)) for (id in listOf(null, DRIVE_ID)) {
            val access = CustomToolAccess(id, ready)
            assertFalse(access.enabled)
            assertEquals("Tools off", access.status)
            assertNull(access.notice)
        }
    }

    @Test fun sameProjectFollowsRuntimeAvailability() {
        val offline = CustomToolAccess("orbit", false)
        assertFalse(offline.enabled)
        assertEquals("Tools off", offline.status)
        assertTrue(offline.notice!!.contains("Ubuntu"))
        assertTrue(offline.picker.contains("require Ubuntu"))
        assertTrue(offline.guidance.contains("cannot read files"))
        val ready = CustomToolAccess("orbit", true)
        assertTrue(ready.enabled)
        assertEquals("Ask before each tool", ready.status)
        assertNull(ready.notice)
        assertTrue(ready.picker.contains("approved"))
    }
}
