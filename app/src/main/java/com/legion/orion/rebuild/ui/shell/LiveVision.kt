package com.legion.orion.rebuild.ui.shell

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.nio.ByteBuffer
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.PixelCopy
import android.view.WindowManager
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

internal fun LiveVisionGate.observeFocus(activity: Activity, lost: () -> Unit = {}): () -> Unit {
    val root = activity.window.decorView
    val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        focus(focused)
        if (!focused) lost()
    }
    root.viewTreeObserver.addOnWindowFocusChangeListener(listener)
    focus(activity.hasWindowFocus())
    return {
        root.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
        focus(false)
    }
}

// Keep normal frames unchanged. Downsample unusually detailed frames on a worker thread.
internal fun boundedLiveJpeg(source: Bitmap, quality: Int = 78): ByteArray? {
    val output = ByteArrayOutputStream()
    var bitmap = source
    try {
        repeat(4) {
            output.reset()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output))
            if (output.size() <= LiveUplink.JPEG_LIMIT) return output.toByteArray()
            if (it == 3) return null
            val ratio = 0.9 * kotlin.math.sqrt(LiveUplink.JPEG_LIMIT.toDouble() / output.size())
            val next = Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1), true)
            if (bitmap !== source && bitmap !== next) bitmap.recycle()
            bitmap = next
        }
        return null
    } finally { if (bitmap !== source) bitmap.recycle() }
}

internal fun boundedCameraJpeg(data: ByteArray): ByteArray? {
    if (data.size <= LiveUplink.JPEG_LIMIT) return data
    // API 28+ applies JPEG orientation during decode. Avoid allocating the full camera bitmap.
    val ratio = 0.9 * kotlin.math.sqrt(LiveUplink.JPEG_LIMIT.toDouble() / data.size)
    val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize((info.size.width * ratio).toInt().coerceAtLeast(1),
            (info.size.height * ratio).toInt().coerceAtLeast(1))
    }
    return try { boundedLiveJpeg(image, 75) } finally { image.recycle() }
}

private val screenCopies = ScreenCopyBudget()

internal suspend fun shareOrion(activity: Activity, capture: LiveVisionGate.Capture,
                                canCapture: () -> Boolean, send: suspend (ByteArray?) -> Unit) {
    val window = activity.window
    val root = window.decorView
    val handler = Handler(Looper.getMainLooper())
    shareScreenFrames(capture, canCapture, send,
        dimensions = { root.width to root.height },
        allowed = { activity.hasWindowFocus() && window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0 },
        request = { bitmap, done -> PixelCopy.request(window, bitmap, { done(it) }, handler) })
}

internal suspend fun shareScreenFrames(
    capture: LiveVisionGate.Capture,
    canCapture: () -> Boolean,
    send: suspend (ByteArray?) -> Unit,
    dimensions: () -> Pair<Int, Int>,
    allowed: () -> Boolean,
    request: (Bitmap, (Int) -> Unit) -> Unit,
    timeoutMs: Long = 5000,
    intervalMs: Long = 1000,
) {
    var buffer: ScreenCopyTarget<Bitmap>? = null
    var failures = 0
    try {
        while (currentCoroutineContext().isActive && capture.valid) {
            val (width, height) = dimensions()
            if (!allowed() || width <= 0 || height <= 0) {
                capture.report(FrameState.Paused)
                delay(500)
                continue
            }
            if (!canCapture()) {
                delay(intervalMs)
                continue
            }
            val scale = minOf(1f, 1280f / maxOf(width, height))
            val w = (width * scale).toInt().coerceAtLeast(1)
            val h = (height * scale).toInt().coerceAtLeast(1)
            if (buffer?.value?.width != w || buffer.value.height != h) {
                buffer?.close()
                buffer = screenCopies.allocate({ Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }, Bitmap::recycle)
            }
            val target = requireNotNull(buffer)
            val result = target.copy(timeoutMs, request)
            currentCoroutineContext().ensureActive()
            if (!capture.valid) break
            if (!allowed() || dimensions() != (width to height)) capture.report(FrameState.Paused)
            else if (result != PixelCopy.SUCCESS) {
                if (++failures >= 3) throw ScreenCopyFailure("Screen capture failed three times.")
                capture.report(FrameState.Waiting)
            } else {
                failures = 0
                if (canCapture()) {
                    val jpeg = withContext(Dispatchers.Default) { boundedLiveJpeg(target.value) }
                    currentCoroutineContext().ensureActive()
                    if (!capture.valid) break
                    if (!allowed() || dimensions() != (width to height)) capture.report(FrameState.Paused)
                    else if (canCapture()) send(jpeg)
                }
            }
            delay(intervalMs)
        }
    } finally { buffer?.close() }
}

