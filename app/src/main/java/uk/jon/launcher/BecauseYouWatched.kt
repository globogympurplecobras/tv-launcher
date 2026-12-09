package uk.jon.launcher

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

/** "Because you watched …": TMDB recommendations for the last film or series finished in Stremio. */
data class BecauseRow(val sourceId: String, val sourceName: String, val items: List<TrendingItem>) {
    val title: String get() = "Because you watched $sourceName"
}

/**
 * Picks the most recent thing finished in Stremio (over 95% watched, or marked watched), asks TMDB
 * for recommendations, drops anything already watched and keeps titles with streams (same rating
 * filter as Trending). Worked out again when something new is finished, otherwise once a day.
 * If the latest title has too few recommendations, the one before it is tried (up to 3).
 */
object BecauseYouWatched {
    private const val TAG = "BecauseYouWatched"
    private const val STALE_MS = 24L * 60 * 60 * 1000
    private const val MAX_ITEMS = 30
    private const val MIN_ITEMS = 6
    private const val SOURCES_TRIED = 3

    private fun file(context: Context) = File(context.filesDir, "because.json")

    private data class Finished(val id: String, val type: String, val name: String, val at: Long)

    fun cached(context: Context): BecauseRow? = runCatching {
        val o = JSONObject(file(context).readText())
        val arr = o.getJSONArray("items")
        val items = (0 until arr.length()).mapNotNull { i ->
            val e = arr.optJSONObject(i) ?: return@mapNotNull null
            TrendingItem(e.optInt("id"), e.optString("type"), e.optString("title"), e.optString("meta"),
                e.optString("image").takeIf { s -> s.startsWith("http") })
        }
        BecauseRow(o.optString("sourceId"), o.optString("sourceName"), items)
    }.getOrNull()?.takeIf { it.items.isNotEmpty() }

    /** Returns a new row, or null if nothing changed (or no TMDB key / Stremio library). Blocking. */
    fun refreshIfNeeded(context: Context): BecauseRow? {
        val key = Prefs.tmdbKey(context) ?: return null
        val library = runCatching { JSONArray(File(context.filesDir, "stremio-library.json").readText()) }.getOrNull() ?: return null
        val finished = finished(library)
        val latest = finished.firstOrNull() ?: return null
        val saved = runCatching { JSONObject(file(context).readText()) }.getOrNull()
        if (saved != null && saved.optString("latestId") == latest.id &&
            System.currentTimeMillis() - saved.optLong("fetchedAt") < STALE_MS
        ) return null

        val seen = finished.map { it.id }.toSet()
        var best: BecauseRow? = null
        for (source in finished.take(SOURCES_TRIED)) {
            val row = runCatching { rowFor(context, key, source, seen) }
                .onFailure { Log.i(TAG, "No recommendations for ${source.id}: ${it.message}") }
                .getOrNull() ?: continue
            if (best == null || row.items.size > best.items.size) best = row
            if (row.items.size >= MIN_ITEMS) break
        }
        val row = best ?: BecauseRow(latest.id, latest.name, emptyList())
        save(context, latest.id, row)
        return row
    }

    private fun rowFor(context: Context, key: String, source: Finished, seen: Set<String>): BecauseRow? {
        val tmdbType = if (source.type == "movie") "movie" else "tv"
        val find = JSONObject(Net.get("https://api.themoviedb.org/3/find/${source.id}?api_key=$key&external_source=imdb_id"))
        val tmdbId = find.optJSONArray(if (tmdbType == "movie") "movie_results" else "tv_results")
            ?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 } ?: return null
        val results = JSONArray()
        for (page in 1..2) runCatching {
            val arr = JSONObject(Net.get("https://api.themoviedb.org/3/$tmdbType/$tmdbId/recommendations?api_key=$key&language=en-GB&page=$page"))
                .getJSONArray("results")
            for (i in 0 until arr.length()) results.put(arr.get(i))
        }
        val candidates = Tmdb.parseResults(results, defaultType = tmdbType, max = 40)
        val shown = Streams.keepStreamable(context, candidates, MAX_ITEMS) { item ->
            Tmdb.imdbId(context, item)?.takeIf { it !in seen }?.let { imdb ->
                if (item.mediaType == "movie") "movie" to imdb else "series" to "$imdb:1:1"
            }
        }
        return BecauseRow(source.id, source.name, shown)
    }

    /**
     * Films and series in the Stremio library that were finished, most recent first: over 95%
     * watched, marked watched, or (series) moved on to "up next" after finishing an episode.
     */
    private fun finished(library: JSONArray): List<Finished> {
        val list = mutableListOf<Finished>()
        for (i in 0 until library.length()) {
            val o = library.optJSONObject(i) ?: continue
            val type = o.optString("type")
            if (type != "movie" && type != "series") continue
            if (o.optBoolean("removed") && !o.optBoolean("temp")) continue
            val id = o.optString("_id")
            if (!id.startsWith("tt")) continue
            val state = o.optJSONObject("state") ?: continue
            val offset = state.optLong("timeOffset", 0L)
            val duration = state.optLong("duration", 0L)
            val done = (duration > 0L && offset > duration * 0.95) ||
                state.optInt("timesWatched", 0) > 0 ||
                state.optInt("flaggedWatched", 0) > 0 ||
                (type == "series" && offset in 1..1000)
            if (!done) continue
            val last = state.optString("lastWatched").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val at = runCatching { Instant.parse(last).toEpochMilli() }.getOrNull() ?: continue
            list += Finished(id, type, o.optString("name", "Untitled"), at)
        }
        return list.sortedByDescending { it.at }
    }

    private fun save(context: Context, latestId: String, row: BecauseRow) {
        val arr = JSONArray()
        row.items.forEach {
            arr.put(JSONObject().put("id", it.tmdbId).put("type", it.mediaType).put("title", it.title).put("meta", it.meta).put("image", it.image ?: ""))
        }
        val o = JSONObject()
            .put("fetchedAt", System.currentTimeMillis())
            .put("latestId", latestId)
            .put("sourceId", row.sourceId)
            .put("sourceName", row.sourceName)
            .put("items", arr)
        val tmp = File(context.filesDir, "because.json.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file(context))
    }

    /** Forgets the saved row so it's worked out again (used when a new key arrives). */
    fun invalidate(context: Context) {
        file(context).delete()
    }
}
