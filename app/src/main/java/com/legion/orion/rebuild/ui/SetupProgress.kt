package com.legion.orion.rebuild.ui

enum class SetupPhase(val label: String) {
    Pending("Queued"),
    Running("Setting up"),
    Ready("Ready"),
    Optional("Optional add-on"),
    WaitingForNetwork("Waiting for internet"),
    Failed("Needs attention"),
}

data class SetupStep(
    val phase: SetupPhase = SetupPhase.Pending,
    val detail: String = "",
    val output: List<String> = emptyList(),
)

data class StartupSetup(
    val showOnLaunch: Boolean = true,
    val running: Boolean = true,
    val android: SetupStep = SetupStep(),
    val agents: Map<Agent, SetupStep> = Agent.entries.associateWith { SetupStep() },
) {
    val toolsReady: Boolean get() =
        (android.phase == SetupPhase.Ready || android.phase == SetupPhase.Optional) && agents.values.all { it.phase == SetupPhase.Ready }
    val waitingForNetwork: Boolean get() = agents.values.any { it.phase == SetupPhase.WaitingForNetwork }
    fun agent(provider: Agent): SetupStep = agents.getValue(provider)
}

/** Install output is transient, bounded, and separate from provider sign-in output. */
internal class SetupOutput(private val publish: (List<String>) -> Unit) {
    private val partial = StringBuilder()
    private val lines = ArrayDeque<String>()
    private var finished = false

    @Synchronized fun append(bytes: ByteArray) {
        if (finished) return
        var changed = false
        for (char in bytes.toString(Charsets.UTF_8)) {
            if (char == '\n' || char == '\r') {
                changed = addLine() || changed
            } else if (partial.length < 600) {
                partial.append(char)
            }
        }
        if (changed) publish(lines.toList())
    }

    @Synchronized fun finish(): List<String> {
        finished = true
        addLine()
        return lines.toList()
    }

    private fun addLine(): Boolean {
        val text = terminalEscape.replace(partial.toString(), "").trim()
        partial.clear()
        if (text.isBlank() || processExit.matches(text)) return false
        val percent = downloadPercent.matchEntire(text)?.groupValues?.get(1)
        val line = if (percent != null) "Download $percent%" else text
        if (line == lines.lastOrNull()) return false
        if (percent != null && lines.lastOrNull()?.startsWith("Download ") == true) lines.removeLast()
        if (lines.size == 6) lines.removeFirst()
        lines.addLast(line)
        return true
    }

    private companion object {
        val terminalEscape = Regex("\\u001B\\[[0-?]*[ -/]*[@-~]")
        val processExit = Regex("""\[Process exited with status -?\d+\]""")
        val downloadPercent = Regex("""[#=>.\s]+(\d{1,3}(?:\.\d+)?)%""")
    }
}
