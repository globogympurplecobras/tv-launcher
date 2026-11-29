package uk.jon.launcher

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A wallpaper photo saved on the device, with the credit Unsplash asks us to show. */
data class CachedPhoto(
    val id: String,
    val author: String,
    val authorUrl: String,
    val downloadLocation: String,
    val fetchedAt: Long,
    val tracked: Boolean,
)

/**
 * Landscape photos from Unsplash, picked to suit each time of day.
 *
 * - Asks Unsplash for 6 new photos per time of day at most once a day (about 4 requests a day,
 *   far below the 50-an-hour limit of a free key).
 * - Keeps up to 12 per time of day on the device, so wallpapers still show without internet.
 * - Tells Unsplash when a photo is first used, as their API guidelines require.
 */
object UnsplashWallpapers {
    private const val TAG = "Wallpapers"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val KEEP_PER_PHASE = 12

    private val queries = mapOf(
        Phase.DAWN to "sunrise landscape",
        Phase.DAY to "mountain lake landscape",
        Phase.DUSK to "sunset landscape",
        Phase.NIGHT to "night sky landscape",
    )

    private fun phaseDir(context: Context, phase: Phase): File =
        File(context.filesDir, "wallpapers/${phase.name.lowercase()}").apply { mkdirs() }

    fun photoFile(context: Context, phase: Phase, photo: CachedPhoto): File =
        File(phaseDir(context, phase), "${photo.id}.jpg")

    /** Photos already on the device for this time of day (only ones whose image file exists). */
    fun cached(context: Context, phase: Phase): List<CachedPhoto> =
        readIndex(phaseDir(context, phase)).filter { photoFile(context, phase, it).exists() }

    /** Fetches new photos if none were fetched for this time of day in the last day. Returns true if new ones arrived. */
    fun refreshIfNeeded(context: Context, phase: Phase): Boolean {
        val key = Prefs.unsplashKey(context) ?: return false
        val dir = phaseDir(context, phase)
        val index = readIndex(dir)
        val newest = index.maxOfOrNull { it.fetchedAt } ?: 0L
        val now = System.currentTimeMillis()
        if (now - newest < DAY_MS && index.size >= 4) return false

        val query = URLEncoder.encode(queries.getValue(phase), "UTF-8")
        val body = httpGet(
            "https://api.unsplash.com/photos/random?count=6&orientation=landscape&content_filter=high&query=$query",
            key,
        )
        val results = JSONArray(body)
        val fresh = mutableListOf<CachedPhoto>()
        for (i in 0 until results.length()) {
            val o = results.getJSONObject(i)
            val id = o.getString("id")
            val raw = o.getJSONObject("urls").getString("raw")
            val user = o.getJSONObject("user")
            val photo = CachedPhoto(
                id = id,
                author = user.optString("name", "Unknown"),
                authorUrl = user.getJSONObject("links").optString("html", ""),
                downloadLocation = o.getJSONObject("links").optString("download_location", ""),
                fetchedAt = now,
                tracked = index.firstOrNull { it.id == id }?.tracked ?: false,
            )
            val file = File(dir, "$id.jpg")
            if (!file.exists()) {
                val separator = if (raw.contains('?')) "&" else "?"
                val ok = runCatching { download("$raw${separator}w=1920&h=1080&fit=crop&q=80&fm=jpg", file) }
                    .onFailure { Log.w(TAG, "Download failed for $id", it) }
                    .isSuccess
                if (!ok) continue
            }
            fresh += photo
        }
        if (fresh.isEmpty()) return false

        val merged = (fresh + index.filter { old -> fresh.none { it.id == old.id } }).take(KEEP_PER_PHASE)
        val keep = merged.map { "${it.id}.jpg" }.toSet()
        dir.listFiles()?.forEach { f -> if (f.name.endsWith(".jpg") && f.name !in keep) f.delete() }
        writeIndex(dir, merged)
        return true
    }

    /** Lets Unsplash count a use of the photo (required by their guidelines). Safe to call repeatedly. */
    fun trackUse(context: Context, phase: Phase, photo: CachedPhoto) {
        if (photo.tracked || photo.downloadLocation.isBlank()) return
        val key = Prefs.unsplashKey(context) ?: return
        runCatching { httpGet(photo.downloadLocation, key) }
            .onSuccess {
                val dir = phaseDir(context, phase)
                writeIndex(dir, readIndex(dir).map { if (it.id == photo.id) it.copy(tracked = true) else it })
            }
            .onFailure { Log.w(TAG, "Could not report use of ${photo.id}", it) }
    }

    /** Loads a saved photo at about screen size, to keep memory use low on 2GB devices. */
    fun decode(file: File, reqWidth: Int = 1920, reqHeight: Int = 1080): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= reqWidth && bounds.outHeight / (sample * 2) >= reqHeight) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }.getOrNull()

    // --- storage ---

    private fun readIndex(dir: File): List<CachedPhoto> {
        val file = File(dir, "index.json")
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CachedPhoto(
                    id = o.getString("id"),
                    author = o.optString("author", "Unknown"),
                    authorUrl = o.optString("authorUrl", ""),
                    downloadLocation = o.optString("downloadLocation", ""),
                    fetchedAt = o.optLong("fetchedAt", 0L),
                    tracked = o.optBoolean("tracked", false),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeIndex(dir: File, photos: List<CachedPhoto>) {
        val arr = JSONArray()
        photos.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("author", p.author)
                    .put("authorUrl", p.authorUrl)
                    .put("downloadLocation", p.downloadLocation)
                    .put("fetchedAt", p.fetchedAt)
                    .put("tracked", p.tracked)
            )
        }
        val tmp = File(dir, "index.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(File(dir, "index.json"))
    }

    // --- network ---

    private fun httpGet(url: String, key: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Authorization", "Client-ID $key")
            setRequestProperty("Accept-Version", "v1")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("Unsplash returned HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String, target: File) {
        val tmp = File(target.parentFile, target.name + ".part")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("Image download returned HTTP ${conn.responseCode}")
            conn.inputStream.use { input -> tmp.outputStream().use { output -> input.copyTo(output) } }
            if (!tmp.renameTo(target)) throw IOException("Could not save ${target.name}")
        } finally {
            conn.disconnect()
            tmp.delete()
        }
    }
}
