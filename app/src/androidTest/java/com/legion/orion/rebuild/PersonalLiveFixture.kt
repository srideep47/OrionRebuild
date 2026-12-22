package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.system.Os
import android.system.OsConstants
import com.legion.orion.rebuild.runtime.SecretBox
import com.legion.orion.rebuild.ui.shell.GeminiLiveKey
import com.legion.orion.rebuild.ui.shell.LiveWire
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.*
import okio.ByteString
import org.json.JSONObject

/** Explicit personal QA only. Never collect media, read a project, log credentials or save audio. */
internal fun Instrumentation.runPersonalLiveFixture(seal: Boolean) {
    val report = Bundle()
    val app = targetContext.applicationContext
    val result = runCatching {
        check(app.packageName == "com.legion.orion.rebuild.honorqa")
        if (seal) {
            // The caller writes one line through an app-private named pipe, never a regular file.
            val pipe = File(app.cacheDir, "orion-live-input")
            check(OsConstants.S_ISFIFO(Os.lstat(pipe.path).st_mode))
            val key = try { pipe.bufferedReader().use { it.readLine() } } finally { pipe.delete() }
            check(!key.isNullOrBlank() && key.length <= 512 && key.none(Char::isWhitespace))
            val encrypted = SecretBox.device.seal(GeminiLiveKey.PURPOSE, key)
            check(SecretBox.device.open(GeminiLiveKey.PURPOSE, encrypted) == key)
            File(app.cacheDir, "orion-live.sealed").writeText(encrypted)
            report.putString("status", "device-bound ciphertext ready")
        } else {
            val revision = GeminiLiveKey.get(app).load()
            check(revision.canStart)
            val done = CountDownLatch(1)
            val client = OkHttpClient.Builder().followRedirects(false).build()
            val begin = android.os.SystemClock.elapsedRealtime()
            val probe = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(LiveWire.setup)
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val error = JSONObject(text).optJSONObject("error")
                        if (error != null) {
                            report.putInt("apiStatus", error.optInt("code"))
                            done.countDown()
                            return
                        }
                        LiveWire.parse(text, ready = {
                            report.putLong("setupMs", android.os.SystemClock.elapsedRealtime() - begin)
                            webSocket.send("""{"realtimeInput":{"text":"Say only the word ready."}}""")
                        }, interrupt = {}, audio = {
                            if (done.count > 0) {
                                report.putInt("firstPcmBytes", it.size)
                                report.putLong("firstAudioMs", android.os.SystemClock.elapsedRealtime() - begin)
                                done.countDown()
                            }
                        })
                    } catch (_: Exception) {
                        report.putString("status", "invalid response")
                        done.countDown()
                    }
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    report.putInt("closeCode", code)
                    report.putString("cause", when {
                        reason.contains("API key", true) -> "key"
                        reason.contains("quota", true) -> "quota"
                        reason.contains("model", true) -> "model"
                        reason.contains("location", true) -> "location"
                        else -> "other"
                    })
                    done.countDown()
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (done.count > 0) {
                        report.putInt("http", response?.code ?: 0)
                        report.putString("network", t.javaClass.simpleName)
                        done.countDown()
                    }
                }
            }
            var socket: WebSocket? = null
            try {
                check(revision.start { key ->
                    socket = client.newWebSocket(Request.Builder().url(LiveWire.endpoint)
                        .header("x-goog-api-key", key).build(), probe)
                })
                check(done.await(25, TimeUnit.SECONDS) && report.getInt("firstPcmBytes") > 0)
            } finally {
                socket?.close(1000, "Done")
                client.connectionPool.evictAll()
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("failure", it.javaClass.simpleName) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
