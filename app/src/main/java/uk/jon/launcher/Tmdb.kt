package uk.jon.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A film or series from TMDB's weekly trending list. */
data class TrendingItem(
    val tmdbId: Int,
    val mediaType: String,   // "movie" or "tv"
    val title: String,
    val meta: String,        // e.g. "Film · 2026"
    val image: String?,
)

/**
 * TMDB's "trending this week", refreshed at most every 6 hours and saved on the device.
 * Selecting a title looks up its IMDb id and opens it in Stremio.
 * TMDB asks apps to credit them, so the row shows "Data from TMDB".
 */
object Tmdb {
    private const val STALE_MS = 6L * 60 * 60 * 1000
    private const val MAX_ITEMS = 30   // the row shows 12; "See more" shows the rest
    private const val MAX_CANDIDATES = 40   // after the rating filter, so 12 with streams can usually be found
    private const val PAGES = 3              // trending pages read (20 titles each) before the rating filter

    // TMDB trending measures buzz, not quality: titles rated below this, or with too few votes to
    // tell, are left out (0.1.15).
    const val MIN_RATING = 6.5
    const val MIN_VOTES = 30

    private fun cacheFile(context: Context) = File(context.filesDir, "tmdb-trending.json")
    private fun shownFile(context: Context) = File(context.filesDir, "tmdb-shown.json")
    private fun imdbFile(context: Context) = File(context.filesDir, "tmdb-imdb.json")

    /** Everything in the saved trending list (before the streams check). */
    fun cached(context: Context): List<TrendingItem> = runCatching {
        parse(JSONObject(cacheFile(context).readText()).getJSONArray("results"))
    }.getOrDefault(emptyList())

    /** What the row showed last time (only titles with streams), so it appears instantly. */
    fun cachedShown(context: Context): List<TrendingItem> {
        val all = cached(context)
        val ids = runCatching { JSONArray(shownFile(context).readText()) }.getOrNull() ?: return emptyList()
        val keys = (0 until ids.length()).map { ids.optString(it) }
        return keys.mapNotNull { k -> all.firstOrNull { "${it.mediaType}:${it.tmdbId}" == k } }
    }

    /**
     * Keeps trending titles that have streams in Jon's Stremio add-ons (up to 30) and saves the
     * result. Series are checked with S1 E1. Blocking: call off the main thread.
     */
    fun streamable(context: Context, candidates: List<TrendingItem>): List<TrendingItem> {
        val shown = Streams.keepStreamable(context, candidates, MAX_ITEMS) { item ->
            imdbId(context, item)?.let { imdb ->
                if (item.mediaType == "movie") "movie" to imdb else "series" to "$imdb:1:1"
            }
        }
        val arr = JSONArray()
        shown.forEach { arr.put("${it.mediaType}:${it.tmdbId}") }
        val tmp = File(context.filesDir, "tmdb-shown.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(shownFile(context))
        return shown
    }

    /** Fetches a new list (candidates for the row) if the saved one is over 6 hours old. Returns null if nothing changed or no key. */
    fun refreshIfStale(context: Context): List<TrendingItem>? {
        val key = Prefs.tmdbKey(context) ?: return null
        val file = cacheFile(context)
        val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
        val fetchedAt = saved?.optLong("fetchedAt", 0L) ?: 0L
        // A list saved by an older version (fewer pages) is fetched again straight away.
        val pages = saved?.optInt("pages", 2) ?: 0
        if (System.currentTimeMillis() - fetchedAt < STALE_MS && pages >= PAGES) return null

        val results = JSONObject(Net.get("https://api.themoviedb.org/3/trending/all/week?api_key=$key&language=en-GB"))
            .getJSONArray("results")
        // More pages too, so there's enough left after the rating filter and the streams check.
        for (page in 2..PAGES) runCatching {
            val more = JSONObject(Net.get("https://api.themoviedb.org/3/trending/all/week?api_key=$key&language=en-GB&page=$page"))
                .getJSONArray("results")
            for (i in 0 until more.length()) results.put(more.get(i))
        }
        val tmp = File(context.filesDir, "tmdb-trending.json.tmp")
        tmp.writeText(JSONObject().put("fetchedAt", System.currentTimeMillis()).put("pages", PAGES).put("results", results).toString())
        tmp.renameTo(file)
        return parse(results)
    }

    /** Clears the "fresh" timer so the next refresh fetches again (used when a new key arrives). */
    fun invalidate(context: Context) {
        cacheFile(context).takeIf { it.exists() }?.let { f ->
            runCatching {
                val o = JSONObject(f.readText()).put("fetchedAt", 0L)
                f.writeText(o.toString())
            }
        }
    }

    private fun parse(results: JSONArray): List<TrendingItem> = parseResults(results)

    /**
     * Films and series from a TMDB list (trending, recommendations…) that have a backdrop and pass
     * the rating filter. [defaultType] is used when a result doesn't say whether it's a film or series.
     */
    fun parseResults(results: JSONArray, defaultType: String? = null, max: Int = MAX_CANDIDATES): List<TrendingItem> {
        val items = mutableListOf<TrendingItem>()
        for (i in 0 until results.length()) {
            val o = results.optJSONObject(i) ?: continue
            val type = o.optString("media_type").takeIf { it.isNotBlank() && it != "null" } ?: defaultType ?: continue
            if (type != "movie" && type != "tv") continue
            if (o.optDouble("vote_average", 0.0) < MIN_RATING || o.optInt("vote_count", 0) < MIN_VOTES) continue
            val backdrop = o.optString("backdrop_path").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val title = (if (type == "movie") o.optString("title") else o.optString("name"))
                .takeIf { it.isNotBlank() } ?: continue
            val date = if (type == "movie") o.optString("release_date") else o.optString("first_air_date")
            val year = date.take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
            val kind = if (type == "movie") "Film" else "Series"
            items += TrendingItem(
                tmdbId = o.optInt("id"),
                mediaType = type,
                title = title,
                meta = if (year != null) "$kind · $year" else kind,
                image = "https://image.tmdb.org/t/p/w300$backdrop",
            )
            if (items.size >= max) break
        }
        return items
    }

    /** Looks up the IMDb id Stremio needs (saved on the device once found). Blocking: call off the main thread. */
    fun imdbId(context: Context, item: TrendingItem): String? {
        val mapKey = "${item.mediaType}:${item.tmdbId}"
        synchronized(imdbLock) {
            readImdbMap(context).optString(mapKey).takeIf { it.startsWith("tt") }?.let { return it }
        }
        val key = Prefs.tmdbKey(context) ?: return null
        val found = runCatching {
            JSONObject(Net.get("https://api.themoviedb.org/3/${item.mediaType}/${item.tmdbId}/external_ids?api_key=$key"))
                .optString("imdb_id")
                .takeIf { it.startsWith("tt") }
        }.getOrNull() ?: return null
        synchronized(imdbLock) {
            val map = readImdbMap(context).put(mapKey, found)
            val tmp = File(context.filesDir, "tmdb-imdb.json.tmp")
            tmp.writeText(map.toString())
            tmp.renameTo(imdbFile(context))
        }
        return found
    }

    private val imdbLock = Any()
    private fun readImdbMap(context: Context): JSONObject =
        runCatching { JSONObject(imdbFile(context).readText()) }.getOrDefault(JSONObject())
}
