package com.legion.orion.rebuild.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.legion.orion.rebuild.ui.shell.OrionScreenCapturer
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Full-screen zoomable lightbox for AI-generated screenshots, user photos, and inspected images.
 */
@Composable
internal fun MediaImageLightbox(
    file: File,
    onOpenExternal: (() -> Unit)? = null,
    onAttachToReply: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var scale by remember(file.path) { mutableFloatStateOf(1f) }
    var offsetX by remember(file.path) { mutableFloatStateOf(0f) }
    var offsetY by remember(file.path) { mutableFloatStateOf(0f) }
    val bitmap = remember(file.path, file.lastModified()) {
        runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, opts)
            var sample = 1
            while (opts.outWidth / sample > 2048 || opts.outHeight / sample > 2048) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f)),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = file.name,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(file.path) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val next = (scale * zoom).coerceIn(1f, 5f)
                                scale = next
                                if (next > 1f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        }
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY,
                        ),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text(
                    "Unable to render ${file.name}",
                    Modifier.align(Alignment.Center),
                    style = OrionType.body,
                    color = Color.White,
                )
            }

            // Top lightbox bar
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = OrionType.rowTitle.copy(color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${formatByteSize(file.length())} · Pinch to zoom", style = OrionType.secondary.copy(fontSize = 11.sp))
                }
                if (onAttachToReply != null) {
                    PillButton("Discuss", { onAttachToReply(); onDismiss() }, style = PillStyle.Tinted)
                }
                if (onOpenExternal != null) {
                    PillButton("Open", onOpenExternal, style = PillStyle.Neutral)
                }
                PillButton("Close", onDismiss, style = PillStyle.Primary)
            }
        }
    }
}

internal class VoiceInputController(
    val isListening: Boolean,
    val finishing: Boolean,
    val cancel: () -> Unit,
    val isAudioClipRecording: Boolean,
    val statusText: String?,
    val toggle: () -> Unit,
)

/**
 * Provides live speech-to-text dictation via Android [SpeechRecognizer] when available,
 * with automatic fallback to recording an `.m4a` voice note into `orion-attachments/` so
 * devices without Google Speech Services still support voice input cleanly.
 */
