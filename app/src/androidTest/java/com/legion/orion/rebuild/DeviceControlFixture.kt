package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.legion.orion.rebuild.device.OrionDeviceService
import com.legion.orion.rebuild.device.PhoneControl
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File

/**
 * Phone control end to end, on a test device where the service was switched on first:
 * settings put secure enabled_accessibility_services PACKAGE/com.legion.orion.rebuild.device.OrionDeviceService
 * It never touches UiAutomation, because Android switches accessibility services off while that is connected.
 */
internal fun Instrumentation.runDeviceControlFixture() {
    val context = targetContext
    val saved = context.getSharedPreferences("phone-control", Context.MODE_PRIVATE)
    val clock = "com.google.android.deskclock"
    val report = StringBuilder()
    var failed = false
    fun step(name: String, work: () -> Unit) {
        try { work(); report.append("PASS  $name\n") } catch (e: Throwable) { failed = true; report.append("FAIL  $name: ${e.message}\n") }
    }
    fun refused(work: () -> Unit): String = try { work(); null } catch (e: IllegalStateException) { e.message.orEmpty() } ?: throw AssertionError("It was allowed")
    var stops = 0
    try {
        check(OrionDeviceService.enabled(context)) { "Switch phone control on first." }
        saved.edit().putStringSet("always", setOf(clock)).commit()
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        runBlocking { withTimeout(20_000) { while (OrionDeviceService.active == null) delay(100) } }
        val phone = PhoneControl(context) { stops++ }
        fun run(name: String, vararg args: String, request: Any = 1): JSONObject = runBlocking {
            phone.run(name, args.toList(), request, { true }) { File(context.cacheDir, "phone.jpg") to "phone.jpg" } }
        fun open(request: Any = 1) = runBlocking { phone.open(clock, request) { true } }
        fun lines(answer: JSONObject) = answer.getJSONArray("screen").let { a -> List(a.length()) { a.getString(it) } }

        step("Orion itself stays closed") { Thread.sleep(1_500); check(refused { run("phone.screen") }.contains("Orion itself")) }
        step("opens, reads and presses in another app") {
            val opened = open()
            check(opened.getString("app") == "Clock") { opened.toString() }
            val timer = lines(opened).firstOrNull { it.startsWith("e") && it.contains("Timer", true) } ?: error(opened.toString())
            run("phone.tap", timer.substringBefore(' '))
            val keypad = lines(run("phone.screen"))
            val five = keypad.firstOrNull { Regex("^e\\d+ .*\"5\"").containsMatchIn(it) } ?: error("No 5 in $keypad")
            val typed = lines(run("phone.tap", five.substringBefore(' ')))
            check(typed.any { "05" in it || "5 seconds" in it }) { typed.toString() }
            report.append("      " + typed.take(6).joinToString(" | ") + "\n")
        }
        step("takes a picture") {
            val picture = File(context.cacheDir, "phone.jpg").apply { delete() }
            run("phone.picture")
            check(picture.length() > 5_000) { "${picture.length()} bytes" }
        }
        step("a reference from an old screen is refused") {
            run("phone.screen"); run("phone.key", "home"); Thread.sleep(800)
            refused { run("phone.tap", "e2") }
        }
        step("Stop ends everything until the owner asks again") {
            open()
            runOnMainSync { phone.stop() }
            check(stops == 1)
            check(refused { run("phone.screen") }.contains("stopped"))
            check(refused { open() }.contains("stopped"))
            check(open(2).getString("app") == "Clock")
        }
        step("phone.open Orion comes back") { runBlocking { phone.open(context.packageName, 2) { true } }; Thread.sleep(1_200) }
    } catch (e: Throwable) { failed = true; report.append("FAIL  setup: ${e.message}\n") }
    finally { saved.edit().clear().commit() }
    finish(if (failed) Activity.RESULT_CANCELED else Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
}

/** One press of the right mouse button at a place on Orion's window. The picture shows whether a menu opened. */
internal fun Instrumentation.runRightClickFixture(x: Float, y: Float) {
    val monitor = addMonitor(MainActivity::class.java.name, null, false)
    targetContext.startActivity(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    val activity = waitForMonitorWithTimeout(monitor, 15_000) as? MainActivity
    Thread.sleep(13_000)
    fun mouse(action: Int, buttons: Int) = android.view.MotionEvent.obtain(0L, android.os.SystemClock.uptimeMillis(), action, 1,
        arrayOf(android.view.MotionEvent.PointerProperties().apply { id = 0; toolType = android.view.MotionEvent.TOOL_TYPE_MOUSE }),
        arrayOf(android.view.MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f }),
        0, buttons, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0)
    if (activity != null) {
        runOnMainSync { activity.dispatchTouchEvent(mouse(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.BUTTON_SECONDARY)) }
        Thread.sleep(80)
        runOnMainSync { activity.dispatchTouchEvent(mouse(android.view.MotionEvent.ACTION_UP, 0)) }
    }
    Thread.sleep(9_000)
    finish(if (activity != null) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
}
