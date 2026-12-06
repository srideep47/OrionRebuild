package com.legion.orion.rebuild.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopGeometryTest {
    @Test
    fun floatingWindowsStayReachableWhenTheDisplayOrKeyboardChanges() {
        val desktop = DesktopArea(1920f, 1080f)
        val saved = desktop.save(DesktopBounds(1100f, 500f, 820f, 580f))
        val displays = listOf(
            DesktopArea(360f, 750f), DesktopArea(240f, 140f), DesktopArea(750f, 360f),
            DesktopArea(1024f, 768f), DesktopArea(2380f, 740f), desktop,
        )
        for (area in displays) {
            val bounds = area.floating(saved)
            assertTrue(bounds.x >= 0 && bounds.y >= 0)
            assertEquals(area.width, bounds.x + bounds.width, .001f)
            assertEquals(area.height, bounds.y + bounds.height, .001f)
        }
        assertEquals(820f, desktop.floating(saved).width, .001f)
        assertEquals(580f, desktop.floating(saved).height, .001f)
    }

    @Test
    fun supportsExistingPixelIndependentBoundsAndInvalidStoredValues() {
        val desktop = DesktopArea(740f, 500f)
        val old = mapOf("x" to "120", "y" to "400", "w" to "420", "h" to "320")
        assertEquals(DesktopBounds(120f, 180f, 420f, 320f), desktop.floating(old))
        assertEquals(desktop.floating(emptyMap()), desktop.floating(mapOf("widthShare" to "NaN", "x" to "Infinity")))
    }

    @Test
    fun bothSplitAxesFillTheAvailableAreaAndRespectThePaneMinimum() {
        val tall = DesktopArea(360f, 800f)
        val topShare = tall.splitShare(stacked = true, fraction = .8f)
        val top = tall.tile(stacked = true, first = true, topShare)
        val bottom = tall.tile(stacked = true, first = false, topShare)
        assertEquals(top.height, bottom.y, .001f)
        assertEquals(tall.height, top.height + bottom.height, .001f)
        assertEquals(184f, bottom.height, .001f)

        val wide = DesktopArea(1500f, 540f)
        val leftShare = wide.splitShare(stacked = false, fraction = .63f)
        val left = wide.tile(stacked = false, first = true, leftShare)
        val right = wide.tile(stacked = false, first = false, leftShare)
        assertEquals(left.width, right.x, .001f)
        assertEquals(wide.width, left.width + right.width, .001f)
        assertEquals(945f, left.width, .001f)
        assertEquals(.5f, DesktopArea(320f, 160f).splitShare(stacked = false, fraction = .8f), .001f)
    }
}
