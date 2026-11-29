package dev.o9.read

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import dev.o9.vault.VaultStore
import life.furrer.nine.core.util.Async

/** Embedded pictures, decoded off the main thread at no more than the width they're shown at
 *  (a 12-megapixel photo would not fit a keypad phone's memory as is), and kept for going back. */
object Images {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(context: Context, path: String, view: ImageView, maxWidthPx: Int) {
        val key = "$path@$maxWidthPx"
        cache.get(key)?.let {
            view.setImageBitmap(it)
            return
        }
        view.tag = key
        val app = context.applicationContext
        Async.run({ decode(app, path, maxWidthPx) }) { bitmap ->
            if (bitmap == null || view.tag != key) return@run
            cache.put(key, bitmap)
            view.setImageBitmap(bitmap)
        }
    }

    private fun decode(context: Context, path: String, maxWidthPx: Int): Bitmap? {
        val file = VaultStore.vault?.byPath?.get(path) ?: return null
        val uri = VaultStore.documentUri(file) ?: return null
        val resolver = context.contentResolver
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxWidthPx) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
            if (bitmap.width > maxWidthPx) {
                Bitmap.createScaledBitmap(bitmap, maxWidthPx, bitmap.height * maxWidthPx / bitmap.width, true)
            } else {
                bitmap
            }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
