package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.terminalJob
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Opt-in UI fixture. Run only on an idle synthetic emulator with -PorionJobFixture. */
class JobFixture : Instrumentation() {
    private var stopVoice = false
    private var terminalMode = false
    private var customDraft = false
    private var disposable = false
    private var voiceMode: String? = null
    private var recoveryId: String? = null

    override fun onCreate(arguments: Bundle?) {
        disposable = arguments?.getString("disposable") == "true"
        voiceMode = arguments?.getString("voice")
        recoveryId = arguments?.getString("recoverDraft")
        customDraft = arguments?.getString("customDraft") == "true"
        stopVoice = arguments?.getString("stopVoice") == "true"
        terminalMode = arguments?.getString("terminal") == "true"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        if (voiceMode == "device") return runDeviceControlFixture()
        if (voiceMode?.startsWith("rightClick:") == true) return voiceMode!!.split(":").let { runRightClickFixture(it[1].toFloat(), it[2].toFloat()) }
        if (disposable && targetContext.packageName.endsWith(".honorqa") &&
            (voiceMode == "sealLive" || voiceMode == "probeLive"))
            return runPersonalLiveFixture(seal = voiceMode == "sealLive")
        if (voiceMode == "ownerWork" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runDeskWorkFixture(owner = true)
        if (voiceMode == "deskWork" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runDeskWorkFixture()
        if (voiceMode == "liveDesktop" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runLiveDesktopFixture()
        if (voiceMode == "deskDelegate" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runLiveControlFixture(delegate = true)
        if (voiceMode == "ownerCli" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runLiveControlFixture(typed = true, cli = true)
        if (voiceMode == "deskLink" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runLiveControlFixture(typed = true)
        if (voiceMode == "liveControl" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runLiveControlFixture()
        if (voiceMode == "directChat" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runLoopbackFixture(interactive = true, direct = true)
        if (voiceMode == "voiceSurface" && disposable && targetContext.packageName.endsWith(".honorqa"))
            return runVoiceSurfaceFixture()
        if (voiceMode == "spokenJobFilter" && disposable) return runLookupRestoreFixture(spoken = true, jobs = true)
        if (voiceMode == "typedJobFilter" && disposable) return runLookupRestoreFixture(jobs = true)
        if (voiceMode == "readingRoute" && disposable) return runReadingConflictFixture(routeTest = true)
        if (voiceMode == "readingConflict" && disposable) return runReadingConflictFixture()
        if (voiceMode == "jobReadout" && disposable) return runJobLookupFixture(true, "running", dynamic = true, readout = true)
        if (voiceMode == "dynamicJobFilter" && disposable) return runJobLookupFixture(true, "running", dynamic = true)
        if (voiceMode == "spokenLookup" && disposable) return runLookupRestoreFixture(spoken = true)
        if (voiceMode == "lookupRestore" && disposable) return runLookupRestoreFixture()
        if (voiceMode == "pickerRestore" && disposable) return runPickerRestoreFixture()
        if (disposable && voiceMode in setOf("restartSeed", "restartAgain", "restartVerify")) {
            return runRestartPersistenceFixture(requireNotNull(recoveryId), requireNotNull(voiceMode))
        }
        if (voiceMode == "runningLookup" && disposable) return runJobLookupFixture(false, "running")
        if (voiceMode == "failedLookup" && disposable) return runJobLookupFixture(false, "failed")
        if (voiceMode == "runningNarrow" && disposable) return runJobLookupFixture(true, "running")
        if (voiceMode == "failedNarrow" && disposable) return runJobLookupFixture(true, "failed")
        if (voiceMode == "jobLookup" && disposable) return runJobLookupFixture(false)
        if (voiceMode == "jobLookupNarrow" && disposable) return runJobLookupFixture(true)
        if (voiceMode == "sessionRecovery" && disposable) return runSessionRecoveryFixture()
        if (voiceMode == "agentRecovery" && disposable) return runAgentRecoveryFixture()
        if (voiceMode == "recoveryBatch" && disposable) return runRecoveryBatchFixture()
        if (voiceMode == "selectionCommit" && disposable) return runSelectionCommitFixture()
        if (voiceMode == "stageChanged" && disposable) return runChatStageFixture(rebind = true)
        if (voiceMode == "bindingReview" && disposable) return runArchiveReviewFixture(rebind = true)
        if (voiceMode == "archiveReview" && disposable) return runArchiveReviewFixture()
        if (voiceMode == "focusedChat" && disposable) return runFocusedChatFixture()
        if (voiceMode == "projectAgents" && disposable) return runProjectAgentsFixture()
        if (voiceMode == "liveResize" && disposable) return runLiveLandscapeFixture(resize = true)
        if (voiceMode == "liveLandscape" && disposable) return runLiveLandscapeFixture()
        if (voiceMode == "liveCapacity" && disposable) return runLiveCapacityFixture()
        if (voiceMode == "liveOrigin" && disposable) return runLiveOriginFixture()
        if (voiceMode == "activityRequest" && disposable) return runActivityRequestFixture()
        if (voiceMode == "saveFailure" && disposable) return runSaveFailureFixture()
        if (voiceMode == "stopBatch" && disposable) return runStopBatchFixture()
        if (voiceMode == "startup" || voiceMode == "wideStartup") return runStartupFixture(wide = voiceMode == "wideStartup")
        if (voiceMode == "approvalReview") return runApprovalScopeFixture(compact = true)
        if (voiceMode == "approvalScope") return runApprovalScopeFixture()
        if (voiceMode == "queueReview") return runQueueReview(requireNotNull(recoveryId))
        if (voiceMode == "queueSeed" || voiceMode == "queueRead")
            return runQueueBackup(requireNotNull(recoveryId), voiceMode == "queueSeed")
        if (voiceMode == "promote") return runPromotionFixture()
        if (voiceMode == "recover") return runQueuedEditFixture(recover = true)
        if (voiceMode == "queuedEdit") return runQueuedEditFixture()
        if (voiceMode == "largeComposer") return runLargeComposerFixture()
        if (voiceMode == "selectionStage" || voiceMode == "projectStage" || voiceMode == "chatStage" || voiceMode == "handoffStage") {
            if (!disposable) return finish(Activity.RESULT_CANCELED, Bundle().apply {
                putString("error", "Draft staging requires a disposable emulator clone.")
            })
            if (voiceMode == "selectionStage") return runChatStageFixture(selection = true)
            if (voiceMode == "handoffStage") return runChatStageFixture(handoff = true)
            if (voiceMode == "chatStage") return runChatStageFixture()
            return runProjectContinuityFixture(stage = true)
        }
        if (voiceMode == "projectContinuity") return runProjectContinuityFixture()
        if (voiceMode == "restoreDraft") return runDraftRestoreFixture()
        if (voiceMode == "rotateHandoff") return runHandoffRecreateFixture()
        if (voiceMode == "longExchange") return runHandoffRevisionFixture(customSource = true, long = true)
        if (voiceMode == "customExchange") return runHandoffRevisionFixture(customSource = true)
        if (voiceMode == "handoffRevision") return runHandoffRevisionFixture()
        if (voiceMode == "connections") return runConnectionFixture()
        if (voiceMode == "interruptedEditor") return runInterruptedEditorFixture()
        if (voiceMode == "interrupted") return runInterruptedLiveFixture()
        if (voiceMode == "liveDialogs") return runLiveDialogFixture()
        if (voiceMode == "liveChat") return runScopeFixture(compact = true, liveChat = true)
        if (voiceMode == "compactChat") return runScopeFixture(compact = true)
        if (voiceMode == "shortCompare") return runScopeFixture(retryDraft = true, retryRead = true, shortCompare = true)
        if (voiceMode == "multiRead") return runScopeFixture(compact = true, retryDraft = true, retryRead = true)
        if (voiceMode == "retryRead") return runScopeFixture(retryDraft = true, retryRead = true)
        if (voiceMode == "retryDraft") return runScopeFixture(retryDraft = true)
        if (voiceMode == "scopes") return runScopeFixture()
        recoveryId?.let { return runRecoveryFixture(it, voiceMode == "seed") }
        if (voiceMode == "gitStop" && disposable) return runGitStopFixture()
        if (voiceMode == "gitQueue" && disposable) return runGitQueueFixture()
        if (voiceMode == "gitReview" && disposable) return runGitReviewFixture()
        if (voiceMode == "gitLeaseExit" && disposable) return runGitCredentialFixture(exitWithLease = true)
        if (voiceMode == "gitCredential" && disposable) return runGitCredentialFixture()
        if (voiceMode == "cloneReview" && disposable) return runCloneReviewFixture()
        if (voiceMode == "liveIndicator" && disposable) return runLiveIndicatorFixture()
        if (voiceMode == "liveUplink" && disposable) return runLiveUplinkFixture()
        if (voiceMode == "livePlayback" && disposable) return runLivePlaybackFixture()
        if (voiceMode == "liveStaticScreen" && disposable) return runLiveStaticScreenFixture()
        if (voiceMode == "liveScreenCopy" && disposable) return runLiveScreenCopyFixture()
        if (voiceMode == "liveCameraCycle" && disposable) return runLiveCameraCycleFixture()
        if (voiceMode == "liveFocus" && disposable) return runLiveFocusFixture()
        if (voiceMode == "liveStartup" && disposable) return runLiveStartupFixture()
        if (voiceMode == "liveRevoke" && disposable) return runLiveRevokeFixture()
        if (voiceMode == "liveKeyRevision" && disposable) return runLiveKeyRevisionFixture()
        if (voiceMode == "alertRoutes" && disposable) return runAlertRoutesFixture()
        if (voiceMode == "providerRoutes" && disposable) return runProviderRoutesFixture()
        if (voiceMode == "staleRoutes" && disposable) return runLoopbackFixture(interactive = true, keyboard = true, routes = true, stale = true)
        if (voiceMode == "routes") return runLoopbackFixture(interactive = true, keyboard = true, routes = true)
        if (voiceMode == "keyboard") return runLoopbackFixture(interactive = true, keyboard = true)
        if (voiceMode == "review") return runLoopbackFixture(interactive = true)
        if (voiceMode == "toolAccess" && disposable) return runToolAccessFixture()
        if (voiceMode == "voicePanel" && disposable) return runLoopbackFixture(interactive = true, voice = true, production = true)
        if (voiceMode == "voiceLoop" && disposable) return runLoopbackFixture(interactive = true, voice = true)
        if (voiceMode == "largeTimeline" && disposable) return runNativeTimelineFixture(large = true)
        if (voiceMode == "nativeTimeline" && disposable) return runNativeTimelineFixture()
        if (voiceMode == "findRotate" && disposable) return runAssistantFindFixture(switches = true, rotate = true)
        if (voiceMode == "findSwitch" && disposable) return runAssistantFindFixture(switches = true)
        if (voiceMode == "assistantFind" && disposable) return runAssistantFindFixture()
        if (voiceMode == "liveSearch" && disposable) return runLiveSearchFixture()
        if (voiceMode == "timelineFollow" && disposable) return runTimelineFixture()
        if (voiceMode == "streamScroll" && disposable) return runLoopbackFixture(interactive = true, scroll = true)
        if (voiceMode == "streamEdges" && disposable) return runLoopbackFixture(edges = true)
        if (voiceMode == "toolRevocation" && disposable) return runLoopbackFixture(revoke = true)
        if (voiceMode == "loopback") return runLoopbackFixture()
        if (voiceMode == "handoff") return runTerminalHandoffFixture()
        if (voiceMode == "bindings") return runBindingFixture()
        if (voiceMode == "reader") return runReaderFixture()
        if (customDraft) return runCustomDraftFixture()
        if (voiceMode != null) return runLiveFixture(compact = voiceMode == "compact", pair = voiceMode == "pair",
            controls = voiceMode == "controls")
        val completed = CountDownLatch(1)
        val selected = AtomicInteger()
        val other = AtomicInteger()
        val windows = mutableSetOf<String>()
        val jobs = mutableListOf<String>()
        var result = Activity.RESULT_CANCELED
        val report = Bundle()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ready = CompletableDeferred<TerminalSession>()
        val terminal = scope.async(start = CoroutineStart.LAZY) {
            terminalJob({
                TerminalSession(listOf("/system/bin/sleep", "300"), emptyMap(), targetContext.cacheDir)
            }) { ready.complete(it) }
        }
        terminal.invokeOnCompletion { if (it != null) ready.completeExceptionally(it) }
        try {
            check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
            val store = ShellStore.get(targetContext)
            check(store.state.value.jobs.none { it.active })
            check(store.state.value.windows.none { it.open && it.ui["min"] != "1" })
            val project = store.state.value.windows.first { it.title.contains("Orbit") && it.type == WindowType.Preview }.projectId
            if (terminalMode) {
                terminal.start()
                runBlocking { withTimeout(10_000) { ready.await() } }
            }
            try {
                runOnMainSync {
                    for (label in listOf("Alpha", "Beta")) {
                        val window = store.windows.open(WindowType.Agent, project, "Fixture $label", true,
                            mapOf("askOrion" to "1", "provider" to "Codex", "min" to "1"))
                        windows += window.id
                        val replaced = if (label == "Alpha" && !terminalMode) {
                            val old = store.jobs.start(window.id, JobKind.Agent, "Fixture job Alpha") { other.incrementAndGet() }
                            jobs.add(old)
                            val previous = store.state.value.agentJobStops().single { it.id == old }
                            store.jobs.finish(old, 0)
                            previous
                        } else null
                        val isPty = terminalMode && label == "Alpha"
                        val details = if (isPty) mapOf(AGENT_TERMINAL to "true") else emptyMap()
                        val currentId = store.jobs.startWithId(window.id, JobKind.Agent, "Fixture job $label",
                            details = details) { stoppedId ->
                            if (isPty) terminal.cancel()
                            check(stoppedId == if (label == "Alpha") jobs.first() else jobs.last())
                            if (label == "Alpha") selected.incrementAndGet() else other.incrementAndGet()
                            completed.countDown()
                        }
                        if (label == "Alpha") jobs.add(0, currentId) else jobs.add(currentId)
                        if (replaced != null) check(!store.jobs.stopReviewed(replaced))
                    }
                }
                if (!terminalMode) runOnMainSync {
                    val id = jobs.first()
                    val stale = store.state.value.agentJobStops().single { it.id == id }
                    val responses = AtomicInteger()
                    fun prompt() = checkNotNull(store.jobs.awaitInput(id, JobInput.Approval, "Synthetic review") {
                        responses.incrementAndGet()
                        true
                    })
                    val first = prompt()
                    val next = prompt()
                    fun notifyAnswer(token: String) {
                        JobResponseReceiver().onReceive(targetContext, Intent("allow")
                            .putExtra(WorkNotifications.JOB, id).putExtra(WorkNotifications.REQUEST, token))
                    }
                    notifyAnswer(first)
                    store.jobs.settleApproval(id, first)
                    check(store.state.value.jobs.single { it.id == id }.requestId == next)
                    store.jobs.settleApproval(id, next)
                    check(!store.jobs.respond(id, "allow", next))
                    val local = checkNotNull(store.jobs.awaitInput(id, JobInput.AgentReview, "Synthetic local review") {
                        responses.incrementAndGet()
                        true
                    })
                    notifyAnswer(local)
                    check(!store.jobs.respond(id, "allow", local))
                    store.jobs.settleApproval(id, local)
                    check(responses.get() == 0 && !store.jobs.stopReviewed(stale))
                    check(selected.get() == 0 && other.get() == 0)
                    report.putString("guards", "No replay, stale stop blocked, identical title isolated")
                }
                val saved = ShellPersistence(targetContext).load()
                val review = store.state.value.agentJobStops().single { it.id == jobs.first() }
                check(review.terminal == terminalMode)
                val restored = saved.afterProcessRestart(System.currentTimeMillis())
                check(restored.recoveryPending && !review.currentIn(restored))
                check(restored.agentJobStops().isEmpty())
                check(restored.jobs.count { it.id in jobs && it.state == OrionJobState.Interrupted } == 2)
                check(restored.windows.filter { it.id in windows }.flatMap { it.jobIds }.toSet() == jobs.toSet())
                val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
                if (stopVoice) {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
                    var staged = false
                    while (!staged) {
                        check(System.nanoTime() < deadline)
                        runOnMainSync {
                            val review = activity.reviewVoiceDraft ?: return@runOnMainSync
                            val speech = com.legion.orion.rebuild.ui.shell.LiveInput(activity.voiceDestination?.invoke())
                            speech.capture("stop one job")!!()
                            val draft = checkNotNull(speech.finish(true))
                            check(review(draft, null) == com.legion.orion.rebuild.ui.shell.VoiceDecision.Opened)
                            check(activity.assistantEditors.drafts.voiceDraft)
                            check(selected.get() == 0 && other.get() == 0)
                            staged = true
                        }
                        Thread.sleep(150)
                    }
                }
                val child = if (terminalMode) runBlocking { ready.await() } else null
                check(child == null || child.isRunning)
                check(completed.await(240, TimeUnit.SECONDS))
                if (child != null) {
                    runBlocking { withTimeout(10_000) { terminal.join() } }
                    check(terminal.isCancelled && !child.isRunning && child.exitCode != 0)
                    report.putInt("ptyExit", requireNotNull(child.exitCode))
                }
                Thread.sleep(1500)
                val state = store.state.value
                check(selected.get() == 1 && other.get() == 0)
                check(!store.jobs.stopReviewed(review))
                check(state.jobs.single { it.id == jobs.first() }.stopRequested)
                check(state.jobs.single { it.id == jobs.last() }.let { it.active && !it.stopRequested })
                report.putString("verified", "Alpha stopped once. Beta remained active.")
                result = Activity.RESULT_OK
            } finally {
                runOnMainSync {
                    jobs.forEach { store.jobs.finish(it, 0) }
                    store.change { state ->
                        state.copy(windows = state.windows.filterNot { it.id in windows },
                            jobs = state.jobs.filterNot { it.id in jobs })
                    }
                }
                Thread.sleep(1000)
            }
        } catch (error: Throwable) {
            report.putString("failure", error.toString() + " " + error.stackTrace.firstOrNull())
        } finally {
            scope.cancel()
            runBlocking { withTimeoutOrNull(10_000) { terminal.join() } }
        }
        finish(result, report)
    }
}
