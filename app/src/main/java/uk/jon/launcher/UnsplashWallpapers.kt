package uk.jon.launcher

import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
    // The search it came from, so photos from a search that's been dropped can be cleared (0.1.26+).
    val query: String = "",
)

/**
 * A set of wallpaper photos. Each set keeps its own photos per time of day on the device, so switching
 * theme doesn't throw away the other set's photos. Landscapes keeps the folders it has always used.
 */
enum class WallpaperSet(val folder: String, val keyPrefix: String) {
    LANDSCAPES("wallpapers", ""),
    // Christmas photos (folder renamed from "festive" in 0.1.25, so the earlier wintry ones are dropped).
    FESTIVE("wallpapers/christmas", "XMAS_");

    /** Key for this set's per-phase prefs (photo order, last shown). Landscapes keeps the old keys. */
    fun key(phase: Phase) = keyPrefix + phase.name
}

/**
 * The theme chosen in Settings. Seasonal shows Christmas from 1 December to 6 January (Twelfth Night),
 * Landscapes the rest of the year. (Enum names kept so saved settings still work.)
 */
enum class WallpaperTheme(val label: String) {
    LANDSCAPES("Landscapes"),
    FESTIVE("Christmas"),
    SEASONAL("Seasonal – Christmas 1 Dec to 6 Jan");

    fun setFor(date: java.time.LocalDate): WallpaperSet = when (this) {
        LANDSCAPES -> WallpaperSet.LANDSCAPES
        FESTIVE -> WallpaperSet.FESTIVE
        SEASONAL -> if (date.monthValue == 12 || (date.monthValue == 1 && date.dayOfMonth <= 6)) WallpaperSet.FESTIVE else WallpaperSet.LANDSCAPES
    }
}

/**
 * Photos from Unsplash, picked to suit each time of day, in two sets: landscapes and festive.
 *
 * - Tops up at most once a day per time of day (hourly while fewer than 20 are saved), with a mix of
 *   three searches, four photos each. Far below the 50-an-hour limit of a free key.
 * - Keeps up to 24 per time of day on the device, so wallpapers still show without internet.
 * - Shows them in a shuffled order, reshuffled each time round ([step]).
 * - Tells Unsplash when a photo is first used, as their API guidelines require.
 */
object UnsplashWallpapers {
    private const val TAG = "Wallpapers"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val HOUR_MS = 60L * 60 * 1000
    private const val KEEP_PER_PHASE = 24
    private const val FILL_TO = 20
    private const val SEARCHES_PER_FETCH = 3
    private const val PER_SEARCH = 4
    // Other times of day with fewer than this are fetched ahead (the screensaver mixes in others below 6).
    private const val PREFETCH_BELOW = 8
    private const val RETRY_MS = 5L * 60 * 1000

    // Several searches per time of day; one is picked at random for each fetch.
    private val landscapeQueries = mapOf(
        Phase.DAWN to listOf("sunrise landscape", "misty morning landscape", "sunrise mountains", "dawn lake", "sunrise coast"),
        Phase.DAY to listOf("mountain lake landscape", "alpine valley", "coastline landscape", "green hills landscape", "forest landscape", "lake district", "scottish highlands"),
        Phase.DUSK to listOf("sunset landscape", "golden hour landscape", "sunset mountains", "sunset sea", "dusk countryside"),
        Phase.NIGHT to listOf("night sky landscape", "milky way landscape", "starry night mountains", "aurora landscape", "moonlit landscape"),
    )

    // Christmas: every search names Christmas (Unsplash has no seasonal filter, only search words),
    // snowy Christmas villages and markets by day, Christmas lights after dark.
    // Jon's search words (16 Dec): "christmas landscape …" and "christmas winter …" keep it scenic.
    private val festiveQueries = mapOf(
        Phase.DAWN to listOf("christmas landscape", "christmas winter morning", "christmas winter road", "christmas snow landscape"),
        Phase.DAY to listOf("christmas landscape", "christmas winter road", "christmas snow landscape", "christmas winter forest", "christmas winter landscape"),
        Phase.DUSK to listOf("christmas landscape lights", "christmas winter evening", "christmas winter road", "christmas winter sunset"),
        Phase.NIGHT to listOf("christmas landscape lights", "christmas winter night", "christmas winter road night", "christmas lights landscape night", "christmas winter night lights"),
    )

