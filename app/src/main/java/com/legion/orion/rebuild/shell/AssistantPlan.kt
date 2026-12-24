package com.legion.orion.rebuild.shell

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class PlanStep(val text: String, val state: String = WAITING, val note: String = "") {
    companion object {
        const val WAITING = "waiting"
        /** Begun and not confirmed. After a restart it must be checked before it is done again. */
        const val STARTED = "started"
        const val DONE = "done"
    }
}

/** One piece of work Orion is seeing through, kept on the phone so a restart or another AI can carry on where it stopped. */
internal data class AssistantPlan(val goal: String, val steps: List<PlanStep>, val updatedAt: Long = 0) {
    val done get() = steps.count { it.state == PlanStep.DONE }
    val finished get() = done == steps.size
    val next get() = steps.indexOfFirst { it.state != PlanStep.DONE }

    fun mark(number: Int, state: String, note: String, now: Long): AssistantPlan {
        require(number in 1..steps.size) { "The plan has ${steps.size} steps." }
        require(state != PlanStep.STARTED || steps[number - 1].state != PlanStep.DONE) { "Step $number is done already. Do not repeat it." }
        return copy(steps = steps.mapIndexed { i, step -> if (i == number - 1) step.copy(state = state, note = note.take(300)) else step }, updatedAt = now)
    }

    fun json(): JSONObject = JSONObject().put("goal", goal).put("updated", updatedAt)
        .put("steps", JSONArray(steps.map { JSONObject().put("text", it.text).put("state", it.state).put("note", it.note) }))

    companion object {
        fun of(goal: String, steps: List<String>, now: Long): AssistantPlan {
            require(goal.isNotBlank() && steps.size in 1..20 && steps.none { it.isBlank() }) { "Give a goal and 1 to 20 steps, separated by |." }
            return AssistantPlan(goal.trim().take(200), steps.map { PlanStep(it.trim().take(300)) }, now)
        }
        fun read(text: String?): AssistantPlan? = runCatching {
            val o = JSONObject(text!!)
            val steps = o.getJSONArray("steps")
            AssistantPlan(o.getString("goal"), List(steps.length()) { i ->
                steps.getJSONObject(i).let { PlanStep(it.getString("text"), it.getString("state"), it.optString("note")) } }, o.optLong("updated"))
                .takeIf { it.steps.isNotEmpty() }
        }.getOrNull()
    }
}

internal class AssistantPlans(private val saved: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("assistant-plan", Context.MODE_PRIVATE))
    private val current = MutableStateFlow(AssistantPlan.read(saved.getString("plan", null)))
    val plan = current.asStateFlow()
    /** Set by Home's "Carry on" so that Orion starts at once instead of asking for a second tap. */
    var wanted = false

    /** Written before the step runs, so a crash in the middle is visible afterwards. */
    fun save(plan: AssistantPlan?) {
        val edit = saved.edit()
        if (plan == null) edit.remove("plan") else edit.putString("plan", plan.json().toString())
        check(edit.commit()) { "The plan could not be saved." }
        current.value = plan
    }
}