@Composable
internal fun rememberVoiceInputController(
    project: Project?,
    model: WorkspaceViewModel,
    onTranscriptDelta: (String) -> Unit,
    onAudioFileRecorded: (String) -> Unit,
): VoiceInputController {
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val transcript by rememberUpdatedState(onTranscriptDelta)
    var session by remember { mutableStateOf<Dictation?>(null) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var clip by remember { mutableStateOf<File?>(null) }
    val permission = remember { VoicePermission<Unit>() }

    val live = com.legion.orion.rebuild.ui.shell.LocalLiveControls.current
    val inputBusy = remember { { session != null || recorder != null } }
    DisposableEffect(live, inputBusy) {
        val unregister = live?.registerInput(inputBusy)
        val clearPermission = live?.registerPermission { permission.pending }
        onDispose { unregister?.invoke(); clearPermission?.invoke() }
    }
    fun blocked(): Boolean {
        val reason = live?.conflict(inputBusy) ?: return false
        if (live.prompt == null) model.notice(reason)
        return true
    }

    fun stopClipRecording(keep: Boolean) {
        val rec = recorder ?: return
        recorder = null
        val file = clip
        clip = null
        val saved = runCatching { rec.stop() }.isSuccess
        runCatching { rec.release() }
        statusText = if (keep && !saved) "Recording failed. Try a longer clip." else null
        if (keep && saved && file != null) onAudioFileRecorded("orion-attachments/${file.name}")
        else runCatching { file?.delete() }
    }

    fun cancelInput() {
        permission.cancel()
        session?.cancel()
        stopClipRecording(keep = false)
        statusText = null
    }

    DisposableEffect(lifecycle, project?.id) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) cancelInput()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            cancelInput()
        }
    }
    val current = session
    val phase = current?.phase
    LaunchedEffect(current, phase) {
        if (current != null && phase != null && phase != Dictation.Phase.Closed) {
            kotlinx.coroutines.delay(phase.timeoutMs)
            current.timeout(phase)
        }
    }

    fun startSpeechOrAudio() {
        if (session != null || recorder != null || blocked() ||
            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        statusText = null
        val available = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrElse {
            statusText = "Cannot check speech services. Type instead."
            return
        }
        if (available) {
            val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrElse {
                statusText = "Speech recognition could not start. Type instead."
                return
            }
            val capture = Dictation(sr::stopListening, { cancel ->
                if (cancel) runCatching { sr.cancel() }
                sr.destroy()
            }) { words, message ->
                session = null
                statusText = message
                if (words != null) transcript(words)
            }
            session = capture
            val listener = object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = capture.ready()
                override fun onBeginningOfSpeech() = capture.ready()
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() = capture.finish(requestStop = false)
                override fun onError(error: Int) {
                    capture.fail(when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "No speech detected. Try again."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
                        else -> "Speech recognition failed. Try again or type."
                    })
                }
                private fun words(bundle: Bundle?) =
                    bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                override fun onResults(results: Bundle?) = capture.result(words(results))
                override fun onPartialResults(partialResults: Bundle?) = capture.partial(words(partialResults))
                override fun onEvent(eventType: Int, params: Bundle?) {}
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            runCatching {
                sr.setRecognitionListener(listener)
                sr.startListening(intent)
            }.onFailure { capture.fail("Speech recognition could not start. Type instead.") }
        } else if (project != null) {
            // Record a workspace audio clip fallback when Google Speech Services isn't installed
            val rec = runCatching {
                if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            }.getOrElse {
                statusText = "Audio recording is unavailable. Type instead."
                return
            }
            runCatching {
                val folder = File(project.root, "orion-attachments").apply { mkdirs() }
                val dest = File.createTempFile("voice-", ".m4a", folder)
                clip = dest
                rec.setAudioSource(MediaRecorder.AudioSource.MIC)
                rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                rec.setAudioEncodingBitRate(64000)
                rec.setAudioSamplingRate(16000)
                rec.setOutputFile(dest.absolutePath)
                rec.prepare()
                rec.start()
                recorder = rec
                statusText = "Recording audio…"
            }.onFailure {
                runCatching { rec.release() }
                runCatching { clip?.delete() }
                clip = null
                statusText = "Could not start audio recording. Type instead."
                model.notice(statusText)
            }
        } else {
            statusText = "Speech recognition is unavailable on this device."
            model.notice(statusText)
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (permission.finish() != null) {
            if (granted) startSpeechOrAudio()
            else {
                statusText = "Microphone permission denied. You can still type."
                model.notice(statusText)
            }
        }
    }

    return VoiceInputController(
        isListening = current != null,
        finishing = phase == Dictation.Phase.Finishing,
        isAudioClipRecording = recorder != null,
        statusText = current?.status ?: statusText,
        cancel = ::cancelInput,
        toggle = {
            val active = session
            when {
                active?.phase == Dictation.Phase.Finishing -> active.cancel()
                active != null -> active.finish(requestStop = true)
                recorder != null -> stopClipRecording(keep = true)
                permission.pending || blocked() -> Unit
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                    startSpeechOrAudio()
                else -> {
                    val launched = permission.request(Unit) { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                    if (!launched) model.notice("Microphone permission is unavailable. Try again in a moment.")
                }
            }
        },
    )
}

/**
 * Unified multimodal attachment & context sheet for AI chats:
 * Images, Camera photo, Screen Capture (screen share), Video clips (with frame thumbnail), & Workspace files.
 */
@Composable
internal fun MultimodalAttachSheet(
    project: Project?,
    model: WorkspaceViewModel,
    onAttached: (String) -> Unit,
    onOpenWorkspaceFiles: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cameraTempUri by remember { mutableStateOf<Uri?>(null) }
    var busyLabel by remember { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && project != null) {
            model.importAgentContextFile(project, uri) { rel ->
                onAttached(rel)
                onDismiss()
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && project != null) {
            busyLabel = "Importing video & frame…"
            model.importAgentContextFile(project, uri) { rel ->
                onAttached(rel)
                scope.launch {
                    extractVideoPosterFrame(project, rel)?.let { posterRel -> onAttached(posterRel) }
                    busyLabel = null
                    onDismiss()
                }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = cameraTempUri
        if (saved && uri != null && project != null) {
            model.importAgentContextFile(project, uri) { rel ->
                onAttached(rel)
                onDismiss()
            }
        }
    }

    val anyFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && project != null) {
            model.importAgentContextFile(project, uri) { rel ->
                onAttached(rel)
                onDismiss()
            }
        }
    }

    OrionSheet("Add to prompt", onDismiss, subtitle = "Multimodal input & workspace context") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (busyLabel != null) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(OrionColors.surface2).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OrionActivitySpinner(size = 16.dp, color = OrionColors.accentText)
                    Text(busyLabel!!, style = OrionType.body, color = OrionColors.label)
                }
            }
            if (project != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaActionTile(
                        title = "Image",
                        subtitle = "Photo / PNG",
                        icon = OrionIcons.Photo,
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.weight(1f),
                    ) {
                        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    MediaActionTile(
                        title = "Camera",
                        subtitle = "Take photo",
                        icon = OrionIcons.Camera,
                        tint = Color(0xFF34D399),
                        modifier = Modifier.weight(1f),
                    ) {
                        val tmp = File(context.cacheDir, "cam-${System.currentTimeMillis()}.jpg")
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tmp)
                        cameraTempUri = uri
                        cameraLauncher.launch(uri)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaActionTile(
                        title = "Share Screen",
                        subtitle = "Capture preview/app",
                        icon = OrionIcons.Monitor,
                        tint = Color(0xFFA78BFA),
                        modifier = Modifier.weight(1f),
                    ) {
                        busyLabel = "Capturing Orion screen…"
                        scope.launch {
                            val dir = File(project.root, "orion-attachments").apply { mkdirs() }
                            val name = "screen-${System.currentTimeMillis()}.png"
                            val out = File(dir, name)
                            val res = OrionScreenCapturer.captureAppWindow(out)
                            busyLabel = null
                            if (res.isSuccess) {
                                onAttached("orion-attachments/$name")
                                onDismiss()
                            } else {
                                model.notice(res.exceptionOrNull()?.message ?: "Screen capture failed.")
                            }
                        }
                    }
                    MediaActionTile(
                        title = "Video",
                        subtitle = "Clip + key frame",
                        icon = OrionIcons.Video,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.weight(1f),
                    ) {
                        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                }
                ListCard(color = OrionColors.surface2) {
                    OrionRow("Workspace files & folders", leading = { Icon(OrionIcons.Files, null, Modifier.size(18.dp), tint = OrionColors.accentText) }, divider = true) {
                        onOpenWorkspaceFiles()
                    }
                    OrionRow("Import any document or audio", leading = { Icon(OrionIcons.Download, null, Modifier.size(18.dp), tint = OrionColors.label) }) {
                        anyFilePicker.launch(arrayOf("*/*"))
                    }
                }
            } else {
                Text("Open a project workspace to attach media or files.", style = OrionType.secondary)
            }
        }
    }
}

@Composable
private fun MediaActionTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(OrionColors.surface2)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(17.dp), tint = tint)
        }
        Text(title, style = OrionType.rowTitle.copy(fontSize = 14.sp), color = OrionColors.label)
        Text(subtitle, style = OrionType.secondary.copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private suspend fun extractVideoPosterFrame(project: Project, relativeVideoPath: String): String? = withContext(Dispatchers.IO) {
    runCatching {
        val videoFile = File(project.root, relativeVideoPath)
        if (!videoFile.isFile) return@runCatching null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            val frame = retriever.getFrameAtTime(0L) ?: return@runCatching null
            val thumbName = videoFile.nameWithoutExtension + "-frame.jpg"
            val thumbFile = File(videoFile.parentFile, thumbName)
            FileOutputStream(thumbFile).use { out ->
                frame.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            frame.recycle()
            "orion-attachments/$thumbName"
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
}
