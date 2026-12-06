package com.legion.orion.rebuild.shell

import org.junit.Assert.*
import org.junit.Test

class SplitLayoutTest {
    private val terminal = ShellWindow("a", WindowType.Terminal, "p", "Terminal", jobIds = listOf("live"))
    private val files = ShellWindow("b", WindowType.Files, "p", "Files")
    private val browser = ShellWindow("c", WindowType.Browser, null, "Browser")
    private val state = ShellState(windows = listOf(terminal, files, browser), activeId = browser.id)

    @Test fun enteringAndResizingKeepsBothWindowIdentitiesAndJobs() {
        val split = state.withSplit(listOf("gone", "a", "a", "b", "c"), Float.NaN)
        assertEquals("a", split.activeId)
        assertEquals(listOf(terminal, files), split.splitPanes())
        assertEquals(.5f, split.split!!.fraction, 0f)
        val resized = split.copy(activeId = "b").withSplit(listOf("a", "b"), 1f)
        assertEquals("b", resized.activeId)
        assertEquals(.75f, resized.split!!.fraction, 0f)
        val full = resized.withSplit(emptyList(), .5f)
        assertTrue(full.splitPanes().isEmpty())
        assertEquals(listOf("live"), full.windows.find { it.id == "a" }!!.jobIds)
        assertTrue(full.windows.all { it.open })
    }

    @Test fun homeAndUnrelatedWindowsHideSplitAndClosingAPaneEndsIt() {
        val split = state.withSplit(listOf("a", "b"), .5f)
        assertTrue(split.copy(activeId = null).splitPanes().isEmpty())
        assertTrue(split.copy(activeId = "c").splitPanes().isEmpty())
        val closed = split.copy(windows = listOf(terminal, files.copy(open = false), browser))
        assertTrue(closed.splitPanes().isEmpty())
        assertNull(closed.withSplit(listOf("a", "b"), .5f).split)
    }

    @Test fun batchClosingPreservesBackgroundJobsAndClearsSplits() {
        val split = state.withSplit(listOf("a", "b"), .5f)
        val afterClose = split.closeWindows(setOf("a", "c"))
        assertEquals(2, afterClose.windows.size)
        val closedJobWindow = afterClose.windows.first { it.id == "a" }
        assertFalse(closedJobWindow.open)
        assertEquals(listOf("live"), closedJobWindow.jobIds)
        assertNull(afterClose.windows.find { it.id == "c" })
        assertNull(afterClose.split)
        assertEquals("b", afterClose.activeId)
    }
}
