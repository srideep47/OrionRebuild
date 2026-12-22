package com.legion.orion.rebuild.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TaskManagerTest {

    @Test
    fun parseProcStat_andComputeCpuPercent() {
        val prev = parseProcStat("cpu  100 0 50 850 0 0 0 0 0 0\ncpu0 50 0 25 425 0 0 0 0")
        val curr = parseProcStat("cpu  160 0 70 970 0 0 0 0 0 0\ncpu0 80 0 35 485 0 0 0 0")
        assertNotNull(prev)
        assertNotNull(curr)
        // total delta = 1200 - 1000 = 200; idle delta = 970 - 850 = 120; busy = 80 / 200 = 40%
        assertEquals(40f, computeCpuPercent(prev, curr)!!, 0.01f)
    }

    @Test
    fun cpuCountersDistinguishUnavailableFromIdleAndExcludeGuestTicks() {
        val before = parseProcStat("cpu\t100 0 50 850 0 0 0 0 25 0")
        val idle = parseProcStat("cpu 100 0 50 950 0 0 0 0 25 0")
        assertEquals(CpuStatSample(1000, 850), before)
        assertEquals(0f, computeCpuPercent(before, idle)!!, 0.01f)
        assertNull(computeCpuPercent(null, idle))
        assertNull(computeCpuPercent(idle, before))
        assertNull(parseProcStat("cpu 100 0 invalid 850"))
        assertEquals(50f, computeProcessCpuPercent(1000, 2000, 1000, 2)!!, 0.01f)
        assertEquals(0f, computeProcessCpuPercent(1000, 1000, 1000, 2)!!, 0.01f)
        assertNull(computeProcessCpuPercent(null, 2000, 1000, 2))
    }

    @Test
    fun parseProcMeminfo_readsTotalAvailableAndSwap() {
        val meminfo = """
            MemTotal:       12000000 kB
            MemFree:         2000000 kB
            MemAvailable:    6000000 kB
            Buffers:          500000 kB
            Cached:          3500000 kB
            SwapTotal:       4000000 kB
            SwapFree:        3000000 kB
        """.trimIndent()
        val parsed = parseProcMeminfo(meminfo)
        assertNotNull(parsed)
        assertEquals(12_000_000L * 1024L, parsed!!.totalBytes)
        assertEquals(6_000_000L * 1024L, parsed.availableBytes)
        assertEquals(6_000_000L * 1024L, parsed.usedBytes)
        assertEquals(50f, parsed.usedPercent, 0.01f)
        assertEquals(4_000_000L * 1024L, parsed.swapTotalBytes)
        assertEquals(3_000_000L * 1024L, parsed.swapFreeBytes)
    }

    @Test
    fun trafficRateRequiresSupportedCountersAndMatchingScope() {
        val before = NetworkSample(1000, 2000, NetworkScope.Orion)
        val after = NetworkSample(3000, 5000, NetworkScope.Orion)
        assertEquals(NetworkSample(1000, 1500, NetworkScope.Orion), after.rateSince(before, 2000))
        assertEquals(NetworkSample(0, 0, NetworkScope.Orion), before.rateSince(before, 2000))
        assertNull(after.rateSince(null, 2000))
        assertNull(before.rateSince(after, 2000))
        assertNull(after.rateSince(before.copy(scope = NetworkScope.Device), 2000))
        assertNull(NetworkSample.fromCounters(-1, 0, NetworkScope.Orion))
    }

    @Test
    fun metricRingBuffer_preservesLatestWindowInOrder() {
        val ring = MetricRingBuffer(capacity = 4)
        listOf(10f, 20f, 30f, 40f, 50f, 60f).forEach { ring.push(it) }
        val out = FloatArray(4)
        val count = ring.copyTo(out)
        assertEquals(4, count)
        assertEquals(30f, out[0], 0.01f)
        assertEquals(40f, out[1], 0.01f)
        assertEquals(50f, out[2], 0.01f)
        assertEquals(60f, out[3], 0.01f)
        assertEquals(60f, ring.latestOrZero(), 0.01f)
    }
}
