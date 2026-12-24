package com.legion.orion.rebuild.device

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What Orion did in other apps: the app and the kind of action, never what was read or typed. */
internal class PhoneStep(val at: Long, val app: String, val what: String)

/**
 * Orion's hands outside Orion: read another app, press, type and scroll. Every action goes through [enter], which checks
 * the screen is unlocked, the app is one the owner allowed, and that the owner has not pressed Stop.
 */
internal class PhoneControl(private val context: Context, private val stopWork: () -> Unit) {
    private val saved = context.getSharedPreferences("phone-control", Context.MODE_PRIVATE)
    private val once = mutableSetOf<String>()
    private val refused = mutableMapOf<String, Any?>()
    private val turn = Mutex()
    private var reading: PhoneReading<AccessibilityNodeInfo>? = null
    private var readFrom = ""
    private var request: Any? = null
    private var stoppedAt: Any? = null
    private var stopped = false
    var always by mutableStateOf(saved.getStringSet("always", emptySet()).orEmpty().toSet())
        private set
    var steps by mutableStateOf(emptyList<PhoneStep>())
        private set

    fun forget(packageName: String) {
        always = always - packageName
        saved.edit().putStringSet("always", always).apply()
        once -= packageName
    }

    fun label(packageName: String): String = runCatching {
        context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName.substringAfterLast('.'))

    /** The owner pressed Stop. Nothing more happens in other apps until they ask for something new. */
    fun stop() {
        stopped = true
        stoppedAt = request
        once.clear()
        reading = null
        OrionDeviceService.active?.run { hideBar(); dismissQuestion() }
        stopWork()
    }

    private fun home(): String = context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName.orEmpty()

    private fun service(): OrionDeviceService = OrionDeviceService.active ?: error(
        if (OrionDeviceService.enabled(context)) "Android has not connected phone control. The owner may need to turn it off and on again in Orion Settings → Orion Agent → Use other apps. Tell them; do not retry."
        else "Phone control is off. The owner can turn it on in Orion Settings → Orion Agent → Use other apps. Tell them; do not retry.")

    private fun ready() {
        check(!stopped) { "The owner stopped phone control. Stop now and tell them where you got to. Do not retry." }
        check(context.getSystemService(PowerManager::class.java).isInteractive && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            "The phone is locked. Ask the owner to unlock it. Do not retry." }
    }

    private suspend fun enter(allowed: () -> Boolean, wanted: String? = null): String {
        val service = service()
        ready()
        val app = wanted ?: service.front().ifBlank { error("Android does not let this screen be read. The owner has to use it.") }
        if (app == home()) return app
        val name = label(app)
        PhoneRules.closed(app, name)?.let { error(it) }
        if (app !in always && app !in once) {
            check(refused[app] == null || refused[app] != request) { "The owner did not allow $name. Do not retry. Ask them in chat." }
            when (service.ask("Let Orion use $name?", "It can read this app's screen, press and type. What it reads goes to the AI you chose. " +
                "It asks again before it sends, buys or deletes, and you can press Stop at any time.", listOf("Only this time", "Always allow $name"))) {
                "Only this time" -> once += app
                null -> { refused[app] = request ?: Unit; error("The owner did not allow $name. Do not retry. Ask them in chat.") }
                else -> { always = always + app; saved.edit().putStringSet("always", always).apply() }
            }
            service.settle(200)
        }
        ready()
        check(allowed()) { "Control is off." }
        if (wanted == null) check(service.front() == app) { "Another app came to the front. Run phone.screen." }
        service.working(name, ::stop)
        return app
    }

    private fun note(app: String, what: String) { steps = (listOf(PhoneStep(System.currentTimeMillis(), label(app), what)) + steps).take(30) }

    private suspend fun confirm(title: String, detail: String, yes: String, allowed: () -> Boolean) {
        val agreed = service().ask(title, detail, listOf(yes)) != null
        ready()
        check(agreed && allowed()) { "The owner said no. Do not retry. Ask them what they want instead." }
    }

    /** [request] changes whenever the owner asks for something new. That is what ends an earlier Stop. */
    suspend fun run(name: String, args: List<String>, request: Any?, allowed: () -> Boolean, folder: suspend () -> Pair<File, String>): JSONObject = turn.withLock {
        withContext(Dispatchers.Main.immediate) {
            if (this@PhoneControl.request != request) {
                this@PhoneControl.request = request
                if (!stopped || stoppedAt != request) stopped = false
            }
            perform(name, args, allowed, folder)
        }
    }

