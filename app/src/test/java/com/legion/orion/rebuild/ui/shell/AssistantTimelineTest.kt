package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.junit.Assert.*
import org.junit.Test

class AssistantTimelineTest {
    private val source = ShellWindow("a", WindowType.Agent, "project", "Claude", ui = mapOf(
        ASK_ORION to "1", "provider" to "Claude", ASSISTANT_CREATED to "5", "agentSetupPending" to "1"))
    private val child = source.copy(id = "b", ui = handoffUi(source, "Codex"))
    private val running = ShellJob("job", "a", "project", JobKind.Agent, "Work", "", OrionJobState.Running, 5, 6)

    @Test fun searchRespectsProviderAndTaskBoundariesAndUsesOnlyVisibleMetadata() {
        val unrelated = source.copy(id = "other", title = "Claude 2", ui = source.ui + ("draft" to "secret"))
        val state = ShellState(windows = listOf(source, unrelated, child)).closeWindows(setOf("a"), 42)
        val projects = mapOf("project" to "Orbit Demo")
        val history = state.assistantHistory("Claude")
        assertEquals(listOf("a", "other"), history.matchingChats(" demo  CLAUDE ", projects).map { it.id })
        assertEquals("other", history.matchingChats("2 orbit", projects).single().id)
        assertTrue(history.matchingChats("secret", projects).isEmpty())
        assertSame(history, history.matchingChats("   ", projects))
        assertEquals("Archived", history.first().conversationLocation)
        assertEquals("Open", history.last().conversationLocation)
        assertEquals(setOf("a", "b"), state.linkedChats(source.assistantTaskId)
            .matchingChats("orbit", projects).map { it.id }.toSet())
    }

    @Test fun duplicateTitlesResolveByProviderAndWindowWithinScope() {
        val one = source.copy(id = "1a2b3c4d-1111", title = "Review")
        val two = one.copy(id = "1a2b3c4d-2222")
        val other = child.copy(id = "abcd1234-3333", title = "Review")
        val choices = listOf(one, two, other)
        val names = mapOf("project" to "Orbit")
        assertEquals(listOf(one, two), choices.matchingChats("code orbit 1A2B3C4D", names))
        assertEquals(two, choices.matchingChats("Claude Review 1a2b3c4d-2222", names).single())
        assertEquals(other, choices.matchingChats("codex ABCD1234", names).single())
        assertTrue(choices.matchingChats("claude abcd1234", names).isEmpty())
        assertTrue(choices.matchingChats("1a2", names).isEmpty())
        assertEquals(mapOf(one.id to one.id, two.id to two.id, other.id to "abcd1234"), choices.chatIds())
    }

    @Test fun taskIdAndStatusHaveToIdentifyTheSameWindow() {
        val chat = source.copy(id = "abcd1234-0000", title = "Review")
        val link = child.copy(id = "efef5678-1111", ui = handoffUi(chat, "Codex"))
        val groups = ShellState(windows = listOf(chat, link), jobs = listOf(running.copy(windowId = chat.id))).taskTimeline()
        assertEquals(2, groups.single().size)
        assertEquals(groups, groups.matchingTasks(TaskFilter("abcd1234 Code", OrionJobState.Running), emptyMap()))
        assertTrue(groups.matchingTasks(TaskFilter("efef5678", OrionJobState.Running), emptyMap()).isEmpty())
    }

    @Test fun customChatSearchUsesItsChosenWorkspaceOnly() {
        val base = source.copy(ui = source.ui + mapOf("provider" to "Orion", "min" to "1"))
        val chosen = base.copy(id = "custom", ui = base.ui + ("customProject" to "new"))
        val chats = listOf(base, chosen)
        val names = mapOf("project" to "Wrong", "new" to "Launch Pad")
        assertTrue(chats.matchingChats("wrong", names).isEmpty())
        assertEquals(chosen, chats.matchingChats("pad", names).single())
        assertEquals("Minimized", chosen.conversationLocation)
    }

    @Test fun statusAndSearchMustMatchTheSameChatAndKeepLinkedContext() {
        val sibling = child.copy(title = "Tests", projectId = "second")
        val failed = running.copy(id = "failed", windowId = sibling.id, state = OrionJobState.Failed)
        val groups = ShellState(windows = listOf(source, sibling), jobs = listOf(running, failed)).taskTimeline()
        val names = mapOf("project" to "Orbit", "second" to "Harbor")
        assertSame(groups, groups.matchingTasks(TaskFilter("  ", null), names))
        assertEquals(groups, groups.matchingTasks(TaskFilter("  CoDex  harbor tests", OrionJobState.Failed), names))
        assertTrue(groups.matchingTasks(TaskFilter("Codex", OrionJobState.Running), names).isEmpty())
        assertTrue(groups.matchingTasks(TaskFilter("orbit", OrionJobState.Failed), names).isEmpty())
        assertEquals(groups, groups.matchingTasks(TaskFilter("orbit", OrionJobState.Running), names))
        assertTrue(groups.matchingTasks(TaskFilter("Work", null), names).isEmpty())
    }

