package com.legion.orion.rebuild.ui.shell

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** A read that straddles mute and unmute must never become part of the next capture. */
internal class LiveMicGate {
    private val capture = MutableStateFlow<Any?>(Any())

    @Synchronized fun mute(muted: Boolean) {
        if (muted) capture.value = null
        else if (capture.value == null) capture.value = Any()
    }

    suspend fun awaitCapture(): Any = requireNotNull(capture.first { it != null })
    fun current(token: Any) = capture.value === token

    @Synchronized fun sendIfCurrent(token: Any, send: () -> Unit) {
        if (current(token)) send()
    }
}

// Four seconds of 24 kHz mono PCM16, including the entire block being written.
internal const val MAX_LIVE_PCM_BYTES = 4 * 24_000 * 2

/** One WebSocket callback producer, one audio consumer. Interrupt wakes idle playback too. */
internal class LivePlayback {
    private data class Block(val generation: Long, val bytes: ByteArray?)
    private val retained = AtomicInteger()
    internal val retainedBytes get() = retained.get()
    private val queue = Channel<Block>(160, onUndeliveredElement = ::release)
    @Volatile private var generation = 0L

    private fun release(block: Block) {
        block.bytes?.let { retained.addAndGet(-it.size) }
    }

    fun offer(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size % 2 != 0 || bytes.size > MAX_LIVE_PCM_BYTES - retainedBytes) return false
        // Only this producer reserves bytes. The consumer and cancellation can only release them.
        retained.addAndGet(bytes.size)
        val block = Block(generation, bytes)
        if (queue.trySend(block).isSuccess) return true
        // trySend does not call onUndeliveredElement on failure.
        release(block)
        return false
    }

    fun interrupt() {
        generation++
        while (true) release(queue.tryReceive().getOrNull() ?: break)
        queue.trySend(Block(generation, null))
    }

    fun close() = queue.cancel()

    suspend fun drain(flush: () -> Unit, write: (ByteArray, Int, Int) -> Int) {
        try {
            for (block in queue) {
                try {
                    currentCoroutineContext().ensureActive()
                    if (block.generation != generation) continue
                    val bytes = block.bytes
                    if (bytes == null) {
                        flush()
                        continue
                    }
                    var offset = 0
                    while (offset < bytes.size && block.generation == generation) {
                        currentCoroutineContext().ensureActive()
                        val count = minOf(960, bytes.size - offset)
                        val written = write(bytes, offset, count)
                        check(written in 1..count)
                        offset += written
                    }
                } finally { release(block) }
            }
        } finally { close() }
    }
}
