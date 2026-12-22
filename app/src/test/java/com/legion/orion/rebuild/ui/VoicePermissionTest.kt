package com.legion.orion.rebuild.ui

import org.junit.Assert.*
import org.junit.Test

class VoicePermissionTest {
    private val request = VoicePermission<String>()

    @Test fun cancelledCameraResultCannotAuthorizeAnotherSource() {
        assertTrue(request.request("front") {})
        request.cancel()
        assertFalse(request.pending)
        assertFalse(request.request("rear") { fail("overlapping launch") })
        assertNull(request.finish())
        assertTrue(request.request("rear") {})
        assertEquals("rear", request.finish())
        assertNull(request.finish())
    }

    @Test fun duplicateCannotReplaceActiveRequest() {
        request.request("first") {}
        assertFalse(request.request("second") { fail() })
        assertEquals("first", request.finish())
    }

    @Test fun immediateResultDoesNotLeaveInputReserved() {
        assertTrue(request.request("mic") { assertEquals("mic", request.finish()) })
        assertFalse(request.inFlight)
        assertFalse(request.pending)
    }

    @Test fun detachedLauncherAllowsRetry() {
        assertFalse(request.request("stopped") { error("not registered") })
        assertNull(request.finish())
        assertTrue(request.request("retry") {})
    }
}
