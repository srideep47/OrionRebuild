package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// Two identical tool requests still need independent approval and fresh Compose callbacks.
internal class ModelCall(val id: String, val name: String, val arguments: String)
internal data class ModelReply(val text: String, val calls: List<ModelCall>)

/** One OpenAI-compatible chat completion. No redirects with credentials or conversation data. */
internal object CustomModelClient {
    fun endpoint(base: String): URI {
        val url = base.trim().trimEnd('/')
        require(PreviewPolicy.accepts(url)) { "Use HTTPS or a loopback model server." }
        val uri = URI(url)
        require(uri.rawQuery == null && uri.rawFragment == null) { "Use the API base URL without query parameters." }
        return if (uri.path.endsWith("/chat/completions")) uri else URI("$url/chat/completions")
    }

    fun tools(): JSONArray {
        val specs = OrionWorkspaceTools.specifications()
        return JSONArray().apply {
            for (i in 0 until specs.length()) {
                val spec = specs.getJSONObject(i)
                val function = JSONObject().put("name", spec.getString("name"))
                    .put("description", spec.getString("description")).put("parameters", spec.getJSONObject("inputSchema"))
                put(JSONObject().put("type", "function").put("function", function))
            }
        }
    }

    suspend fun request(config: CustomAgentConfig, messages: JSONArray, allowTools: Boolean,
                        onText: (String) -> Unit): ModelReply = coroutineScope {
        val connection = AtomicReference<HttpURLConnection?>()
        suspendCancellableCoroutine { reply ->
            val io = launch(Dispatchers.IO) {
                try {
                    val url = endpoint(config.endpoint)
                    val body = JSONObject().put("model", config.model).put("messages", messages).put("stream", true)
                    config.temperature.toDoubleOrNull()?.takeIf { it in 0.0..2.0 }?.let { body.put("temperature", it) }
                    if (allowTools) body.put("tools", tools())
                    val bytes = body.toString().toByteArray()
                    val http = url.toURL().openConnection() as HttpURLConnection
                    connection.set(http)
                    ensureActive()
                    http.instanceFollowRedirects = false
                    http.connectTimeout = 15_000
                    http.readTimeout = 90_000
                    http.requestMethod = "POST"
                    http.useCaches = false
                    http.doOutput = true
                    http.setRequestProperty("Content-Type", "application/json")
                    http.setRequestProperty("Accept", "text/event-stream, application/json")
                    if (config.apiKey.isNotBlank()) http.setRequestProperty("Authorization", "Bearer " + config.apiKey)
                    http.setFixedLengthStreamingMode(bytes.size)
                    http.outputStream.use { it.write(bytes) }
                    val code = http.responseCode
                    check(code in 200..299) { "Model request failed (HTTP $code). Check the endpoint, model and key." }
                    val stream = http.contentType?.startsWith("text/event-stream", ignoreCase = true) == true
                    val result = InputStreamReader(http.inputStream, Charsets.UTF_8.newDecoder()).buffered().use { reader ->
                        val parsed = ReplyAccumulator(allowTools)
                        val data = StringBuilder()
                        val block = CharArray(4096)
                        var lastUpdate = 0L
                        var total = 0
                        var done = false
                        while (!done) {
                            ensureActive()
                            val n = reader.read(block)
                            if (n < 0) break
                            total += n
                            check(total <= 4_000_000) { "Model response is too large." }
                            data.append(block, 0, n)
                            if (!stream) continue
                            var start = 0
                            while (true) {
                                val end = data.indexOf("\n", start)
                                if (end < 0) break
                                val line = data.substring(start, end).trim()
                                start = end + 1
                                if (!line.startsWith("data:")) continue
                                val event = line.removePrefix("data:").trim()
                                if (event == "[DONE]") { done = true; break }
                                if (event.isNotBlank()) parsed.consume(JSONObject(event))
                                // The final choice is sufficient even when the server leaves SSE open.
                                if (parsed.finished) { done = true; break }
                            }
                            data.delete(0, start)
                            check(data.length <= 512_000) { "Model event is too large." }
                            val now = System.nanoTime()
                            if (now - lastUpdate >= 60_000_000 && parsed.text.isNotEmpty()) {
                                onText(parsed.text.toString())
                                lastUpdate = now
                            }
                        }
                        if (!stream) parsed.consume(JSONObject(data.toString()))
                        else check(done || parsed.finished) { "The model stream ended early. Retry the request." }
                        parsed.result()
                    }
                    reply.resume(result)
                } catch (error: Exception) {
                    if (reply.isActive) reply.resumeWithException(error)
                } finally {
                    connection.getAndSet(null)?.disconnect()
                }
            }
            reply.invokeOnCancellation {
                io.cancel()
                connection.getAndSet(null)?.let { http -> Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable { http.disconnect() }) }
            }
        }
    }
}

