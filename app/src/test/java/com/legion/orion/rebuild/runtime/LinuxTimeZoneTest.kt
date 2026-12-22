package com.legion.orion.rebuild.runtime

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.SimpleTimeZone
import java.util.TimeZone

class LinuxTimeZoneTest {
    private val ubuntu = setOf("Asia/Kolkata", "Europe/London")

    @Test fun usesTheNameUbuntuKnows() {
        assertEquals("Europe/London", linuxTimeZone(TimeZone.getTimeZone("Europe/London"), 0, ubuntu::contains))
        assertEquals("Asia/Kolkata", linuxTimeZone(SimpleTimeZone(19_800_000, "Asia/Calcutta"), 0, ubuntu::contains))
    }

    @Test fun anUnknownZoneKeepsItsOffset() {
        assertEquals("<+0530>-05:30", linuxTimeZone(SimpleTimeZone(19_800_000, "Phone/East"), 0, ubuntu::contains))
        assertEquals("<-0330>03:30", linuxTimeZone(SimpleTimeZone(-12_600_000, "Phone/West"), 0, ubuntu::contains))
    }
}
