package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.runtime.DeviceHeat
import com.legion.orion.rebuild.runtime.WorkstationReading
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.runtime.buildtools.WorkstationProfile
import org.junit.Assert.*
import org.junit.Test

class AssistantBudgetTest {
    private val mib = 1024L * 1024
    private val device = WorkstationReading(WorkstationProfile.Magic7Pro, 8,
        11237 * mib, 5500 * mib, 200 * mib, false, false, null)
    private val build = ShellJob("build", "one", null, JobKind.Build, "APK", "private",
        OrionJobState.Running, 1, 1)
    private val preview = ShellWindow("tab", WindowType.Preview, null, "private")

    @Test fun estimatesMatchRegisteredBuildForBothPhoneProfiles() {
        for (profile in WorkstationProfile.entries) {
            val reading = device.copy(profile = profile)
            for (count in 0..6) {
                val jobs = List(count) { build.copy(id = "job" + it, kind = JobKind.Agent) }
                val before = ShellState(jobs = jobs)
                val after = before.copy(jobs = jobs + build)
                assertEquals(reading.limits(after), reading.limits(before, additionalBuild = true))
                assertFalse(reading.buildEstimate(before).contains("private"))
            }
        }
    }

    @Test fun sharedAndMinimizedPreviewsUseRealPolicy() {
        val shared = ShellState(windows = listOf(preview))
        assertTrue(device.buildEstimate(shared).contains("6 workers"))
        assertTrue(device.buildEstimate(shared).contains("shared desktop"))
        val redmi = device.copy(profile = WorkstationProfile.RedmiNote14Pro)
        assertTrue(redmi.buildEstimate(shared).contains("4 workers"))
        val hidden = shared.copy(windows = listOf(preview.copy(ui = mapOf("min" to "1"))))
        assertTrue(redmi.buildEstimate(hidden).contains("8 workers"))
        val busy = hidden.copy(jobs = listOf(build.copy(kind = JobKind.Vm)))
        assertTrue(redmi.buildEstimate(busy).contains("concurrent workloads"))
        assertTrue(device.copy(profile = WorkstationProfile.Automatic).buildEstimate(hidden).contains("one core reserved"))
    }

    @Test fun heatBatteryAndMemoryExposeTheEffectiveLimits() {
        val shell = ShellState()
        val saver = device.copy(powerSaver = true).buildEstimate(shell)
        assertTrue(saver.contains("2 workers") && saver.contains("battery saver"))
        val warm = device.copy(thermal = DeviceHeat.Moderate).buildEstimate(shell)
        assertTrue(warm.contains("2 workers") && warm.contains("heat"))
        val hot = device.copy(thermal = DeviceHeat.Severe).buildEstimate(shell)
        assertTrue(hot.contains("1 worker") && hot.contains("severe heat"))
        assertTrue(device.copy(lowMemory = true).buildEstimate(shell).contains("Android low memory"))
        val minimum = device.copy(availableBytes = 1280 * mib)
        val exact = minimum.buildEstimate(shell)
        assertTrue(exact.contains("2 workers") && exact.contains("512 MiB") && exact.contains("available RAM"))
        val below = minimum.copy(availableBytes = 1279 * mib).buildEstimate(shell)
        assertTrue(below.contains("APK build blocked") && below.contains("511 MiB"))
        val busy = shell.copy(jobs = listOf(build, build.copy(id = "two")))
        assertEquals(below, minimum.copy(availableBytes = 1279 * mib).buildEstimate(busy))
    }

    @Test fun exactBudgetRequestsStayLocal() {
        assertEquals(DeviceAction.Status, deviceAction("Orion, please show build budget."))
        assertEquals(DeviceAction.Status, deviceAction("Build budget"))
        assertNull(deviceAction("build budget and install"))
    }
}
