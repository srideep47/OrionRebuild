package com.legion.orion.rebuild.runtime

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One request per connection. Only callers with Orion's Android UID can use this endpoint. */
internal class WorkspaceBridge(
    private val scope: CoroutineScope,
    private val handle: suspend (File, JSONObject) -> JSONObject,
) {
    private val address = "orion.workspace." + UUID.randomUUID()
    private val tokens = ConcurrentHashMap<File, String>()
    private val workspaces = ConcurrentHashMap<String, File>()
    private val connections = Semaphore(8)

    private val server by lazy {
        val local = try { LocalServerSocket(address) } catch (error: IOException) {
            Log.w("OrionBridge", "Could not open the local workspace service.", error)
            null
        }
        local?.also { listener ->
            scope.launch(Dispatchers.IO) {
                listener.use {
                    try {
                        while (true) {
                            val client = listener.accept()
                            if (!connections.tryAcquire()) {
                                client.close()
                                continue
                            }
                            launch {
                                try { client.use { serve(it) } }
                                catch (error: CancellationException) { throw error }
                                catch (_: IOException) { /* The caller disconnected. */ }
                                finally { connections.release() }
                            }
                        }
                    } catch (error: IOException) {
                        Log.w("OrionBridge", "Local workspace service stopped.", error)
                    }
                }
            }
        }
    }

    fun environment(project: File): List<String> {
        if (server == null) return emptyList()
        val root = project.canonicalFile
        val token = tokens.computeIfAbsent(root) {
            UUID.randomUUID().toString().also { workspaces[it] = root }
        }
        return listOf("ORION_HOST_SOCKET=$address", "ORION_HOST_SCOPE=$token")
    }

    private suspend fun serve(client: LocalSocket) {
        if (client.peerCredentials.uid != Process.myUid()) return
        client.soTimeout = 5_000
        val result = try {
            val request = JSONObject(readLine(client))
            require(request.optInt("version") == 1) { "Unsupported Orion protocol version." }
            val root = workspaces[request.optString("scope")] ?: error("Open a workspace in Orion first.")
            withContext(Dispatchers.Main.immediate) { handle(root, request) }.put("ok", true)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            JSONObject().put("ok", false).put("error", error.message ?: "The workspace request failed.")
        }
        client.outputStream.write((result.toString() + "\n").toByteArray())
    }

    private fun readLine(client: LocalSocket): String {
        val input = client.inputStream.buffered()
        val bytes = ByteArrayOutputStream()
        repeat(8_192) {
            val byte = input.read()
            if (byte == '\n'.code) return bytes.toString(Charsets.UTF_8.name())
            require(byte != -1) { "Incomplete workspace request." }
            bytes.write(byte)
        }
        error("Workspace request exceeds 8 KiB.")
    }
}
