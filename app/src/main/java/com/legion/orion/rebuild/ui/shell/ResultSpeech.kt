package com.legion.orion.rebuild.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One engine per user request. All callbacks reach the owner on the main thread. */
internal interface ResultSpeaker {
    fun play(text: String, started: () -> Unit, finished: (error: String?) -> Unit)
    fun release()
}

internal class ResultSpeech(
    private val audio: LiveControlSlot? = null,
    private val focus: LiveAudioFocus? = null,
    private val create: () -> ResultSpeaker,
) {
    private var lease: AutoCloseable? = null
    private var unregister: (() -> Unit)? = null
    private var current: ResultSpeaker? by mutableStateOf(null)
    val active get() = current != null
    var speaking by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val deadlineKey get() = current
    var segment by mutableStateOf(0)
        private set

    fun read(text: String) {
        stop()
        if (text.isBlank()) return
        audio?.conflict()?.let { reason ->
            error = reason
            return
        }
        val speaker = runCatching(create).getOrElse {
            error = "Speech playback is unavailable."
            return
        }
        current = speaker
        // Reserve through engine startup too, before the first audio callback.
        unregister = audio?.registerReading { if (current === speaker) stop() }
        val audioFocus = focus
        if (audioFocus != null) {
            val grant = runCatching {
                audioFocus.acquire { reason ->
                    if (current === speaker) stop("$reason. Reading stopped.")
                }
            }.getOrNull()
            // A route change can end this read while the focus request is still returning.
            if (current !== speaker) {
                runCatching { grant?.close() }
                return
            }
            if (grant == null) {
                stop("Audio focus unavailable. Try reading again later.")
                return
            }
            lease = grant
        }
        runCatching {
            speaker.play(text, {
                if (current === speaker) {
                    speaking = true
                    segment++
                }
            }) { message ->
                if (current === speaker) stop(message)
            }
        }.onFailure {
            if (current === speaker) stop("Could not read this result.")
        }
    }

    fun timeout(owner: ResultSpeaker, wasSpeaking: Boolean, expectedSegment: Int = segment) {
        if (current === owner && speaking == wasSpeaking && segment == expectedSegment) stop("Speech playback timed out.")
    }

    fun stop(message: String? = null) {
        val speaker = current
        val grant = lease
        lease = null
        unregister?.invoke()
        unregister = null
        current = null
        speaking = false
        segment = 0
        error = message
        runCatching { speaker?.release() }
        runCatching { grant?.close() }
    }
}
