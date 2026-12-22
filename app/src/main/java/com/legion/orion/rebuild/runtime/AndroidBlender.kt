package com.legion.orion.rebuild.runtime

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files

/** Native Blender runs in its own Android package and grants Orion a signature-protected bridge. */
internal object AndroidBlender {
    private const val COMPANION_PACKAGE = "com.legion.orion.blender"
    private const val DEMO_PACKAGE = "org.blender.blender"
    private const val AUTHORITY = "com.legion.orion.blender.orion"
    private const val MAX_SCRIPT_BYTES = 128 * 1024
    private const val MAX_RESULT_LENGTH = 6_000
    const val DEMO_PAGE = "https://www.blender.org/download/demo/tablet/blender-demo-bcon2026.apk/"
    private val jobIdPattern = Regex("[a-f0-9]{32}")
    private val filenamePattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,95}")

    private fun companionSigned(context: Context): Boolean =
        context.packageManager.checkSignatures(context.packageName, COMPANION_PACKAGE) == PackageManager.SIGNATURE_MATCH

    private fun bridgeAvailable(context: Context): Boolean = companionSigned(context) &&
        context.packageManager.resolveContentProvider(AUTHORITY, 0)?.packageName == COMPANION_PACKAGE

    private fun launchPackages(context: Context): List<String> =
        if (companionSigned(context)) listOf(COMPANION_PACKAGE, DEMO_PACKAGE) else listOf(DEMO_PACKAGE)

    /** Resolve the same verified companion or demo that open() will launch. */
    fun launcherIcon(context: Context): android.graphics.drawable.Drawable? {
        val manager = context.packageManager
        val name = launchPackages(context).firstOrNull { manager.getLaunchIntentForPackage(it) != null } ?: return null
        return manager.getApplicationIcon(name)
    }

    fun status(context: Context): JSONObject {
        val manager = context.packageManager
        val packageName = launchPackages(context).firstOrNull { manager.getLaunchIntentForPackage(it) != null } ?: DEMO_PACKAGE
        @Suppress("DEPRECATION") // This overload also supports Orion's Android 9 devices.
        val info = try {
            manager.getPackageInfo(packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        val hasBridge = bridgeAvailable(context)
        return JSONObject()
            .put("package", packageName)
            .put("installed", info != null)
            .put("launchable", manager.getLaunchIntentForPackage(packageName) != null)
            .put("versionName", info?.versionName ?: JSONObject.NULL)
            .put("versionCode", info?.longVersionCode ?: JSONObject.NULL)
            .put("integration", if (hasBridge) "experimental-script-bridge" else "experimental-launcher")
            .put("sceneControl", hasBridge)
            .put("artifactFetch", hasBridge)
            .put("workspaceHandoff", false)
            .put("demoPage", DEMO_PAGE)
    }

    fun open(activity: Activity): String? {
        for (packageName in launchPackages(activity)) {
            val intent = activity.packageManager.getLaunchIntentForPackage(packageName) ?: continue
            activity.startActivity(intent)
            return packageName
        }
        return null
    }

    fun validJobId(id: String): Boolean = jobIdPattern.matches(id)

    fun readScript(file: File): String {
        require(file.isFile && file.extension.equals("py", ignoreCase = true)) { "Choose a Python script in this workspace." }
        val bytes = ByteArray(MAX_SCRIPT_BYTES + 1)
        val size = file.inputStream().use { input ->
            var offset = 0
            while (offset < bytes.size) {
                val count = input.read(bytes, offset, bytes.size - offset)
                if (count < 0) break
                offset += count
            }
            offset
        }
        require(size in 1..MAX_SCRIPT_BYTES) { "Use a nonempty Blender Python script no larger than 128 KiB." }
        return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, size)).toString()
    }

    fun submit(context: Context, script: String?): String {
        val args = Bundle().apply {
            putString("action", if (script == null) "inspect" else "python")
            if (script != null) putString("script", script)
        }
        val id = call(context, "submit", null, args).getString("id").orEmpty()
        check(validJobId(id)) { "Blender did not return a job ID." }
        return id
    }

    data class Job(val state: String, val result: String?, val error: String?, val artifacts: List<String>) {
        fun json(id: String): JSONObject = JSONObject()
            .put("job", id)
            .put("state", state)
            .put("active", state == "queued" || state == "running")
            .put("success", state == "succeeded")
            .put("result", result?.take(MAX_RESULT_LENGTH) ?: JSONObject.NULL)
            .put("resultTruncated", result.orEmpty().length > MAX_RESULT_LENGTH)
            .put("error", error?.take(1_500) ?: JSONObject.NULL)
            .put("artifacts", JSONArray(artifacts))
    }

    fun job(context: Context, id: String): Job {
        require(validJobId(id)) { "Use the Blender job ID returned by Orion." }
        val reply = call(context, "status", id, null)
        val state = reply.getString("state").orEmpty()
        check(state in listOf("queued", "running", "succeeded", "failed")) { "Blender returned an unknown job state." }
        val artifacts = reply.getStringArrayList("artifacts").orEmpty()
        check(artifacts.size <= 128 && artifacts.all(filenamePattern::matches) && artifacts.distinct() == artifacts) {
            "Blender returned invalid artifact names."
        }
        return Job(state, reply.getString("result"), reply.getString("error"), artifacts)
    }

    fun fetch(context: Context, id: String, output: File): List<String> {
        val job = job(context, id)
        check(job.state == "succeeded") { "Wait for the Blender job to finish successfully before fetching its files." }
        check(job.artifacts.isNotEmpty()) { "This Blender job did not save any output files." }
        check(!output.exists()) { "Choose a new output directory so existing files are preserved." }
        val parent = output.parentFile ?: error("Choose an output directory within this workspace.")
        check(parent.isDirectory || parent.mkdirs()) { "Could not create the Blender output parent folder." }
        val staging = Files.createTempDirectory(parent.toPath(), ".orion-blender-").toFile()
        try {
            for (filename in job.artifacts) {
                val uri = baseUri().buildUpon().appendPath("jobs").appendPath(id).appendPath(filename).build()
                val source = context.contentResolver.openInputStream(uri) ?: error("Blender could not open $filename.")
                source.use { input -> File(staging, filename).outputStream().use { input.copyTo(it, 128 * 1024) } }
            }
            Files.move(staging.toPath(), output.toPath())
            return job.artifacts
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun baseUri(): Uri = Uri.Builder().scheme("content").authority(AUTHORITY).build()

    private fun call(context: Context, method: String, id: String?, args: Bundle?): Bundle {
        check(bridgeAvailable(context)) { "Install the Orion-signed Blender companion to use Blender agent controls." }
        val reply = try {
            context.contentResolver.call(baseUri(), method, id, args)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IllegalStateException("Could not contact the Blender companion. Open Blender and retry.", error)
        } ?: error("Blender did not respond. Open Blender and retry.")
        check(reply.getBoolean("ok")) { reply.getString("error")?.take(1_500) ?: "Blender could not accept the request." }
        return reply
    }
}
