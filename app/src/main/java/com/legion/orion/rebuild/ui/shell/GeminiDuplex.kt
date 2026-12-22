package com.legion.orion.rebuild.ui.shell

import android.annotation.SuppressLint
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.utf8Size
import okhttp3.*
import okio.ByteString
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private class LiveAudioOverload : Exception()

internal object LiveWire {
    const val MAX_MESSAGE_SIZE = 512_000
    const val endpoint = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    val setup = liveSetup
    fun media(video: Boolean, data: ByteArray): String {
        val kind = if (video) "video" else "audio"
        val mime = if (video) "image/jpeg" else "audio/pcm;rate=16000"
        // Only fixed field names, fixed MIME values and plain Base64. Avoid JSON slash escaping.
        val encoded = Base64.getEncoder().encodeToString(data)
        return """{"realtimeInput":{"$kind":{"mimeType":"$mime","data":"$encoded"}}}"""
    }

    fun parse(message: String, ready: () -> Unit, interrupt: () -> Unit, audio: (ByteArray) -> Unit, input: (String) -> Unit = {}): JSONObject {
        if (message.length > MAX_MESSAGE_SIZE ||
            (message.length > MAX_MESSAGE_SIZE / 3 && message.utf8Size() > MAX_MESSAGE_SIZE)) throw LiveAudioOverload()
        val event = JSONObject(message)
        check(!event.has("error"))
        val setup = event.has("setupComplete")
        if (setup) check(event.optJSONObject("setupComplete") != null)
        val content = if (event.has("serverContent")) event.getJSONObject("serverContent") else null
        val transcription = content?.takeIf { it.has("inputTranscription") }?.getJSONObject("inputTranscription")
        val fragment = transcription?.takeUnless { it.isNull("text") }?.let { it.get("text") as String }
        val interrupted = content?.optBoolean("interrupted") == true
        val turn = content?.takeIf { !interrupted && it.has("modelTurn") }?.getJSONObject("modelTurn")
        val parts = turn?.takeIf { it.has("parts") }?.getJSONArray("parts")
        // Do not expose setup, speech or any PCM until the entire event passes validation.
        val chunks = ArrayList<ByteArray>()
        var remaining = MAX_LIVE_PCM_BYTES
        if (parts != null) for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            if (!part.has("inlineData")) continue
            val inline = part.getJSONObject("inlineData")
            if (inline.optString("mimeType").startsWith("audio/pcm")) {
                val data = inline.get("data") as String
                if (data.isEmpty()) continue
                val padding = if (data.endsWith("==")) 2 else if (data.endsWith("=")) 1 else 0
                val size = (data.length - padding) * 3 / 4
                if (size > remaining) throw LiveAudioOverload()
                require(size > 0 && size % 2 == 0)
                val pcm = Base64.getDecoder().decode(data)
                require(pcm.size == size)
                remaining -= size
                chunks.add(pcm)
            }
        }
        if (event.has("toolCall") || event.has("toolCallCancellation")) {
            require(!setup && content == null && !(event.has("toolCall") && event.has("toolCallCancellation")))
        }
        if (setup) ready()
        if (interrupted) interrupt() else chunks.forEach(audio)
        if (fragment != null) input(fragment)
        return event
    }
}

