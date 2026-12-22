package com.legion.orion.rebuild.ui.shell

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberResultSpeech(controller: ResultSpeech? = null): ResultSpeech {
    val app = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val audio = LocalLiveControls.current
    val speech = controller ?: remember(app, audio) { ResultSpeech(audio, AndroidLiveAudioFocus(app)) { AndroidResultSpeaker(app) } }
    val owner = speech.deadlineKey
    val playing = speech.speaking
    val segment = speech.segment
    LaunchedEffect(owner, playing, segment) {
        if (owner != null) {
            delay(if (playing) 90_000L else 10_000L)
            speech.timeout(owner, playing, segment)
        }
    }
    DisposableEffect(lifecycle, speech) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) speech.stop()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            speech.stop()
        }
    }
    return speech
}

private class AndroidResultSpeaker(private val app: Context) : ResultSpeaker {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var engine: TextToSpeech? = null

    override fun play(text: String, started: () -> Unit, finished: (String?) -> Unit) {
        val failure = "Speech playback is unavailable."
        engine = TextToSpeech(app) { status ->
            // Some engines report initialization failure before the constructor returns.
            main.post {
                val tts = engine ?: return@post
                if (status != TextToSpeech.SUCCESS) {
                    finished(failure)
                    return@post
                }
                scope.launch {
                    val voice = withContext(Dispatchers.IO) {
                        runCatching {
                            tts.voices.orEmpty().filter {
                                it.locale.language == Locale.ENGLISH.language &&
                                    !it.isNetworkConnectionRequired &&
                                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                            }.maxByOrNull { it.locale.country == Locale.getDefault().country }
                        }.getOrNull()
                    }
                    if (voice == null) {
                        finished("No installed offline English voice. Check Android speech settings.")
                        return@launch
                    }
                    val parts = SpeechSequence(text, minOf(800, TextToSpeech.getMaxSpeechInputLength()))
                    fun advance() {
                        if (engine !== tts) return
                        val block = parts.next()
                        if (block == null) {
                            finished(null)
                            return
                        }
                        val ok = runCatching {
                            tts.speak(block, TextToSpeech.QUEUE_FLUSH, null, parts.pending) == TextToSpeech.SUCCESS
                        }.getOrDefault(false)
                        if (!ok) finished(failure)
                    }
                    val listener = object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {
                            main.post { if (engine === tts && id != null && id == parts.pending) started() }
                        }
                        override fun onDone(id: String?) {
                            main.post { if (engine === tts && parts.complete(id)) advance() }
                        }
                        private fun end(id: String?, error: String?) {
                            main.post { if (engine === tts && parts.complete(id)) finished(error) }
                        }
                        override fun onStop(id: String?, interrupted: Boolean) = end(id, null)
                        @Deprecated("Android legacy callback")
                        override fun onError(id: String?) = end(id, failure)
                        override fun onError(id: String?, code: Int) = end(id, failure)
                    }
                    val ready = runCatching {
                        tts.setAudioAttributes(liveAudioAttributes()) == TextToSpeech.SUCCESS &&
                            tts.setVoice(voice) == TextToSpeech.SUCCESS &&
                            tts.setOnUtteranceProgressListener(listener) == TextToSpeech.SUCCESS
                    }.getOrDefault(false)
                    if (ready) advance() else finished(failure)
                }
            }
        }
    }

    override fun release() {
        scope.cancel()
        val tts = engine ?: return
        engine = null
        runCatching { tts.stop() }
        tts.shutdown()
    }
}