    @Test fun taskFiltersUseTheReviewStatusAndCustomWorkspace() {
        val custom = source.copy(ui = source.ui + mapOf("provider" to "Orion", "customProject" to "custom"))
        val names = mapOf("custom" to "Moon", "project" to "Earth")
        for (status in OrionJobState.entries) {
            val groups = ShellState(windows = listOf(custom), jobs = listOf(running.copy(state = status))).taskTimeline()
            assertEquals(groups, groups.matchingTasks(TaskFilter("Moon", status), names))
            assertTrue(groups.matchingTasks(TaskFilter("Earth", status), names).isEmpty())
            assertTrue(groups.matchingTasks(TaskFilter("", OrionJobState.entries.first { it != status }), names).isEmpty())
        }
        val idle = ShellState(windows = listOf(custom)).taskTimeline()
        assertTrue(idle.matchingTasks(TaskFilter("", OrionJobState.Running), names).isEmpty())
        assertEquals(idle, idle.matchingTasks(TaskFilter("Moon", null), names))
    }

    @Test fun closingRetainsOnlyTaggedWindowsAndClearsDeferredLaunch() {
        val plain = source.copy(id = "c", ui = emptyMap())
        val state = ShellState(windows = listOf(source, child, plain), activeId = "a")
            .closeWindows(setOf("a", "c"), 42)
        assertEquals("b", state.activeId)
        assertEquals(2, state.windows.size)
        val closed = state.assistantHistory("Claude").single()
        assertEquals(42L, closed.archivedAt)
        assertNull(closed.ui["agentSetupPending"])
        assertEquals(2, state.taskTimeline().single().size)
        val restored = state.focusWindow("a", false)
        assertTrue(restored.activeWindow!!.open)
        assertNull(restored.activeWindow!!.archivedAt)
        assertTrue(restored.jobs.isEmpty())
    }

    @Test fun archiveLimitNeverRemovesJobOwnersOrOpenWindows() {
        val first = source.copy(jobIds = listOf("job"))
        var state = ShellState(windows = listOf(first, child), jobs = listOf(running)).closeWindows(setOf("a"), 1)
        repeat(ARCHIVE_LIMIT + 2) { i ->
            val w = source.copy(id = "w$i")
            state = state.copy(windows = state.windows + w).closeWindows(setOf(w.id), i + 2L)
        }
        assertEquals(ARCHIVE_LIMIT, state.windows.count { it.archivedAt != null })
        assertFalse(state.windows.any { it.id in listOf("w0", "w1") })
        assertTrue(child in state.windows)
        assertTrue(state.windows.any { it.id == "a" })
        assertEquals(running, state.jobs.single())
    }

    @Test fun restartMarksRunningAndWaitingWorkWithoutReplay() {
        val waiting = running.copy(id = "other", windowId = "b", state = OrionJobState.NeedsYou,
            input = JobInput.Approval, requestId = "approval")
        val done = running.copy(id = "done", state = OrionJobState.Finished, updatedAt = 4)
        val state = ShellState(windows = listOf(source.copy(jobIds = listOf("job", "done")),
            child.copy(jobIds = listOf("other"))), jobs = listOf(running, waiting, done))
            .closeWindows(setOf("a", "b"), 8).afterProcessRestart(10)
        assertTrue(state.recoveryPending)
        assertEquals(2, state.taskTimeline().single().count { it.job?.state == OrionJobState.Interrupted })
        assertNull(state.jobs[1].input)
        assertNull(state.jobs[1].requestId)
        assertEquals(done, state.jobs.last())
        assertFalse(state.jobs.any { it.active })
        assertEquals(state.jobs, state.focusWindow("b", false).afterProcessRestart(20).jobs)
    }

    @Test fun newestTaskFirstWithHandoffsGrouped() {
        val older = source.copy(id = "older", ui = source.ui + (ASSISTANT_CREATED to "1"))
        val timeline = ShellState(windows = listOf(older, source, child)).closeWindows(setOf("b"), 9).taskTimeline()
        assertEquals(listOf("b", "a"), timeline.first().map { it.window.id })
        assertEquals(older, timeline.last().single().window)
    }

