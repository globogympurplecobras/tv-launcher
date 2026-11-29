package uk.jon.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Small HTTP helpers (no extra libraries). All calls block: use them off the main thread. */
object Net {
    fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val conn = open(url, headers)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code from ${URL(url).host}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun postJson(url: String, body: String): String {
        val conn = open(url, mapOf("Content-Type" to "application/json"))
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code from ${URL(url).host}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun download(url: String, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        val conn = open(url, emptyMap(), readTimeout = 30_000)
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode} downloading image")
            conn.inputStream.use { input -> tmp.outputStream().use { output -> input.copyTo(output) } }
            if (!tmp.renameTo(target)) throw IOException("Could not save ${target.name}")
        } finally {
            conn.disconnect()
            tmp.delete()
        }
    }

    private fun open(url: String, headers: Map<String, String>, readTimeout: Int = 15_000): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            this.readTimeout = readTimeout
            setRequestProperty("User-Agent", "TVLauncher/0.1 (Android TV)")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
}

/** Artwork loader: saved on disk (so rows show offline) and kept in memory while the launcher runs. */
object Images {
    // Sized by memory used (a sixth of what the app may use), not by count, so a few large
    // backdrops can't push all the small tiles out.
    private val memory = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 2
    }

    /** The picture if it's already in memory (no waiting), else null. */
    fun cached(url: String?): ImageBitmap? = url?.let { memory.get(it) }

    suspend fun load(context: Context, url: String, width: Int, height: Int): ImageBitmap? =
        withContext(Dispatchers.IO) {
            memory.get(url)?.let { return@withContext it }
            val file = File(context.cacheDir, "img/${sha1(url)}")
            if (!file.exists()) {
                val ok = runCatching { Net.download(url, file) }.isSuccess
                if (!ok) return@withContext null
            }
            val image = decode(file, width, height)
            if (image == null) file.delete() else memory.put(url, image)
            image
        }

    private fun decode(file: File, reqWidth: Int, reqHeight: Int): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return@runCatching null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= reqWidth && bounds.outHeight / (sample * 2) >= reqHeight) sample *= 2
        // RGB_565: photos don't need transparency, and it halves the memory each one takes.
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        })?.asImageBitmap()
    }.getOrNull()

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * Shows artwork from the web, trying a second picture if the first can't be loaded.
 * A picture already in memory appears at once (no blank flash when going back to the home screen);
 * one that has to be loaded fades in. When the address changes (e.g. a small tile picture replaced
 * by the full backdrop), the old picture stays until the new one is ready, then crossfades.
 */
@Composable
fun RemoteImage(url: String?, fallbackUrl: String?, width: Int, height: Int, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var image by remember { mutableStateOf(Images.cached(url) ?: Images.cached(fallbackUrl)) }
    LaunchedEffect(url, fallbackUrl) {
        val ready = Images.cached(url)
        if (ready != null) {
            image = ready
        } else {
            val loaded = url?.let { Images.load(context, it, width, height) }
                ?: fallbackUrl?.let { Images.load(context, it, width, height) }
            if (loaded != null) image = loaded
        }
    }
    Crossfade(targetState = image, animationSpec = tween(250), label = "artwork", modifier = modifier) { img ->
        if (img != null) {
            Image(bitmap = img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}
