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
    private const val MAX_ITEMS = 12

    private fun cacheFile(context: Context) = File(context.filesDir, "tmdb-trending.json")

    fun cached(context: Context): List<TrendingItem> = runCatching {
        parse(JSONObject(cacheFile(context).readText()).getJSONArray("results"))
    }.getOrDefault(emptyList())

    /** Fetches a new list if the saved one is over 6 hours old. Returns null if nothing changed or no key. */
    fun refreshIfStale(context: Context): List<TrendingItem>? {
        val key = Prefs.tmdbKey(context) ?: return null
        val file = cacheFile(context)
        val fetchedAt = runCatching { JSONObject(file.readText()).optLong("fetchedAt", 0L) }.getOrDefault(0L)
        if (System.currentTimeMillis() - fetchedAt < STALE_MS) return null

        val body = JSONObject(Net.get("https://api.themoviedb.org/3/trending/all/week?api_key=$key&language=en-GB"))
        val results = body.getJSONArray("results")
        val tmp = File(context.filesDir, "tmdb-trending.json.tmp")
        tmp.writeText(JSONObject().put("fetchedAt", System.currentTimeMillis()).put("results", results).toString())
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

    private fun parse(results: JSONArray): List<TrendingItem> {
        val items = mutableListOf<TrendingItem>()
        for (i in 0 until results.length()) {
            val o = results.optJSONObject(i) ?: continue
            val type = o.optString("media_type")
            if (type != "movie" && type != "tv") continue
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
            if (items.size >= MAX_ITEMS) break
        }
        return items
    }

    /** Looks up the IMDb id Stremio needs. Blocking: call off the main thread. */
    fun imdbId(context: Context, item: TrendingItem): String? {
        val key = Prefs.tmdbKey(context) ?: return null
        return runCatching {
            JSONObject(Net.get("https://api.themoviedb.org/3/${item.mediaType}/${item.tmdbId}/external_ids?api_key=$key"))
                .optString("imdb_id")
                .takeIf { it.startsWith("tt") }
        }.getOrNull()
    }
}