    @Test fun typedAndReviewedVoiceCommandsOpenOnlyTheRequestedTaskList() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf(""))
        val request = "Orion, please what needs my attention?"
        assertSame(VoiceDecision.Opened, drafts.review(request, DraftDestination("Codex", null, "", ""), null) { true })
        assertEquals(TaskRoute.Pending, taskRoute(drafts.current.value))
        assertEquals(OrionJobState.NeedsYou, taskRoute("Show pending approvals")!!.initialStatus)
        assertEquals(TaskRoute.Recent, taskRoute("open recent tasks"))
        for (other in listOf("approve all", "show pending reviews in git", "what needs my attention in this file?")) {
            assertNull(taskRoute(other))
        }
    }

    @Test fun taskCommandsSelectOneStatusAndKeepOnlyItsLinkedGroup() {
        val unrelated = source.copy(id = "other", title = "Different")
        for (status in OrionJobState.entries.filterNot { it == OrionJobState.NeedsYou }) {
            val command = "Orion, please show " + status.label + " tasks."
            val route = requireNotNull(taskRoute(command))
            assertEquals(status, route.initialStatus)
            assertEquals(route, taskRoute("Open " + status.label + " tasks"))
            val shell = ShellState(windows = listOf(source, child, unrelated), jobs = listOf(running.copy(state = status)))
            val matches = shell.taskTimeline().matchingTasks(TaskFilter("", route.initialStatus), emptyMap())
            assertEquals(setOf(source, child), matches.single().map { it.window }.toSet())
            assertNull(taskRoute("show " + status.label + " tasks in build.gradle"))
        }
        assertEquals(TaskRoute.Finished, taskRoute("Show completed tasks!"))
        assertNull(taskRoute("rerun failed tasks"))
        assertNull(taskRoute("stop running tasks"))
    }

    @Test fun explicitTaskLookupsPreserveTermsAndScope() {
        assertEquals(TaskLookup(TaskRoute.Recent, "Claude Orbit"), taskLookup("Find tasks: Claude Orbit"))
        assertEquals(TaskLookup(TaskRoute.Running, "Orbit A1234567"),
            taskLookup("Orion, please FIND running tasks matching Orbit A1234567."))
        assertEquals(TaskLookup(TaskRoute.Pending, "Codex"), taskLookup("find pending reviews: Codex"))
        assertEquals(TaskLookup(TaskRoute.Finished, "Grok"), taskLookup("find completed tasks matching Grok"))
        assertTrue(clippedTaskCommand("ind failed tasks matching Orbit"))
    }

    @Test fun unrelatedPromptsPassThroughAndIncompleteSearchesStayLocal() {
        for (text in listOf("find tasks in build.gradle", "find tasks matchingThis", "find tasks for me",
            "explain find tasks: demo", "find and rerun failed tasks", "find tasks that match Orbit")) {
            assertNull(taskLookup(text))
        }
        for (text in listOf("find tasks:", "find tasks matching", "find tasks: a\nb", "find tasks: " + "a".repeat(129))) {
            assertFalse(requireNotNull(taskLookup(text)).valid)
        }
        assertTrue(requireNotNull(taskLookup("find tasks: " + "x".repeat(128))).valid)
    }

    @Test fun clippedVerbsProtectOnlyRecognizedLocalTaskPhrases() {
        for (text in listOf("how finished tasks", "ow pending reviews", "pen interrupted tasks", "w recent tasks!")) {
            assertTrue(clippedTaskCommand(text))
            assertNull(taskRoute(text))
        }
        for (text in listOf("how finished tasks are stored", "how to open pending reviews", "show running tasks", "running tasks")) {
            assertFalse(clippedTaskCommand(text))
        }
    }

    @Test fun jobLookupIsExplicitAndSeparateFromAssistantTasks() {
        for (text in listOf("Show interrupted jobs", "Orion, please open interrupted jobs!", "Interrupted jobs?")) {
            assertEquals(TaskRoute.InterruptedJobs, taskRoute(text))
            assertTrue(requireNotNull(taskLookup(text)).valid)
        }
        assertEquals(TaskRoute.Interrupted, taskRoute("show interrupted tasks"))
        assertNull(taskLookup("show interrupted tasks"))
        assertTrue(clippedTaskCommand("how interrupted jobs"))
        for (text in listOf("restart interrupted jobs", "show interrupted jobs in my script", "dismiss interrupted jobs")) {
            assertNull(taskRoute(text))
            assertNull(taskLookup(text))
        }
    }

    @Test fun pendingInterruptionsIncludeNonAgentJobsAndExcludeAcknowledgedOnes() {
        val terminal = running.copy(id = "term", state = OrionJobState.Interrupted, kind = JobKind.Terminal)
        val web = terminal.copy(id = "web", updatedAt = 9, kind = JobKind.Server)
        val shell = ShellState(jobs = listOf(terminal, running, web, web.copy(id = "dismissed", seen = true),
            running.copy(id = "error", state = OrionJobState.Failed)))
        assertEquals(listOf(web, terminal), shell.pendingInterruptions())
        assertTrue(shell.taskTimeline().isEmpty())
        assertTrue(shell.dismissInterrupted(listOf(web, terminal)).pendingInterruptions().isEmpty())
    }

    @Test fun workspaceLookupsLeaveConversationRoutesAndActionCommandsAlone() {
        for ((word, filter) in listOf("running" to WorkspaceJobFilter.Running, "failed" to WorkspaceJobFilter.Failed)) {
            assertEquals(filter, taskLookup("Orion, please open $word jobs.")?.route?.jobs)
            assertEquals(filter, taskRoute("Show $word jobs")?.jobs)
            assertTrue(clippedTaskCommand("how $word jobs"))
            assertNull(taskLookup("Show $word tasks"))
            assertNotNull(taskRoute("Show $word tasks")?.initialStatus)
            for (other in listOf("stop $word jobs", "show $word jobs in this repo", "restart $word jobs")) {
                assertNull(taskRoute(other))
                assertNull(taskLookup(other))
            }
        }
    }

    @Test fun workspaceResultsShowWaitStopAndReviewStatesAndRouteToCorrectTab() {
        val wait = running.copy(id = "wait", state = OrionJobState.NeedsYou, updatedAt = 9)
        val stopping = running.copy(id = "stop", stopRequested = true, updatedAt = 7)
        val failed = running.copy(id = "new", state = OrionJobState.Failed, updatedAt = 10)
        val seen = failed.copy(id = "old", seen = true, updatedAt = 5)
        val shell = ShellState(jobs = listOf(seen, wait, stopping, failed, running))
        with(WorkspaceJobFilter.Running) {
            assertEquals(listOf("Waiting for input", "Stopping", "Running"), rows(shell).map(::status))
            assertEquals(ActivityPage.Running, page(rows(shell)))
        }
        with(WorkspaceJobFilter.Failed) {
            assertEquals(listOf("Needs review", "Reviewed"), rows(shell).map(::status))
            assertEquals(ActivityPage.Attention, page(rows(shell)))
            assertEquals(ActivityPage.History, page(listOf(seen)))
            assertEquals(ActivityPage.History, page(emptyList()))
        }
        assertEquals(ActivityPage.Attention, WorkspaceJobFilter.Interrupted.page(emptyList()))
        assertEquals(3, ActivityPage.entries.map { it.overlay }.distinct().size)
    }

    @Test fun jobSearchOnlyUsesTitleProjectKindOrIdentifier() {
        val a = running.copy(id = "abcd1234-001", title = "Package release",
            summary = "hidden", details = mapOf("prompt" to "private"))
        val b = a.copy(id = "abcd1234-002", kind = JobKind.Build, title = "Compile")
        val c = b.copy(id = "12345678-more", title = "Debug")
        val all = listOf(a, b, c)
        val names = mapOf("project" to "Orbit Studio")
        assertSame(all, all.matchingJobs("  ", names))
        assertEquals(listOf(a), all.matchingJobs(" ORBIT  Release agent ", names))
        assertEquals(listOf(b, c), all.matchingJobs("Build studio", names))
        assertEquals(listOf(a, b), all.matchingJobs("ABCD1234", names))
        assertEquals(listOf(b), all.matchingJobs("abcd1234-002", names))
        for (term in listOf("hidden", "private", "abcd", "project")) assertTrue(all.matchingJobs(term, names).isEmpty())
        assertEquals(listOf(a.id, b.id, "12345678"), all.displayIds { it.id }.values.toList())
    }

    @Test fun explicitJobSearchKeepsOriginalFilterAndRejectsIncompleteQueries() {
        assertEquals(TaskLookup(TaskRoute.FailedJobs, "Orbit build"),
            taskLookup("Orion, please find failed jobs matching Orbit build."))
        assertEquals(TaskLookup(TaskRoute.RunningJobs, "Term"), taskLookup("Find running jobs: Term"))
        assertTrue(clippedTaskCommand("ind interrupted jobs matching Orbit"))
        assertNull(taskLookup("find failed jobs in the scheduler"))
        for (text in listOf("find failed jobs:", "find running jobs matching",
            "find interrupted jobs: " + "x".repeat(129), "find failed jobs: two\nlines")) {
            assertFalse(requireNotNull(taskLookup(text)).valid)
        }
    }
}
