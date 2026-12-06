package com.legion.orion.rebuild.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TaskManagerTest {

    @Test
    fun parseProcStat_andComputeCpuPercent() {
        val prev = parseProcStat("cpu  100 0 50 850 0 0 0 0 0 0\ncpu0 50 0 25 425 0 0 0 0")
        val curr = parseProcStat("cpu  160 0 70 970 0 0 0 0 0 0\ncpu0 80 0 35 485 0 0 0 0")
        assertNotNull(prev)
        assertNotNull(curr)
        // total delta = 1200 - 1000 = 200; idle delta = 970 - 850 = 120; busy = 80 / 200 = 40%
        assertEquals(40f, computeCpuPercent(prev, curr), 0.01f)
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
    fun parseProcNetDev_skipsLoopbackAndSumsInterfaces() {
        val netDev = """
            Inter-|   Receive                                                |  Transmit
             face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                lo:    1000       10    0    0    0     0          0         0     1000       10    0    0    0     0       0          0
             wlan0:   50000      100    0    0    0     0          0         0    25000       50    0    0    0     0       0          0
              rmnet0: 10000       20    0    0    0     0          0         0     5000       10    0    0    0     0       0          0
        """.trimIndent()
        val sample = parseProcNetDev(netDev)
        assertEquals(60_000L, sample.rxBytes)
        assertEquals(30_000L, sample.txBytes)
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
