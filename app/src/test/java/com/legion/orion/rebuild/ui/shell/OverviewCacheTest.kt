package com.legion.orion.rebuild.ui.shell

import com.legion.orion.runtime.buildtools.WorkstationProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewCacheTest {
    @Test fun onlyIdleLargeGridsOnMeasuredPhones() {
        for (model in listOf("PTP-N49", "24090RA29I")) {
            val profile = WorkstationProfile.identify(model, "")
            assertTrue(OverviewCache.eligible(profile, 15, true))
            assertFalse(OverviewCache.eligible(profile, 11, true))
            assertFalse(OverviewCache.eligible(profile, 33, false))
        }
        assertFalse(OverviewCache.eligible(WorkstationProfile.Automatic, 33, true))
    }

    @Test fun limitExtraSurfaceAndKeepSystemReserve() {
        assertTrue(OverviewCache.fits(1280f, 2800f))
        assertFalse(OverviewCache.fits(3840f, 2160f))
        val gib = 1024L * 1024 * 1024
        assertTrue(OverviewCache.hasRoom(false, false, 2 * gib, gib))
        assertFalse(OverviewCache.hasRoom(false, false, 2 * gib - 1, gib))
        assertFalse(OverviewCache.hasRoom(false, true, 2 * gib, gib))
        assertFalse(OverviewCache.hasRoom(true, false, 2 * gib, gib))
    }
}
