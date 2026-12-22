package com.legion.orion.rebuild.ui.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

internal fun interface LiveAudioFocus {
    fun acquire(interrupt: (String) -> Unit): AutoCloseable?
}

/** Interruption ends the call or narration. Focus gain must never resume it. */
internal class LiveFocusEvents(private val interrupt: (String) -> Unit) {
    private val listening = AtomicBoolean(true)
    fun stop() { listening.set(false) }
    private fun notifyOnce(message: String) {
        if (listening.compareAndSet(true, false)) interrupt(message)
    }

    fun focus(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> notifyOnce("Another app needs audio")
        }
    }

    fun noisy() = notifyOnce("Audio output disconnected")

    fun acquire(register: () -> Unit, unregister: () -> Unit, request: () -> Boolean,
                abandon: () -> Unit): AutoCloseable? {
        register()
        var granted = false
        try {
            if (!listening.get() || !request()) return null
            granted = true
            val released = AtomicBoolean()
            return AutoCloseable {
                if (released.compareAndSet(false, true)) {
                    stop()
                    try { abandon() } finally { unregister() }
                }
            }
        } finally {
            if (!granted) {
                stop()
                unregister()
            }
        }
    }
}

internal fun liveAudioAttributes(): AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

internal class AndroidLiveAudioFocus(context: Context) : LiveAudioFocus {
    private val app = context.applicationContext

    override fun acquire(interrupt: (String) -> Unit): AutoCloseable? {
        val manager = app.getSystemService(AudioManager::class.java) ?: return null
        val events = LiveFocusEvents(interrupt)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(liveAudioAttributes())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(events::focus, Handler(Looper.getMainLooper()))
            .build()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) events.noisy()
            }
        }
        return events.acquire(
            register = {
                ContextCompat.registerReceiver(app, receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED)
            },
            unregister = { app.unregisterReceiver(receiver) },
            request = { manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED },
            abandon = { manager.abandonAudioFocusRequest(focus) },
        )
    }
}