    /**
     * Whether a saved photo still belongs: its search is still in the list. Older landscape photos (saved
     * before searches were recorded) stay; older Christmas ones (from the church-heavy searches) go.
     */
    private fun isCurrent(set: WallpaperSet, phase: Phase, photo: CachedPhoto): Boolean =
        if (photo.query.isBlank()) set == WallpaperSet.LANDSCAPES
        else photo.query in queriesFor(set).getValue(phase)

    /** Removes the photos from before 0.1.25's Christmas searches (the old "festive" folder). */
    fun dropOldFestive(context: Context) {
        val old = File(context.filesDir, "wallpapers/festive")
        if (old.exists()) old.deleteRecursively()
    }

    private fun queriesFor(set: WallpaperSet) = if (set == WallpaperSet.FESTIVE) festiveQueries else landscapeQueries

    private fun phaseDir(context: Context, set: WallpaperSet, phase: Phase): File =
        File(context.filesDir, "${set.folder}/${phase.name.lowercase()}").apply { mkdirs() }

    fun photoFile(context: Context, set: WallpaperSet, phase: Phase, photo: CachedPhoto): File =
        File(phaseDir(context, set, phase), "${photo.id}.jpg")

    /** Photos already on the device for this set and time of day (only ones whose image file exists). */
    fun cached(context: Context, set: WallpaperSet, phase: Phase): List<CachedPhoto> =
        readIndex(phaseDir(context, set, phase)).filter { isCurrent(set, phase, it) && photoFile(context, set, phase, it).exists() }

    /**
     * Tops up [phase] (the time of day now), then any other time of day in the set that has only a few
     * photos, so the next time of day already has its own photos when it arrives – even if the
     * launcher is behind the screensaver or the TV is in standby at the changeover. Returns true if
     * new photos arrived for [phase].
     */
    fun topUp(context: Context, set: WallpaperSet, phase: Phase): Boolean {
        val arrived = runCatching { refreshIfNeeded(context, set, phase) }.getOrDefault(false)
        for (other in Phase.entries) {
            if (other == phase || cached(context, set, other).size >= PREFETCH_BELOW) continue
            runCatching { refreshIfNeeded(context, set, other) }
        }
        return arrived
    }

    /** True if the device has a working internet connection right now (Wi-Fi can take a while after standby). */
    private fun online(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)

    // When a top-up last failed, per set and time of day, so a failing one is retried after a few
    // minutes rather than hammering the 50-an-hour key (shared by every box).
    private val failedAt = mutableMapOf<String, Long>()

    /** Fetches new photos if none were fetched for this set and time of day in the last day. Returns true if new ones arrived. */
    @Synchronized   // the launcher and the screensaver can both ask at once
    fun refreshIfNeeded(context: Context, set: WallpaperSet, phase: Phase): Boolean {
        val key = Prefs.unsplashKey(context) ?: return false
        val dir = phaseDir(context, set, phase)
        // Photos from searches no longer in the list are dropped first, so they're replaced straight away.
        val index = readIndex(dir).filter { isCurrent(set, phase, it) }
        val newest = index.maxOfOrNull { it.fetchedAt } ?: 0L
        val now = System.currentTimeMillis()
        val gap = if (index.size < FILL_TO) HOUR_MS else DAY_MS
        if (now - newest < gap) return false
        if (now - (failedAt[set.key(phase)] ?: 0L) < RETRY_MS) return false
        // No internet yet (e.g. just woken from standby): don't use up requests, try again on the next check.
        if (!online(context)) return false
        val result = fetch(key, dir, set, phase, index, now)
        if (result) failedAt.remove(set.key(phase)) else failedAt[set.key(phase)] = now
        Log.i(TAG, "Top-up ${set.name} ${phase.name}: ${if (result) "new photos" else "nothing new"}")
        return result
    }

