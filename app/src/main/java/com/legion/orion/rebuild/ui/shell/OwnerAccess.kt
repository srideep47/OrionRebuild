package com.legion.orion.rebuild.ui.shell

import android.content.Context

/** Only the local Live host reads this preference. A project socket cannot opt into owner access. */
internal object OwnerAccess {
    private const val KEY = "trusted"
    private fun prefs(context: Context) = context.getSharedPreferences("orion-owner", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(KEY, true)
    fun set(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY, value).apply()

    /** Whether Orion knows the workspace during a call and speaks up when work changes. */
    fun aware(context: Context) = enabled(context) && prefs(context).getBoolean("aware", true)
    fun setAware(context: Context, value: Boolean) = prefs(context).edit().putBoolean("aware", value).apply()

    // Do not try to identify destructive shell programs with a blacklist. Only these simple
    // invocations skip review. Build tasks can execute project code, so use a trusted checkout.
    private val development = Regex(
        """(?:npm (?:test|run (?:test|build|lint|typecheck|dev))|(?:pnpm|yarn) (?:test|build|lint|typecheck|dev)|""" +
            """(?:\./gradlew|gradle)(?: (?:assembleDebug|build|test|testDebugUnitTest|lint|lintDebug|check|--offline))+|""" +
            """(?:python3? -m )?pytest(?: -q)?|go (?:build|test|vet) \./\.\.\.|cargo (?:build|check|test|clippy)|""" +
            """(?:cc|clang|node|python3?|java|npm|git|rustc|cargo) --version|git (?:status(?: --short)?|branch|log --oneline -[1-9]\d?))"""
    )
    private val local = Regex("""(?:pwd|ls(?: -(?:l|h|lh))?|nproc|whoami|uname(?: -[amrs])?|df -h|free -[mh]|(?:echo|printf) [a-zA-Z0-9_.-]{1,128})""")
    private val bridge = Regex("""orionctl (?:capabilities|doctor|system.status|workspace.status|jobs.list|window.list|blender status|android.build)""")
    private val sensitive = Regex("""(?i)\b(?:delete|erase|wipe|remove|publish|push|deploy|password|secret|token|credential|private key|sign in|send email|purchase|install apk|force|overwrite|rm|sudo)\b|\.env\b""")

    fun automatic(r: DeskRequest): Boolean = when (r.action) {
        "create_project", "create_file", "read_file" -> true
        "replace_file" -> r.text.isNotBlank()
        "terminal" -> local.matches(r.text) || development.matches(r.text) || bridge.matches(r.text)
        "delegate", "follow_up" -> !sensitive.containsMatchIn(r.text)
        "page" -> r.text in setOf("back", "forward", "reload")
        "browser" -> r.text.startsWith("https://") || r.text.startsWith("http://localhost:") ||
            r.text.startsWith("http://127.0.0.1:")
        else -> false
    }
}

