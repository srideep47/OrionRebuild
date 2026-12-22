package com.legion.orion.rebuild.ui.shell

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.legion.orion.rebuild.MainActivity
import com.legion.orion.rebuild.ui.VoicePermission
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.OrionMotion
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.ShellStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val QUIET_CALL_MS = 180_000L
internal val LocalStartLive = staticCompositionLocalOf<(LiveKeyStore.Revision) -> Unit> { {} }
internal val LocalStartDesk = staticCompositionLocalOf<(LiveKeyStore.Revision, String) -> Unit> { { _, _ -> } }
private class LiveStart(val input: LiveInput, val key: LiveKeyStore.Revision, val typed: String? = null)
internal const val STAGE_EXIT = 200
internal enum class Vision { Off, Screen, Front, Rear }

@Composable
internal fun OrionLiveHost(
    activity: MainActivity, audio: (suspend GeminiDuplex.() -> Unit)? = null, content: @Composable () -> Unit,
) {
    var call by remember { mutableStateOf<GeminiDuplex?>(null) }
    var status by remember { mutableStateOf("") }
    var input by remember { mutableStateOf(LiveInput()) }
    var interrupted by remember { mutableStateOf<LiveDraft?>(null) }
    var desk by remember { mutableStateOf<DeskController?>(null) }
    var typed by remember { mutableStateOf<String?>(null) }
    var muted by remember { mutableStateOf(false) }
    val sharing = remember { LiveVisionGate() }
    var ownerMode by remember { mutableStateOf(false) }
    var controlWanted by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf("") }
    // Full screen while you talk; a small pill while you or Orion work with windows.
    var stage by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var aware by remember { mutableStateOf(OwnerAccess.aware(activity)) }
    fun projectName(id: String?) = activity.desktopModel?.state?.value?.projects?.firstOrNull { it.id == id }?.name
    fun jobName(job: com.legion.orion.rebuild.shell.ShellJob) = if (job.kind != com.legion.orion.rebuild.shell.JobKind.Agent) job.kind.name else {
        val provider = com.legion.orion.rebuild.shell.ShellStore.get(activity).state.value.windows.firstOrNull { it.id == job.windowId }?.ui?.get("provider")
        com.legion.orion.rebuild.ui.Agent.entries.firstOrNull { it.name == provider }?.label ?: "Orion Agent"
    }
    fun releaseControl() {
        desk?.revoke()
        desk = null
        call?.control?.disable()
        controlWanted = false
        action = ""
    }
    val cameraRequest = remember { VoicePermission<Pair<GeminiDuplex, Vision>>() }
    val micRequest = remember { VoicePermission<LiveStart>() }
    DisposableEffect(activity, micRequest) {
        val unregister = activity.liveControls.registerPermission { micRequest.pending }
        onDispose { unregister() }
    }
    var camera by remember { mutableStateOf<LiveCamera?>(null) }
    val main = remember { Handler(Looper.getMainLooper()) }
    fun notice(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
    fun voiceBlocked(): Boolean {
        val reason = activity.liveControls.conflict() ?: return false
        if (activity.liveControls.prompt == null) notice(reason)
        return true
    }
    val store = remember(activity) { com.legion.orion.rebuild.shell.ShellStore.get(activity) }
    var resumeControl by remember { mutableStateOf(false) }
    val bubble = remember(activity) { LiveBubble(activity.applicationContext, { store.liveCall.value },
        { call?.let { maxOf(it.meter.value, it.voice.value) } ?: 0f }) {
        activity.startActivity(android.content.Intent(activity, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } }
    fun stop(unexpected: Boolean = false) {
        bubble.hide()
        store.endCall()
        resumeControl = false
        releaseControl()
        activity.liveControls.releaseCall()
        val current = call
        call = null
        interrupted = input.finish(unexpected)
        cameraRequest.cancel()
        micRequest.cancel()
        sharing.select(Vision.Off)
        camera?.close()
        camera = null
        seen = null
        current?.end()
    }
    fun connect(request: LiveStart) {
        if (!request.key.canStart) {
            notice("The key changed. Reopen Gemini Live to review it.")
            return
        }
        val stream = request.input
        if (call != null || interrupted != null || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (voiceBlocked() || !activity.liveControls.reserveCall()) return
        ownerMode = OwnerAccess.enabled(activity)
        controlWanted = ownerMode
        aware = OwnerAccess.aware(activity)
        val briefing = if (!aware) "" else liveBriefing(com.legion.orion.rebuild.shell.ShellStore.get(activity).state.value,
            java.text.SimpleDateFormat("EEEE HH:mm", java.util.Locale.ENGLISH).format(java.util.Date()), ::jobName, ::projectName)
        input = stream
        typed = request.typed
        val keyboardOnly = request.typed != null
        lateinit var session: GeminiDuplex
        session = GeminiDuplex(request.key, { fragment ->
            stream.capture(fragment)?.let { deliver -> main.post { if (call === session) deliver() } }
        }, if (keyboardOnly) LiveAudioFocus { AutoCloseable {} } else AndroidLiveAudioFocus(activity),
            audio = if (keyboardOnly) suspend {
                withContext(Dispatchers.Main) { if (call === session) status = "Live" }
                session.output.drain({}) { _, _, size -> size }
            } else audio?.let { streamAudio ->
            suspend {
                withContext(Dispatchers.Main) { if (call === session) status = "Live" }
                streamAudio(session)
            }
        }, briefing = briefing) { message, ended ->
            main.post {
                if (call === session) {
                    if (ended) { stop(unexpected = session.speechIntact); notice(message) } else if (session.active) status = message
                }
            }
        }
        muted = false
        stage = !keyboardOnly
        status = "Connecting"
        call = session
        session.start()
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val stream = micRequest.finish()
        if (stream != null) {
            if (it) connect(stream) else notice("Microphone permission is needed for Gemini Live.")
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val request = cameraRequest.finish()
        if (request != null && call === request.first && request.first.active) {
            if (it) sharing.select(request.second) else notice("Camera permission was declined.")
        }
    }
    fun select(source: Vision) {
        val owner = call?.takeIf { it.active } ?: return
        cameraRequest.cancel()
        camera?.close()
        camera = null
        seen = null
        // Orion must see the desktop, not its own call screen.
        if (source == Vision.Screen) stage = false
        sharing.select(Vision.Off)
        if (source == Vision.Front || source == Vision.Rear) {
            if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                val launched = cameraRequest.request(owner to source) {
                    cameraPermission.launch(Manifest.permission.CAMERA)
                }
                if (!launched) notice("Camera permission is unavailable. Try again in a moment.")
                return
            }
        }
        sharing.select(source)
    }
    fun toggleMute() {
        val session = call ?: return
        if (!muted) {
            val resume = controlWanted
            releaseControl()
            controlWanted = resume
        }
        muted = !muted
        input.mute(muted)
        session.mute(muted)
        // Outside Orion nothing recomposes, so the notification is told directly.
        if (store.liveCall.value != null) store.showCall(com.legion.orion.rebuild.shell.OngoingCall(muted, ::toggleMute, { stop() }))
    }
    LaunchedEffect(call, status == "Live") {
        if (call != null && status == "Live" && typed == null &&
            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            store.showCall(com.legion.orion.rebuild.shell.OngoingCall(muted, ::toggleMute, { stop() }))
    }
    DisposableEffect(activity) {
        var quiet: kotlinx.coroutines.Job? = null
        /** The conversation goes on, but nothing is seen or controlled, and silence ends it before it costs money. */
        fun leave() {
            val session = call
            if (session == null || !session.active || store.liveCall.value == null) { stop(); return }
            select(Vision.Off)
            bubble.show()
            quiet?.cancel()
            quiet = activity.lifecycleScope.launch {
                var heard = android.os.SystemClock.elapsedRealtime()
                while (call === session) {
                    kotlinx.coroutines.delay(500)
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (!muted && session.meter.value > .12f || session.voice.value > .04f) heard = now
                    if (now - heard > QUIET_CALL_MS) { stop(); notice("The call ended after three quiet minutes.") }
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) { resumeControl = controlWanted; releaseControl() }
            if (event == Lifecycle.Event.ON_STOP) leave()
            if (event == Lifecycle.Event.ON_START) { quiet?.cancel(); bubble.hide() }
            if (event == Lifecycle.Event.ON_RESUME && call != null) { controlWanted = resumeControl; resumeControl = false }
        }
        val detachFocus = sharing.observeFocus(activity) { if (desk != null) releaseControl() }
        activity.lifecycle.addObserver(observer)
        onDispose {
            detachFocus()
            activity.lifecycle.removeObserver(observer)
            stop()
        }
    }
    val session = call
    val source = sharing.source
    val capture = sharing.capture
    // Media capture never grants authority. Only a locally started session can own this controller.
    LaunchedEffect(session, status, muted, controlWanted) {
        if (session == null || status != "Live" || !session.active || muted || !controlWanted ||
            call !== session || desk != null) return@LaunchedEffect
        val controller = DeskController(activity, LiveDesktop(activity), trusted = ownerMode)
        desk = controller
        session.control.enableInteractive { command, current ->
            // Clear the desktop before anything on it is read or moved.
            if (stage) {
                stage = false
                kotlinx.coroutines.delay(STAGE_EXIT + 60L)
            }
            val result = controller.perform(command) {
                current() && session.active && controller === desk && controlWanted && !muted
            }
            if (controller === desk) action = when {
                result.optBoolean("active") -> "Task running"
                result.has("success") -> if (result.optBoolean("success")) "Task finished" else "Check Activity"
                else -> result.optString("message", result.optString("error", "Action blocked"))
            }
            result
        }
    }
    // Orion speaks first when work finishes, fails or needs an answer.
    LaunchedEffect(session, status == "Live", aware) {
        if (session == null || status != "Live" || !aware || !ownerMode) return@LaunchedEffect
        val shell = com.legion.orion.rebuild.shell.ShellStore.get(activity).state
        val watch = LiveWatch(shell.value, System.currentTimeMillis(), ::jobName, ::projectName)
        val queue = linkedMapOf<String, LiveNews>()
        val arrived = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        fun add(news: List<LiveNews>) {
            news.forEach { queue[it.job] = it }
            if (news.isNotEmpty()) arrived.trySend(Unit)
        }
        add(watch.waiting())
        launch { shell.collect { add(watch.next(it)) } }
        for (signal in arrived) while (queue.isNotEmpty()) {
            // Several jobs often end together. Say them once, and only in a quiet moment.
            kotlinx.coroutines.delay(1200)
            queue.values.removeAll { !watch.current(it) || desk?.told(it.job) == true }
            if (queue.isNotEmpty() && session.announce(liveEvent(queue.values))) queue.clear()
        }
    }
    var progress by remember { mutableStateOf("") }
    LaunchedEffect(desk) {
        progress = ""
        val controller = desk ?: return@LaunchedEffect
        if (activity.desktopModel != null) controller.progress.collect { next ->
            if (progress.isNotEmpty() && next.isEmpty() && action == "Task running") action = "Check Activity"
            progress = next
        }
    }
    val mediaReady = session?.mediaReady?.collectAsStateWithLifecycle()?.value == true
    LaunchedEffect(session, capture, mediaReady) {
        if (!mediaReady || !session.active || capture == null || source != Vision.Screen) return@LaunchedEffect
        try {
            shareOrion(activity, capture, { session.canCapture(capture) }) { jpeg ->
                withContext(Dispatchers.Default) { session.frame(jpeg, capture) }
            }
        }
        catch (e: CancellationException) { throw e }
        catch (error: Exception) {
            if (capture.valid && call === session && session.active) {
                sharing.select(Vision.Off)
                val reason = (error as? ScreenCopyFailure)?.message ?: "Screen sharing unavailable."
                notice("$reason Screen sharing stopped.")
            }
        }
    }
    DisposableEffect(session, capture, mediaReady) {
        val active = if (mediaReady && session.active && capture != null && (source == Vision.Front || source == Vision.Rear)) {
            lateinit var opened: LiveCamera
            opened = LiveCamera(activity, source == Vision.Front, { session.canCapture(capture) }, { jpeg ->
                session.frame(jpeg, capture)
                // Show exactly the picture that was sent. It is kept in memory only.
                val shown = jpeg?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
                if (shown != null) main.post { if (capture.valid && call === session) seen = shown.asImageBitmap() }
            }) { reason ->
                main.post {
                    if (camera === opened && capture.valid && call === session) {
                        sharing.select(Vision.Off)
                        notice("$reason. Camera sharing stopped.")
                    }
                }
            }
            camera = opened
            opened.start()
            opened
        } else null
        onDispose { active?.close(); if (camera === active) camera = null }
    }
    val start = remember(activity) {
        { revision: LiveKeyStore.Revision ->
            // Pin the initiating desktop choice before a delayed microphone permission result.
            val origin = activity.voiceDestination?.invoke()
            val request = LiveStart(LiveInput(origin) { revision.canStart }, revision)
            if (!revision.canStart) notice("The key changed. Reopen Gemini Live to review it.")
            else if (call != null) notice("A call is already active")
            else if (interrupted != null) notice("Review or discard the interrupted voice draft first.")
            else if (voiceBlocked()) Unit
            else if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) connect(request)
            else if (!micRequest.pending) {
                val launched = micRequest.request(request) { microphone.launch(Manifest.permission.RECORD_AUDIO) }
                if (!launched) notice("Microphone permission is unavailable. Try again in a moment.")
            }
        }
    }
    val startDesk: (LiveKeyStore.Revision, String) -> Unit = { revision, prompt ->
        val origin = activity.voiceDestination?.invoke()
        connect(LiveStart(LiveInput(origin) { revision.canStart }, revision, prompt))
    }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalStartLive provides start, LocalStartDesk provides startDesk,
            LocalLiveControls provides activity.liveControls) { content() }
        ReadingConflictDialog(activity.liveControls)
        if (session != null) key(session) {
            val transcript = input.draft
            var dockBottom by remember { mutableStateOf(false) }
            LiveCallPanel(activity, status, source, muted, transcript, stage = stage, setStage = { stage = it }, seen = seen,
                aware = aware.takeIf { ownerMode }, setAware = { OwnerAccess.setAware(activity, it); aware = it },
                modifier = Modifier.align(if (dockBottom) Alignment.BottomCenter else Alignment.TopCenter),
                dockBottom = dockBottom, movePanel = { dockBottom = !dockBottom },
                session = session, keyboardRequest = typed, review = desk?.review,
                frame = capture?.state ?: FrameState.Paused, meter = session.meter,
                controlling = desk != null, ownerMode = ownerMode, action = progress.ifBlank { action },
                toggleControl = {
                    if (call === session && session.active && !muted) {
                        if (controlWanted) releaseControl() else controlWanted = true
                    }
                },
                toggleMute = { if (call === session) toggleMute() },
                select = { if (call === session) select(it) },
                validDraft = { call === session && session.active && input.draft === transcript },
                clear = { if (call === session && session.active && input.draft === transcript) input.clear(activity.voiceDestination?.invoke()) },
                end = { if (call === session) stop() })
        }
        interrupted?.let { draft ->
            InterruptedLiveReview(activity, draft, Modifier.align(Alignment.TopCenter),
                valid = { interrupted === draft && call == null },
                dismiss = { if (interrupted === draft) interrupted = null })
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun LiveCallPanel(
    activity: MainActivity, status: String, vision: Vision, muted: Boolean, transcript: LiveDraft,
    modifier: Modifier = Modifier, toggleMute: () -> Unit, select: (Vision) -> Unit,
    clear: () -> Unit, end: () -> Unit, onTransferred: () -> Unit = end,
    validDraft: () -> Boolean = { true }, frame: FrameState = FrameState.Paused,
    meter: kotlinx.coroutines.flow.StateFlow<Float>? = null,
    controlling: Boolean = false, ownerMode: Boolean = false, action: String = "", toggleControl: (() -> Unit)? = null,
    dockBottom: Boolean = false, movePanel: (() -> Unit)? = null,
    session: GeminiDuplex? = null, keyboardRequest: String? = null, review: DeskReview? = null,
    stage: Boolean = true, setStage: ((Boolean) -> Unit)? = null, seen: androidx.compose.ui.graphics.ImageBitmap? = null,
    aware: Boolean? = null, setAware: (Boolean) -> Unit = {},
) {
    val inputManager = androidx.compose.ui.platform.LocalInputModeManager.current
    val muteFocus = remember { FocusRequester() }
    val latestFrame by rememberUpdatedState(frame)
    DisposableEffect(activity, status, vision, muted) {
        val controls = activity.liveControls.install(status == "Live", muted, vision, toggleMute,
            stopSharing = { select(Vision.Off) }, end = end, frame = { latestFrame }, keyboardOnly = keyboardRequest != null)
        onDispose { controls.detach() }
    }
    DisposableEffect(activity, status, inputManager) {
        val focus: () -> Boolean = {
            if (status == "Live") {
                inputManager.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
                muteFocus.requestFocus()
                true
            } else false
        }
        activity.focusLiveShortcut = focus
        onDispose { if (activity.focusLiveShortcut === focus) activity.focusLiveShortcut = null }
    }
    val caption = session?.caption?.collectAsStateWithLifecycle()?.value.orEmpty()
    // An approval is about the windows behind it, so it is asked from the pill.
    val full = stage && review == null
    if (!full && session != null && toggleControl != null && movePanel != null) LivePill(modifier, status, vision, frame, muted, controlling,
        ownerMode, action, muteFocus, toggleMute, select, toggleControl, end, dockBottom, movePanel, { setStage?.invoke(true) }, review,
        keyboardRequest != null, keyboardRequest.orEmpty(), session::sendText, caption, session.meter, session.voice)
    val latestReview by rememberUpdatedState<@Composable ColumnScope.() -> Unit> {
        LiveReview(activity, transcript, clear, onTransferred, valid = validDraft)
    }
    // The same in-memory review survives a resize or rotation during confirmation.
    val draftReview = remember { movableContentOf<ColumnScope> { scope -> latestReview(scope) } }
    androidx.compose.animation.AnimatedVisibility(full,
        enter = androidx.compose.animation.fadeIn(OrionMotion.enter(220)) + androidx.compose.animation.scaleIn(OrionMotion.enter(260), .94f),
        exit = androidx.compose.animation.fadeOut(OrionMotion.exit(STAGE_EXIT)) + androidx.compose.animation.scaleOut(OrionMotion.exit(STAGE_EXIT), .92f)) {
        LiveStage(status, muted, vision, frame, seen, meter, session?.voice, caption, transcript, keyboardRequest != null, controlling, muteFocus,
            minimize = setStage?.let { { it(false) } }, toggleMute, select, toggleControl, session?.let { it::sendText }, end, aware, setAware) { draftReview(this) }
    }
}

@Composable
internal fun InterruptedLiveReview(
    activity: MainActivity, draft: LiveDraft, modifier: Modifier = Modifier,
    valid: () -> Boolean, dismiss: () -> Unit,
) {
    Surface(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .padding(6.dp).widthIn(max = 640.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.large, tonalElevation = 8.dp, shadowElevation = 5.dp) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text("Call interrupted · temporary draft", style = MaterialTheme.typography.labelLarge)
            LiveReview(activity, draft, dismiss, dismiss, valid = valid, interrupted = true)
        }
    }
}

@Composable
internal fun ColumnScope.LiveReview(
    activity: MainActivity, transcript: LiveDraft, clear: () -> Unit, end: () -> Unit,
    valid: () -> Boolean = { true }, interrupted: Boolean = false,
) {
    if (transcript.text.isBlank() && !transcript.full) return
    var expanded by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<VoiceDecision?>(null) }
    val choice = result as? VoiceDecision.Choice
    val changed = choice != null && (choice.live !== transcript || transcript.full)
    fun review(confirmation: VoiceDecision.Choice?) {
        if (confirmation != null && result !== confirmation) return
        if (!valid() || transcript.full || (confirmation != null && changed)) {
            result = VoiceDecision.Changed
            return
        }
        result = activity.reviewVoiceDraft?.invoke(transcript, confirmation) ?: VoiceDecision.Busy
        if (result == VoiceDecision.Opened) end()
    }
    // Measure the action row first so a long transcript cannot push review or clear off screen.
    val scroll = remember { androidx.compose.foundation.ScrollState(0) }
    LaunchedEffect(result, expanded, changed, transcript.full) { scroll.scrollTo(0) }
    // Outside the scrolling transcript so expansion never hides the remaining budget.
    if (!interrupted) transcript.warning?.let { warning ->
        Text(warning, Modifier.zIndex(1f).padding(bottom = 4.dp),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
    }
    Column(Modifier.weight(1f, fill = false).heightIn(max = 144.dp).verticalScroll(scroll)) {
        val message = when {
            changed || result == VoiceDecision.Changed -> "The draft or destination changed. Review again."
            choice != null && interrupted -> "Keep both opens a separate voice draft. Nothing will run."
            choice != null -> "Ask Orion already has a draft. Choose Keep both to end the call and open a separate voice draft. Nothing will run."
            result == VoiceDecision.Full -> "Both drafts have text. Save or clear one in Ask Orion first."
            result == VoiceDecision.Busy && interrupted -> "Close open panels before reviewing."
            result == VoiceDecision.Busy -> "Close open panels first. Your call is still active."
            interrupted -> "Speech may be incomplete. Review before leaving this screen."
            else -> null
        }
        if (choice != null && !changed) {
            val shell by remember(activity) { ShellStore.get(activity) }.state.collectAsStateWithLifecycle()
            if (transcript.origin != choice.target) {
                Text("Started with " + (transcript.origin?.label(shell, emptyList(), true) ?: "unknown destination"),
                    style = MaterialTheme.typography.labelMedium, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Text("Review for " + choice.target.label(shell, emptyList(), true),
                style = MaterialTheme.typography.labelMedium, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (message != null) Text(message, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary)
        Text(if (transcript.full) "Draft full. Clear and repeat your request." else transcript.text,
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !transcript.full,
                onClickLabel = if (expanded) "Collapse transcript" else "Expand transcript") { expanded = !expanded },
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium)
    }
    Row {
        if (choice != null && !changed) {
            TextButton({ review(choice) }) { Text("Keep both") }
            TextButton({ result = null }) { Text("Cancel") }
        } else {
            TextButton({ review(null) }, enabled = !transcript.full, modifier = Modifier.weight(1f, fill = false)) {
                Text(if (interrupted) "Review in Ask Orion" else "End & review in Ask Orion")
            }
            TextButton(clear) { Text(if (interrupted) "Discard" else "Clear") }
        }
    }
}
