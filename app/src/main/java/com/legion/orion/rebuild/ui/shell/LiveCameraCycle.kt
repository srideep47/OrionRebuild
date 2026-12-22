package com.legion.orion.rebuild.ui.shell

/** Per camera selection. Timer callbacks may already be posted when a phase finishes. */
internal class LiveCameraCycle(
    private val schedule: (Runnable, Long) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val finished: (String?) -> Unit,
) {
    private enum class Phase { New, Opening, Configuring, Idle, Waiting, Closed }
    @Volatile private var phase = Phase.New
    private var deadline: Runnable? = null
    val closed get() = phase == Phase.Closed
    val idle get() = phase == Phase.Idle

    private fun move(next: Phase) {
        deadline?.let(cancel)
        deadline = null
        phase = next
    }

    private fun watch(next: Phase, timeout: Long, message: String): Runnable {
        move(next)
        val timer = object : Runnable {
            override fun run() = fail(message, this)
        }
        deadline = timer
        schedule(timer, timeout)
        return timer
    }

    @Synchronized fun start(): Boolean {
        if (phase != Phase.New) return false
        watch(Phase.Opening, 8000, "Camera did not open in time")
        return true
    }

    @Synchronized fun opened(): Boolean {
        if (phase != Phase.Opening) return false
        watch(Phase.Configuring, 8000, "Camera setup timed out")
        return true
    }

    @Synchronized fun configured(): Boolean {
        if (phase != Phase.Configuring) return false
        move(Phase.Idle)
        return true
    }

    @Synchronized fun request(): Runnable? {
        if (!idle) return null
        return watch(Phase.Waiting, 5000, "Camera stopped delivering frames")
    }

    @Synchronized fun received(): Boolean {
        if (phase != Phase.Waiting) return false
        move(Phase.Idle)
        return true
    }

    fun fail(reason: String, ticket: Runnable? = null) = finish(reason, ticket)
    fun close() = finish(null, null)

    private fun finish(reason: String?, ticket: Runnable?) {
        synchronized(this) {
            if (closed || (ticket != null && ticket !== deadline)) return
            move(Phase.Closed)
        }
        finished(reason)
    }
}
