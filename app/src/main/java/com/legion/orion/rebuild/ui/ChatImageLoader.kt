package com.legion.orion.rebuild.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

private data class ChatImageKey(val path: String, val modified: Long, val bytes: Long, val maxDimension: Int)

private val chatImages = object : LruCache<ChatImageKey, Bitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: ChatImageKey, value: Bitmap): Int = value.allocationByteCount
}
private val chatImageDecodeSlots = Semaphore(2)

/** Decode at the rendered size, with a bounded reuse cache. Visible images own their own references. */
@Composable
internal fun rememberChatImage(file: File?, maxDimension: Int): ImageBitmap? {
    val path = file?.absolutePath
    var image by remember(path, maxDimension) { mutableStateOf<ImageBitmap?>(null) }
    val modified = file?.lastModified()
    LaunchedEffect(path, modified, maxDimension) {
        image = if (file == null) null else withContext(Dispatchers.IO) {
            chatImageDecodeSlots.withPermit {
                val key = ChatImageKey(file.absolutePath, file.lastModified(), file.length(), maxDimension)
                val bitmap = chatImages.get(key) ?: runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(key.path, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withPermit null
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
                    BitmapFactory.decodeFile(key.path, BitmapFactory.Options().apply { inSampleSize = sample })
                        ?.also { chatImages.put(key, it) }
                }.getOrNull()
                bitmap?.asImageBitmap()
            }
        }
    }
    return image
}