internal class GeminiDuplex(
    private val key: LiveKeyStore.Revision,
    private val input: (String) -> Unit,
    private val focus: LiveAudioFocus,
    private val transport: WebSocket.Factory? = null,
    private val audio: (suspend () -> Unit)? = null,
    private val briefing: String = "",
    private val status: (String, Boolean) -> Unit,
) : WebSocketListener() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ended = AtomicBoolean()
    private val startedOnce = AtomicBoolean()
    private val startup = Any()
    private var setupReceived = false
    private var requestingFocus = false
    private val ready = MutableStateFlow(false)
    val mediaReady = ready.asStateFlow()
    val control = LiveControl()
    private val answer = MutableStateFlow("")
    val caption = answer.asStateFlow()
    @Volatile private var newReply = true
    fun sendText(text: String): Boolean {
        if (!active || !ready.value || text.isBlank() || text.length > 4096) return false
        val payload = JSONObject().put("realtimeInput", JSONObject().put("text", control.typed(text)))
        if (uplink?.send(payload.toString()) == true) return true
        control.finishTurn()
        return false
    }
    @Volatile private var playedAt = 0L
    /** Say something the user did not ask for. Refused while anyone is talking or working. */
    fun announce(event: String): Boolean {
        if (!active || !ready.value || !newReply || System.nanoTime() / 1_000_000 - playedAt < 1500 || !control.beginEvent()) return false
        return uplink?.send(JSONObject().put("realtimeInput", JSONObject().put("text", event)).toString()) == true
    }
    private val microphone = LiveMicGate()
    internal val output = LivePlayback()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var uplink: LiveUplink? = null
    @Volatile var speechIntact = true
        private set
    private val peak = MutableStateFlow(0f)
    val meter = peak.asStateFlow()
    private val spoken = MutableStateFlow(0f)
    /** Loudness of the reply now being played, for the light on the call screen. */
    val voice = spoken.asStateFlow()
    fun mute(muted: Boolean) {
        if (muted) control.disable()
        microphone.mute(muted)
        if (muted) peak.value = 0f
    }

    val active get() = !ended.get() && key.canStart

    fun start() {
        if (!startedOnce.compareAndSet(false, true) || ended.get()) return
        val subscription = key.onInvalidated { end("Key changed or unavailable. Reopen Gemini Live.") }
        scope.coroutineContext.job.invokeOnCompletion { subscription.dispose() }
        scope.launch {
            delay(20_000)
            if (!ready.value) transportLost("Connection timed out")
        }
        scope.launch {
            try {
                val started = key.start { token ->
                    if (active) {
                        val request = Request.Builder().url(LiveWire.endpoint).header("x-goog-api-key", token).build()
                        val ws = (transport ?: http).newWebSocket(request, this@GeminiDuplex)
                        // A factory may deliver setup or failure synchronously before returning.
                        val installed = synchronized(startup) {
                            if (ended.get()) false else {
                                uplink = LiveUplink(ws)
                                socket = ws
                                activateIfReady()
                                true
                            }
                        }
                        if (!installed) ws.cancel()
                    }
                }
                if (!started) {
                    end("Key changed or unavailable. Reopen Gemini Live.")
                    return@launch
                }
            } catch (_: Exception) { transportLost("Could not start Gemini Live") }
        }
    }

    // Called under startup. Both events are required and either can arrive first.
    private fun activateIfReady() {
        if (!active || !setupReceived || socket == null || requestingFocus) return
        requestingFocus = true
        scope.launch {
            try {
                val lease = focus.acquire { reason -> transportLost(reason) }
                    ?: return@launch transportLost("Audio focus unavailable")
                lease.use {
                    ensureActive()
                    synchronized(startup) {
                        if (!active) return@launch
                        ready.value = true
                    }
                    ensureActive()
                    if (active) audio?.invoke() ?: duplex()
                }
            } catch (_: Exception) { transportLost("Audio unavailable") }
        }
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        if (active && !webSocket.send(liveSetup(briefing))) transportLost()
    }
    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        if (!active) return
        if (bytes.size > LiveWire.MAX_MESSAGE_SIZE) return transportLost("Playback overloaded")
        val text = bytes.utf8()
        // A replacement character can mean malformed UTF-8. Only recheck this rare case.
        if ('\uFFFD' in text && !bytes.toByteArray().contentEquals(text.toByteArray())) {
            return transportLost("Invalid speech message")
        }
        onMessage(webSocket, text)
    }
    override fun onMessage(webSocket: WebSocket, text: String) {
        if (!active) return
        try {
            val event = LiveWire.parse(text, {
                synchronized(startup) {
                    setupReceived = true
                    activateIfReady()
                }
            }, output::interrupt, { if (active && !output.offer(it)) throw LiveAudioOverload() }) {
                if (active && ready.value) {
                    if (it.isNotBlank()) control.heard()
                    input(it)
                }
            }
            val content = event.optJSONObject("serverContent")
            content?.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let {
                answer.value = ((if (newReply) "" else answer.value) + it).takeLast(2000)
                newReply = false
            }
            if (content?.optBoolean("interrupted") == true) {
                newReply = true
                control.finishTurn()
            } else if (content?.optBoolean("turnComplete") == true) {
                newReply = true
                control.completeTurn()
            }
            event.optJSONObject("toolCallCancellation")?.let { control.cancel(it.getJSONArray("ids")) }
            event.optJSONObject("toolCall")?.let { tool ->
                val dispatch = control.receive(tool.getJSONArray("functionCalls"))
                scope.launch(Dispatchers.Main) {
                    dispatch.awaitSpeech()
                    if (!active || !ready.value || socket !== webSocket) return@launch
                    val reply = dispatch() ?: return@launch
                    if (active && uplink?.send(reply) != true) transportLost()
                }
            }
        } catch (_: LiveAudioOverload) { transportLost("Playback overloaded") }
        catch (_: Exception) { transportLost("Gemini Live rejected the session") }
    }
    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
        transportLost(if (response == null) "Connection failed" else "Connection failed (HTTP " + response.code + ")")
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        if (code == 1000 && webSocket.queueSize() == 0L) end("Session ended")
        else transportLost("Session ended ($code)")
    }

    private fun transportLost(reason: String = "Audio connection interrupted") {
        end("$reason. Incomplete speech discarded.", discardSpeech = true)
    }

    fun end(reason: String = "Call ended", discardSpeech: Boolean = false) {
        val closing = synchronized(startup) {
            if (!ended.compareAndSet(false, true)) return
            speechIntact = !discardSpeech
            ready.value = false
            socket.also { socket = null; uplink = null }
        }
        control.disable()
        scope.cancel()
        closing?.cancel()
        output.close()
        status(reason, true)
    }

    fun canCapture(capture: LiveVisionGate.Capture): Boolean {
        if (!capture.valid || !active || !ready.value) return false
        val ws = socket ?: return false
        if (ws.queueSize() < LiveUplink.VIDEO_BACKLOG) return true
        capture.report(FrameState.Throttled)
        return false
    }

    fun frame(jpeg: ByteArray?, capture: LiveVisionGate.Capture) {
        if (!canCapture(capture)) return
        if (jpeg == null || jpeg.isEmpty() || jpeg.size > LiveUplink.JPEG_LIMIT) {
            capture.report(FrameState.Waiting)
            return
        }
        if (!capture.needsUpload(jpeg)) return
        val message = LiveWire.media(true, jpeg)
        capture.enqueue {
            if (active) {
                val result = uplink?.video(message)
                if (result == null) transportLost() else capture.report(result, jpeg)
            }
        }
    }

    internal suspend fun captureToken() = microphone.awaitCapture()

    internal fun speech(token: Any, block: ByteArray, count: Int) {
        if (!active || !ready.value || !microphone.current(token)) return
        peak.value = micLevel(block, count)
        if (peak.value > .08f) control.signal()
        val message = LiveWire.media(false, if (count == block.size) block else block.copyOf(count))
        microphone.sendIfCurrent(token) {
            if (active && uplink?.send(message) != true) transportLost()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun duplex() = coroutineScope {
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val mono = AudioFormat.CHANNEL_IN_MONO
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, mono, pcm,
            maxOf(6400, AudioRecord.getMinBufferSize(16000, mono, pcm)))
        var echo: AcousticEchoCanceler? = null
        try {
            if (AcousticEchoCanceler.isAvailable()) echo = runCatching {
                AcousticEchoCanceler.create(mic.audioSessionId)?.apply { enabled = true }
            }.getOrNull()
            launch { play() }
            val block = ByteArray(1280)
            var announced = false
            while (isActive) {
                val token = captureToken()
                ensureActive()
                mic.startRecording()
                try {
                    check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                    if (!announced) {
                        status("Live", false)
                        announced = true
                    }
                    while (isActive && microphone.current(token)) {
                        val count = mic.read(block, 0, block.size)
                        check(count > 0)
                        if (isActive && microphone.current(token)) {
                            speech(token, block, count)
                        }
                    }
                } finally { mic.stop() }
                if (isActive && active && uplink?.send("""{"realtimeInput":{"audioStreamEnd":true}}""") != true) transportLost()
            }
        } finally {
            echo?.release()
            mic.release()
        }
    }

    private suspend fun play() {
        val track = AudioTrack.Builder().setAudioAttributes(liveAudioAttributes())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(4800, AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT))).build()
        try {
            currentCoroutineContext().ensureActive()
            track.play()
            output.drain(flush = {
                track.pause()
                track.flush()
                if (active) track.play()
            }) { data, offset, size ->
                spoken.value = micLevel(data, size, offset)
                playedAt = System.nanoTime() / 1_000_000
                track.write(data, offset, size, AudioTrack.WRITE_BLOCKING)
            }
        } finally {
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                track.flush()
            } finally { track.release() }
        }
    }

    private companion object {
        val http by lazy { OkHttpClient.Builder().followRedirects(false).pingInterval(20, TimeUnit.SECONDS).build() }
    }
}