internal class LiveCamera(
    private val activity: Activity,
    private val front: Boolean,
    private val canCapture: () -> Boolean,
    private val send: (ByteArray?) -> Unit,
    private val failed: (String) -> Unit,
) {
    private val thread = HandlerThread("OrionLiveCamera").apply { start() }
    private val worker = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var reader: ImageReader? = null
    private val main = Handler(Looper.getMainLooper())
    private val cycle = LiveCameraCycle(
        schedule = { timer, delay -> main.postDelayed(timer, delay) },
        cancel = { main.removeCallbacks(it) },
    ) { reason ->
        worker.post {
            try {
                device?.close()
            } finally {
                try { reader?.close() } finally { thread.quitSafely() }
            }
        }
        if (reason != null) failed(reason)
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (!cycle.start()) return
        val rotation = (activity.window.decorView.display?.rotation ?: 0) * 90
        worker.post {
            try {
                if (cycle.closed) return@post
                val manager = activity.getSystemService(CameraManager::class.java)
                val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
                val id = manager.cameraIdList.first { manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == facing }
                val info = manager.getCameraCharacteristics(id)
                val angle = ((info[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0) +
                    (if (front) rotation else -rotation) + 360) % 360
                val size = requireNotNull(info[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP])
                    .getOutputSizes(ImageFormat.JPEG).filter { maxOf(it.width, it.height) <= 1280 }
                    .maxBy { it.width * it.height }
                val images = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
                reader = images
                images.setOnImageAvailableListener({ src ->
                    if (!cycle.closed) runCatching {
                        src.acquireLatestImage()?.use { image ->
                            if (!cycle.received() || !canCapture()) return@use
                            val buffer = image.planes[0].buffer
                            val data = ByteArray(buffer.remaining())
                            buffer.get(data)
                            if (cycle.closed || !canCapture()) return@use
                            val jpeg = boundedCameraJpeg(data)
                            if (jpeg == null || jpeg.isEmpty()) cycle.fail("Camera frame unavailable")
                            else if (!cycle.closed && canCapture()) send(jpeg)
                        }
                    }.onFailure { cycle.fail("Camera frame unavailable") }
                }, worker)
                if (cycle.closed) return@post
                // Keep open callbacks deliverable even after a slow camera outlives its worker.
                manager.openCamera(id, activity.mainExecutor, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (!cycle.opened()) {
                            camera.close()
                            return
                        }
                        val posted = worker.post {
                            if (cycle.closed) camera.close() else {
                                device = camera
                                runCatching { configure(camera, images, angle) }
                                    .onFailure { cycle.fail("Camera setup failed") }
                            }
                        }
                        if (!posted) camera.close()
                    }
                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cycle.fail("Camera disconnected")
                    }
                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cycle.fail("Camera unavailable")
                    }
                })
            } catch (_: Exception) { cycle.fail("Camera unavailable") }
        }
    }

    private fun configure(camera: CameraDevice, images: ImageReader, angle: Int) {
        val callbacks = object : CameraCaptureSession.StateCallback() {
            override fun onConfigureFailed(session: CameraCaptureSession) = cycle.fail("Camera setup failed")
            override fun onConfigured(session: CameraCaptureSession) {
                if (!cycle.configured()) {
                    session.close()
                    return
                }
                val run = object : Runnable {
                    override fun run() {
                        if (cycle.closed) return
                        try {
                            if (cycle.idle && canCapture()) {
                                val ticket = cycle.request() ?: return
                                val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                    addTarget(images.surface)
                                    set(CaptureRequest.JPEG_ORIENTATION, angle)
                                    set(CaptureRequest.JPEG_QUALITY, 75.toByte())
                                }.build()
                                session.capture(req, object : CameraCaptureSession.CaptureCallback() {
                                    override fun onCaptureFailed(session: CameraCaptureSession,
                                        request: CaptureRequest, failure: CaptureFailure) {
                                        cycle.fail("Camera capture failed", ticket)
                                    }
                                }, worker)
                            }
                            if (!cycle.closed) worker.postDelayed(this, 1000)
                        } catch (_: Exception) { cycle.fail("Camera capture failed") }
                    }
                }
                if (!worker.post(run)) session.close()
            }
        }
        camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
            listOf(OutputConfiguration(images.surface)), activity.mainExecutor, callbacks))
    }

    fun close() = cycle.close()
}