    private suspend fun perform(name: String, args: List<String>, allowed: () -> Boolean, folder: suspend () -> Pair<File, String>): JSONObject {
        val service = service()
        when (name) {
            "phone.screen" -> { val app = enter(allowed); return see(service, app, "Read") }
            "phone.tap", "phone.hold" -> {
                val app = enter(allowed)
                val hold = name == "phone.hold"
                val target = target(service, app, args[0])
                if (PhoneRules.needsYes(app, target.label, target.hint)) {
                    confirm("Press \"${target.label.ifBlank { target.hint.ifBlank { "this button" } }}\" in ${label(app)}?", "Orion wants to press this for you.", "Press it", allowed)
                    unchanged(service, app, target)
                }
                val done = target.handle.performAction(if (hold) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK)
                check(done) { "It did not respond. Run phone.screen and choose something else." }
                note(app, if (hold) "Held a button" else "Pressed a button")
                return after(service, "Pressed ${target.label}", allowed)
            }
            "phone.type" -> {
                val app = enter(allowed)
                val target = target(service, app, args[0])
                check(!target.password) { "Passwords and codes are typed by the owner. Ask them." }
                val enter = args[1].endsWith(" --enter") || args[1] == "--enter"
                val text = args[1].removeSuffix("--enter").trimEnd()
                target.handle.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                if (text.isNotEmpty()) check(target.handle.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })) { "This field does not accept text." }
                note(app, "Typed text")
                if (enter) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) error("Typed. Press the app's own button instead of Enter on this phone.")
                    if (PhoneRules.enterNeedsYes(target.label, target.hint)) {
                        confirm("Press Enter in ${label(app)}?", "It may send: \"${text.take(300)}\"", "Press Enter", allowed)
                        check(service.front() == app) { "Another app came to the front. Run phone.screen." }
                    }
                    target.handle.refresh()
                    check(target.handle.performAction(AccessibilityAction.ACTION_IME_ENTER.id)) { "Typed, but Enter did nothing. Press the app's own button." }
                }
                return after(service, if (enter) "Typed and pressed Enter" else "Typed", allowed)
            }
            "phone.scroll" -> {
                val app = enter(allowed)
                val forward = when (args[0].lowercase()) { "down", "right" -> true; "up", "left" -> false; else -> error("Use up, down, left or right.") }
                if (reading == null || readFrom != app) see(service, app, "Read")
                val list = args.getOrNull(1)?.let { target(service, app, it) } ?: reading!!.targets.filter { it.role == "list" && it.handle.refresh() }
                    .maxByOrNull { node -> android.graphics.Rect().also(node.handle::getBoundsInScreen).let { it.width().toLong() * it.height() } } ?: error("Nothing here scrolls.")
                check(list.handle.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) { "That is the end." }
                note(app, "Scrolled")
                return after(service, "Scrolled ${args[0]}", allowed)
            }
            "phone.key" -> {
                ready()
                check(allowed()) { "Control is off." }
                val key = when (args[0].lowercase()) {
                    "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                    "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                    "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                    else -> error("Use back, home or recents.")
                }
                if (key == AccessibilityService.GLOBAL_ACTION_BACK) enter(allowed)
                check(service.performGlobalAction(key)) { "Android did not respond." }
                service.settle(400)
                return JSONObject().put("ok", true).put("message", "Pressed ${args[0].lowercase()}").put("inFront", label(service.front()))
            }
            "phone.wait" -> {
                val app = enter(allowed)
                val seconds = (args.getOrNull(1)?.toIntOrNull() ?: 15).coerceIn(1, 60)
                val found = withTimeoutOrNull(seconds * 1000L) {
                    while (true) {
                        ready()
                        check(service.front() == app) { "Another app came to the front. Run phone.screen." }
                        if (read(service).lines.any { it.contains(args[0], true) }) break
                        delay(500)
                    }
                    true
                } == true
                return if (found) see(service, app, "Read").put("found", true) else JSONObject().put("ok", true).put("found", false)
            }
            "phone.picture" -> {
                val app = enter(allowed)
                val picture = service.picture() ?: error("This app does not allow pictures of its screen.")
                val (file, path) = folder()
                withContext(Dispatchers.IO) {
                    file.parentFile?.mkdirs()
                    val scale = 1280f / maxOf(picture.width, picture.height, 1280)
                    val small = Bitmap.createScaledBitmap(picture, (picture.width * scale).toInt(), (picture.height * scale).toInt(), true)
                    file.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                }
                note(app, "Took a picture")
                return JSONObject().put("ok", true).put("message", "Picture of ${label(app)}").put("path", path)
            }
            else -> error("Unknown command.")
        }
    }

    /** Opens an app and says what is on it. Works while Orion is in the background. */
    suspend fun open(packageName: String, request: Any?, allowed: () -> Boolean): JSONObject = turn.withLock {
        withContext(Dispatchers.Main.immediate) {
            if (this@PhoneControl.request != request) { this@PhoneControl.request = request; stopped = false }
            val service = service()
            if (packageName == context.packageName) {
                service.startActivity(context.packageManager.getLaunchIntentForPackage(packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                service.hideBar()
                return@withContext JSONObject().put("ok", true).put("message", "Back in Orion")
            }
            enter(allowed, packageName)
            val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: error("Android cannot open it.")
            service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            withTimeoutOrNull(8_000) { while (service.front() != packageName) delay(100) }
                ?: error("${label(packageName)} did not open. ${label(service.front())} is in front.")
            service.settle(700, 5_000)
            note(packageName, "Opened")
            see(service, packageName, null)
        }
    }

    private fun target(service: OrionDeviceService, app: String, key: String): PhoneTarget<AccessibilityNodeInfo> {
        val current = reading?.takeIf { readFrom == app } ?: error("Run phone.screen first.")
        val target = current.find(key) ?: error("No single item is called \"$key\". Use a reference such as e4 from phone.screen.")
        unchanged(service, app, target)
        return target
    }

    /** The thing the model chose must still be the thing on screen. */
    private fun unchanged(service: OrionDeviceService, app: String, target: PhoneTarget<AccessibilityNodeInfo>) {
        val fresh = service.front() == app && target.handle.refresh() && target.handle.isVisibleToUser && target.handle.packageName == app
        val same = fresh && (target.role == "list" || target.role == "field" || target.password ||
            PhoneScreen.read(node(target.handle, 0)).targets.firstOrNull()?.label == target.label)
        check(same) { "The screen changed. Run phone.screen again." }
    }

    private fun read(service: OrionDeviceService): PhoneReading<AccessibilityNodeInfo> =
        PhoneScreen.read(node(service.root() ?: error("Android does not let this screen be read."), 0))

    private fun see(service: OrionDeviceService, app: String, what: String?): JSONObject {
        val now = read(service)
        reading = now
        readFrom = app
        what?.let { note(app, it) }
        return JSONObject().put("ok", true).put("app", label(app)).put("screen", JSONArray(now.lines)).apply {
            if (now.cut) put("more", "Only the first part is shown. Scroll or use a label.")
        }
    }

    /** After an action: what the owner would now see, so the next step needs no extra question. */
    private suspend fun after(service: OrionDeviceService, message: String, allowed: () -> Boolean): JSONObject {
        service.settle()
        val app = service.front()
        reading = null
        val open = app == home() || (app in always || app in once) && PhoneRules.closed(app, label(app)) == null
        if (stopped || !allowed() || !open) return JSONObject().put("ok", true).put("message", message).put("inFront", label(app))
            .put("next", "A different app is in front. Run phone.screen to continue there.")
        return see(service, app, null).put("message", message)
    }

    private fun node(info: AccessibilityNodeInfo, depth: Int): PhoneNode<AccessibilityNodeInfo> {
        val kids = if (depth > 45) emptyList() else (0 until info.childCount).mapNotNull(info::getChild).filter { it.isVisibleToUser }.map { node(it, depth + 1) }
        val kind = info.className?.toString().orEmpty().substringAfterLast('.')
        return PhoneNode(info, when {
            kind.contains("Tab") -> "tab"
            kind.contains("Image") && info.text.isNullOrBlank() -> "icon"
            else -> ""
        }, text = info.text?.toString().orEmpty(), description = info.contentDescription?.toString().orEmpty().ifBlank {
            if (info.isEditable) info.hintText?.toString().orEmpty() else "" }, name = info.viewIdResourceName.orEmpty(),
            clickable = info.isClickable, editable = info.isEditable, scrollable = info.isScrollable, password = info.isPassword,
            checked = if (info.isCheckable) info.isChecked else null, enabled = info.isEnabled, children = kids)
    }

    companion object {
        fun openSettings(context: Context) = context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private typealias AccessibilityService = android.accessibilityservice.AccessibilityService
