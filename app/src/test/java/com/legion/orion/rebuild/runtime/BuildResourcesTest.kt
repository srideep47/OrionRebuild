package com.legion.orion.rebuild.runtime

import com.legion.orion.runtime.buildtools.BuildResources
import org.junit.Assert.assertEquals
import org.junit.Test

class BuildResourcesTest {
    @Test fun sharedAndPowerConstrainedJobsLeaveCpuCapacityAvailable() {
        assertEquals(7, plan().workers)
        assertEquals(4, plan(shared = true).workers)
        assertEquals(2, plan(shared = true, constrained = true).workers)
        assertEquals(1, plan(cores = 1).workers)
    }

    @Test fun limitedAvailableMemoryShrinksWorkersAndHeapTogether() {
        assertEquals(BuildResources(4, 1158), plan(availableMib = 2250))
        assertEquals(BuildResources(2, 512), plan(availableMib = 1280))
        assertEquals(BuildResources(1, 0), plan(availableMib = 500))
    }

    private fun plan(cores: Int = 8, availableMib: Long = 8192, shared: Boolean = false, constrained: Boolean = false) =
        BuildResources.plan(cores, 12_288, availableMib, 512, shared, constrained)
}