internal class ReplyAccumulator(private val allowTools: Boolean) {
    private class Part(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())
    private val parts = sortedMapOf<Int, Part>()
    val text = StringBuilder()
    private var finishReason: String? = null
    val finished get() = finishReason != null

    fun consume(event: JSONObject) {
        check(!event.has("error")) { "Model provider returned an error." }
        val choice = event.optJSONArray("choices")?.optJSONObject(0) ?: return
        if (!choice.isNull("finish_reason")) {
            val reason = choice.optString("finish_reason")
            if (reason == "tool_calls") checkToolsEnabled()
            check(reason == "stop" || reason == "tool_calls") { "The model returned an incomplete reply." }
            finishReason = reason
        }
        val message = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return
        if (!message.isNull("content")) text.append(message.getString("content"))
        check(text.length <= 128_000) { "Reply exceeds the text limit." }
        val calls = message.optJSONArray("tool_calls") ?: return
        // Reject at the first fragment. A provider may never finish a disabled tool stream.
        if (calls.length() > 0) checkToolsEnabled()
        for (i in 0 until calls.length()) {
            val call = calls.getJSONObject(i)
            val index = call.optInt("index", i)
            require(index in 0..7) { "Too many tool calls." }
            val part = parts.getOrPut(index) { Part() }
            if (!call.isNull("id")) part.id = mergeIdentity(part.id, call.getString("id"))
            val function = call.optJSONObject("function") ?: continue
            if (!function.isNull("name")) part.name = mergeIdentity(part.name, function.getString("name"))
            if (!function.isNull("arguments")) part.args.append(function.getString("arguments"))
            check(part.args.length <= 128_000) { "Tool input too large." }
        }
    }

    private fun mergeIdentity(previous: String, next: String): String {
        if (next.isEmpty()) return previous
        check(previous.isEmpty() || previous == next) { "The model changed a tool request mid-stream." }
        return next
    }

    private fun checkToolsEnabled() {
        check(allowTools) { "The model requested disabled workspace tools." }
    }

    fun result(): ModelReply {
        check(parts.isNotEmpty() || text.isNotBlank()) { "No response text from this model." }
        check(finishReason != "tool_calls" || parts.isNotEmpty()) { "Incomplete tool request." }
        // Validate the whole batch before the first call can reach the approval UI.
        val ids = mutableSetOf<String>()
        return ModelReply(text.toString(), parts.values.map { part ->
            check(part.id.isNotBlank() && part.name.isNotBlank() && ids.add(part.id)) {
                "Incomplete or duplicate tool request."
            }
            val arguments = part.args.toString()
            val valid = try {
                val input = JSONTokener(arguments)
                input.nextValue() is JSONObject && input.nextClean() == 0.toChar()
            } catch (_: org.json.JSONException) {
                false
            }
            check(valid) { "Incomplete tool arguments. Retry the request." }
            ModelCall(part.id, part.name, arguments)
        })
    }
}
