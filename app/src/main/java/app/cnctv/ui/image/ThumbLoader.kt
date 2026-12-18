package app.cnctv.ui.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import app.cnctv.R
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.min

class ThumbLoader {

    private val maxCacheBytes: Int =
        min(16 * 1024 * 1024, (Runtime.getRuntime().maxMemory() / 16L).toInt().coerceAtLeast(4 * 1024 * 1024))

    private val cache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun load(imageView: ImageView, url: String, reqWidth: Int = 192, reqHeight: Int = 108) {
        imageView.tag = url
        if (url.isBlank()) {
            imageView.setImageResource(R.drawable.bg_thumb_placeholder)
            return
        }
        cache.get(url)?.let { cached ->
            imageView.setImageBitmap(cached)
            return
        }
        imageView.setImageResource(R.drawable.bg_thumb_placeholder)
        if (executor.isShutdown) return
        try {
            executor.execute {
                if (imageView.tag != url) return@execute
                val bmp = fetchScaledBitmap(url, reqWidth, reqHeight) ?: return@execute
                cache.put(url, bmp)
                mainHandler.post {
                    if (imageView.tag == url) {
                        imageView.setImageBitmap(bmp)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun fetchScaledBitmap(url: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "cnc-tv/1.0")
            }
            val bytes = try {
                if (conn.responseCode !in 200..299) return null
                conn.inputStream.use { it.readBytes() }
            } finally {
                conn.disconnect()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds, reqWidth, reqHeight)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: OutOfMemoryError) {
            cache.evictAll()
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    fun clear() {
        cache.evictAll()
    }

    fun shutdown() {
        executor.shutdownNow()
        cache.evictAll()
    }
}
