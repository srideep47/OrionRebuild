package com.legion.orion.rebuild.ui.shell

import androidx.compose.ui.graphics.Color
import com.legion.orion.rebuild.ui.parseUnifiedDiff
import com.legion.orion.rebuild.ui.theme.OrionColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class DesktopRedesignTest {

    @Test
    fun keyboardLeavesOnlyTheUnfocusedPaneInACompactStrip() {
        val area = DesktopArea(360f, 450f)

        assertEquals(DesktopBounds(0f, 0f, 360f, 408f), area.keyboardTile(first = true, focused = true))
        assertEquals(DesktopBounds(0f, 408f, 360f, 42f), area.keyboardTile(first = false, focused = false))
        assertEquals(DesktopBounds(0f, 0f, 360f, 42f), area.keyboardTile(first = true, focused = false))
        assertEquals(DesktopBounds(0f, 42f, 360f, 408f), area.keyboardTile(first = false, focused = true))
    }

    @Test
    fun forceDeskLayoutOverridesCompactPhoneGeometry() {
        val phonePortrait = DesktopArea(360f, 780f, forceDesk = false)
        assertTrue(phonePortrait.compact)

        val mirroredToMonitor = DesktopArea(360f, 780f, forceDesk = true)
        assertEquals(false, mirroredToMonitor.compact)
        val bounds = mirroredToMonitor.floating(emptyMap())
        assertTrue(bounds.width in 240f..360f)
        assertTrue(bounds.height in 200f..780f)
    }

    @Test
    fun parsesUnifiedGitDiffIntoFilesAndHunks() {
        val sample = """
            diff --git a/app/reminders.tsx b/app/reminders.tsx
            index 123..456 100644
            --- a/app/reminders.tsx
            +++ b/app/reminders.tsx
            @@ -12,2 +12,4 @@ export function schedule() {
             const x = 1;
            -const y = 2;
            +const y = 3;
            +const z = 4;
            diff --git a/README.md b/README.md
            --- a/README.md
            +++ b/README.md
            @@ -1,1 +1,2 @@
             # Tally
            +Daily tracker
        """.trimIndent()
        val parsed = parseUnifiedDiff(sample)
        assertEquals(2, parsed.size)
        assertEquals("app/reminders.tsx", parsed[0].path)
        assertEquals(1, parsed[0].hunks.size)
        assertEquals(4, parsed[0].hunks[0].lines.size)
        assertEquals("README.md", parsed[1].path)
    }

    @Test
    fun assistantPlansLocalOsCommandsAndDelegatesCodingTasks() {
        var openedApp: String? = null
        var openedFolder: String? = null
        var stoppedCount = 0

        val openPlan = planAssistantCommand(
            raw = "open claude code",
            openAppById = { openedApp = it },
            openFolderByQuery = { openedFolder = it; true },
            showDesktop = {},
            openSwitcher = {},
            openActivity = {},
            openControl = {},
            newProject = {},
            toggleDeskLayout = {},
            closeActiveWindow = { false },
            restoreClosed = null,
            stopAllJobs = { 2 },
            unpinDesk = {},
        )
        assertTrue(openPlan is AssistantCommandPlan.LocalAction)
        (openPlan as AssistantCommandPlan.LocalAction).outcome.run()
        assertEquals("Claude", openedApp)

        val folderPlan = planAssistantCommand(
            raw = "open ~/Projects/tally-app",
            openAppById = {},
            openFolderByQuery = { openedFolder = it; true },
            showDesktop = {},
            openSwitcher = {},
            openActivity = {},
            openControl = {},
            newProject = {},
            toggleDeskLayout = {},
            closeActiveWindow = { false },
            restoreClosed = null,
            stopAllJobs = { 0 },
            unpinDesk = {},
        )
        assertTrue(folderPlan is AssistantCommandPlan.LocalAction)
        (folderPlan as AssistantCommandPlan.LocalAction).outcome.run()
        assertEquals("Projects/tally-app", openedFolder)

        val destructivePlan = planAssistantCommand(
            raw = "stop all jobs",
            openAppById = {},
            openFolderByQuery = { false },
            showDesktop = {},
            openSwitcher = {},
            openActivity = {},
            openControl = {},
            newProject = {},
            toggleDeskLayout = {},
            closeActiveWindow = { false },
            restoreClosed = null,
            stopAllJobs = { stoppedCount = 3; 3 },
            unpinDesk = {},
        )
        assertTrue(destructivePlan is AssistantCommandPlan.LocalAction)
        assertTrue((destructivePlan as AssistantCommandPlan.LocalAction).outcome.destructive)
        destructivePlan.outcome.run()
        assertEquals(3, stoppedCount)

        val codingPlan = planAssistantCommand(
            raw = "add dark mode toggle to tally app",
            openAppById = {},
            openFolderByQuery = { false },
            showDesktop = {},
            openSwitcher = {},
            openActivity = {},
            openControl = {},
            newProject = {},
            toggleDeskLayout = {},
            closeActiveWindow = { false },
            restoreClosed = null,
            stopAllJobs = { 0 },
            unpinDesk = {},
        )
        assertTrue(codingPlan is AssistantCommandPlan.DelegateAgent)
    }

    @Test
    fun primaryBlueButtonsAndAccentTextMeetWcagAaContrast() {
        val buttonContrast = contrastRatio(OrionColors.label, OrionColors.accentFill)
        assertTrue("Expected accentFill button contrast >= 4.5, was $buttonContrast", buttonContrast >= 4.5)

        val linkOnSurface2 = contrastRatio(OrionColors.accentText, OrionColors.surface2)
        assertTrue("Expected accentText on surface2 contrast >= 4.5, was $linkOnSurface2", linkOnSurface2 >= 4.5)

        val errorOnSurface2 = contrastRatio(OrionColors.failedText, OrionColors.surface2)
        assertTrue("Expected failedText on surface2 contrast >= 4.5, was $errorOnSurface2", errorOnSurface2 >= 4.5)
    }

    @Test
    fun landscapePhoneUsesSideBySideSplitWhileMonitorsAndForcedDeskStayUnclamped() {
        val portraitPhone = DesktopArea(360f, 780f)
        assertTrue(portraitPhone.compact)
        assertTrue(portraitPhone.stacked)

        val landscapePhone = DesktopArea(780f, 360f)
        assertEquals(false, landscapePhone.compact)
        assertEquals(false, landscapePhone.stacked)
        val splitLeft = landscapePhone.tile(stacked = landscapePhone.stacked, first = true, fraction = .5f)
        val splitRight = landscapePhone.tile(stacked = landscapePhone.stacked, first = false, fraction = .5f)
        assertEquals(390f, splitLeft.width, .001f)
        assertEquals(390f, splitRight.width, .001f)

        val externalMonitor = DesktopArea(1920f, 1080f)
        assertEquals(false, externalMonitor.compact)
        assertEquals(false, externalMonitor.stacked)

        val forcedDeskPortrait = DesktopArea(360f, 780f, forceDesk = true)
        assertEquals(false, forcedDeskPortrait.compact)
    }

    @Test
    fun floatingWindowResizeAnchorsOppositeEdgesFromAnyCornerOrEdge() {
        val area = DesktopArea(400f, 800f, forceDesk = true)
        val initial = DesktopBounds(40f, 80f, 300f, 400f)

        // Bottom-left drag shrinks left edge inward while preserving right & top edges
        val fromLeft = area.resize(initial, dx = 30f, dy = -40f, resizeLeft = true, resizeBottom = true)
        assertEquals(70f, fromLeft.x, .001f)
        assertEquals(80f, fromLeft.y, .001f)
        assertEquals(340f, fromLeft.x + fromLeft.width, .001f)
        assertEquals(360f, fromLeft.height, .001f)

        // Bottom-right drag expands cleanly within desktop bounds while preserving origin
        val fromRight = area.resize(initial, dx = 50f, dy = 80f, resizeRight = true, resizeBottom = true)
        assertEquals(40f, fromRight.x, .001f)
        assertEquals(80f, fromRight.y, .001f)
        assertEquals(350f, fromRight.width, .001f)
        assertEquals(480f, fromRight.height, .001f)

        // Extreme shrink clamps at Android ergonomic minimum 200x160 without flipping edges
        val minShrink = area.resize(initial, dx = 500f, dy = -500f, resizeLeft = true, resizeBottom = true)
        assertEquals(200f, minShrink.width, .001f)
        assertEquals(160f, minShrink.height, .001f)
        assertEquals(340f, minShrink.x + minShrink.width, .001f)
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val light = maxOf(l1, l2)
        val dark = minOf(l1, l2)
        return (light + 0.05) / (dark + 0.05)
    }

    private fun relativeLuminance(c: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