    private fun fetch(key: String, dir: File, set: WallpaperSet, phase: Phase, index: List<CachedPhoto>, now: Long): Boolean {

        // A mix: three different searches, a few photos from each, so one search can't fill the screen.
        val fresh = mutableListOf<CachedPhoto>()
        for (search in queriesFor(set).getValue(phase).shuffled().take(SEARCHES_PER_FETCH)) {
            val body = runCatching {
                httpGet(
                    "https://api.unsplash.com/photos/random?count=$PER_SEARCH&orientation=landscape&content_filter=high&query=${URLEncoder.encode(search, "UTF-8")}",
                    key,
                )
            }.onFailure { Log.w(TAG, "Search failed: $search", it) }.getOrNull() ?: continue
            val results = JSONArray(body)
            for (i in 0 until results.length()) {
                val o = results.getJSONObject(i)
                val id = o.getString("id")
                if (fresh.any { it.id == id }) continue
                val raw = o.getJSONObject("urls").getString("raw")
                val user = o.getJSONObject("user")
                val photo = CachedPhoto(
                    id = id,
                    author = user.optString("name", "Unknown"),
                    authorUrl = user.getJSONObject("links").optString("html", ""),
                    downloadLocation = o.getJSONObject("links").optString("download_location", ""),
                    fetchedAt = now,
                    tracked = index.firstOrNull { it.id == id }?.tracked ?: false,
                    query = search,
                )
                val file = File(dir, "$id.jpg")
                if (!file.exists()) {
                    val separator = if (raw.contains('?')) "&" else "?"
                    val ok = runCatching { download("$raw${separator}w=1920&h=1080&fit=crop&q=90&fm=jpg", file) }
                        .onFailure { Log.w(TAG, "Download failed for $id", it) }
                        .isSuccess
                    if (!ok) continue
                }
                fresh += photo
            }
        }
        if (fresh.isEmpty()) return false

        val merged = (fresh + index.filter { old -> fresh.none { it.id == old.id } }).take(KEEP_PER_PHASE)
        val keep = merged.map { "${it.id}.jpg" }.toSet()
        dir.listFiles()?.forEach { f -> if (f.name.endsWith(".jpg") && f.name !in keep) f.delete() }
        writeIndex(dir, merged)
        return true
    }

    /**
     * The photo [delta] steps (1 = next, -1 = previous) from [currentId] in this time of day's
     * shuffled order. Going past the end reshuffles (never repeating the photo just shown); newly
     * downloaded photos are slotted in at random points still to come. [photos] must not be empty.
     */
    fun step(context: Context, set: WallpaperSet, phase: Phase, photos: List<CachedPhoto>, currentId: String?, delta: Int): CachedPhoto {
        val byId = photos.associateBy { it.id }
        val order = Prefs.wallpaperOrder(context, set.key(phase)).filter { it in byId }.toMutableList()
        if (order.isEmpty()) {
            order += photos.map { it.id }.shuffled()
        } else {
            val start = order.indexOf(currentId) + 1
            photos.map { it.id }.filter { it !in order }.shuffled().forEach { id ->
                order.add((start..order.size).random(), id)
            }
        }
        val index = order.indexOf(currentId)
        val target = if (index < 0) 0 else index + delta
        val pickId = when {
            target >= order.size -> {
                // Round again in a new order, not starting with the photo just shown.
                val fresh = order.shuffled().toMutableList()
                if (fresh.size > 1 && fresh.first() == currentId) fresh.add(fresh.removeAt(0))
                order.clear()
                order += fresh
                order.first()
            }
            target < 0 -> order.last()
            else -> order[target]
        }
        Prefs.setWallpaperOrder(context, set.key(phase), order)
        return byId.getValue(pickId)
    }

    /** Lets Unsplash count a use of the photo (required by their guidelines). Safe to call repeatedly. */
    fun trackUse(context: Context, set: WallpaperSet, phase: Phase, photo: CachedPhoto) {
        if (photo.tracked || photo.downloadLocation.isBlank()) return
        val key = Prefs.unsplashKey(context) ?: return
        runCatching { httpGet(photo.downloadLocation, key) }
            .onSuccess {
                val dir = phaseDir(context, set, phase)
                writeIndex(dir, readIndex(dir).map { if (it.id == photo.id) it.copy(tracked = true) else it })
            }
            .onFailure { Log.w(TAG, "Could not report use of ${photo.id}", it) }
    }

    /**
     * Loads a saved photo at full quality. Photos are saved at 1920×1080 (the TV's UI resolution), so
     * they're never scaled down; only an unexpectedly huge file would be.
     */
    fun decode(file: File, reqWidth: Int = 1920, reqHeight: Int = 1080): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= reqWidth && bounds.outHeight / (sample * 2) >= reqHeight) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            inScaled = false
        }
        BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
    }.getOrNull()

    /**
     * The set to show for [phase]: the theme's set, or Landscapes while the festive photos are still
     * downloading (so the screen never drops to the drawn landscape when switching).
     */
    fun shownSet(context: Context, wanted: WallpaperSet, phase: Phase): WallpaperSet =
        if (wanted != WallpaperSet.LANDSCAPES && cached(context, wanted, phase).isEmpty()) WallpaperSet.LANDSCAPES else wanted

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
                    query = o.optString("query", ""),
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
                    .put("query", p.query)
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
