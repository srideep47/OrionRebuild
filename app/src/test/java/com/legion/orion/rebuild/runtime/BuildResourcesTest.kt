package com.legion.orion.rebuild.runtime

import com.legion.orion.runtime.buildtools.BuildResources
import com.legion.orion.runtime.buildtools.WorkstationProfile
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

    @Test fun activeToolsShareWorkersAndLeaveExplicitArgumentsAlone() {
        val budget = BuildResources.plan(8, 8192, 8192, 512, true, false, workloads = 3)
        assertEquals(2, budget.workers)
        assertEquals(1, BuildResources.plan(8, 8192, 1800, 512, true, false, workloads = 4).workers)
        assertEquals(listOf("ORION_BUILD_WORKERS=2", "MAKEFLAGS=-j2", "CMAKE_BUILD_PARALLEL_LEVEL=2",
            "CARGO_BUILD_JOBS=2", "GOMAXPROCS=2"), budget.toolEnvironment())
    }

    @Test fun profilesMatchOnlyTestedHardwareAndRespectCurrentCapacity() {
        assertEquals(WorkstationProfile.Magic7Pro, WorkstationProfile.identify("PTP-N49", "HNPTPX"))
        assertEquals(WorkstationProfile.RedmiNote14Pro, WorkstationProfile.identify("24090RA29I", ""))
        assertEquals(WorkstationProfile.Automatic, WorkstationProfile.identify("Other", "other"))
        for (profile in listOf(WorkstationProfile.Magic7Pro, WorkstationProfile.RedmiNote14Pro)) {
            fun capacity(shared: Boolean = false, hot: Boolean = false, severe: Boolean = false,
                         free: Long = 4500, cores: Int = 8, jobs: Int = 1) =
                BuildResources.plan(cores, 11237, free, 512, shared, hot, jobs, profile, severe).workers
            assertEquals(8, capacity())
            assertEquals(if (profile == WorkstationProfile.Magic7Pro) 6 else 4, capacity(shared = true))
            assertEquals(4, capacity(shared = true, jobs = 2))
            assertEquals(2, capacity(hot = true))
            assertEquals(1, capacity(severe = true))
            assertEquals(2, capacity(free = 1280))
            assertEquals(3, capacity(cores = 3))
        }
    }

    private fun plan(cores: Int = 8, availableMib: Long = 8192, shared: Boolean = false, constrained: Boolean = false) =
        BuildResources.plan(cores, 12_288, availableMib, 512, shared, constrained)
}
