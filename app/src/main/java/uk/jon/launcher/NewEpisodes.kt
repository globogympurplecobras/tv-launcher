package uk.jon.launcher

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A newly released episode of a series Jon is watching in Stremio (the first one he hasn't seen). */
data class NewEpisode(
    val seriesId: String,     // IMDb id
    val name: String,
    val videoId: String,      // tt…:season:episode
    val released: Long,
    val meta: String,         // "S3 · E5 · Out today" / "S3 · E5 + 1 more"
    val image: String?,
    val fallbackImage: String?,
)

/**
 * "New episodes": for each series watched in Stremio in the last 4 months, looks up its episode
 * list (Cinemeta, the same catalogue Stremio uses) and shows the first episode released in the last
 * 3 weeks that comes after the last one watched. Episode lists are saved on the device and
 * re-read at most every 6 hours, so the row appears instantly and works offline.
 */
object NewEpisodes {
    private const val TAG = "NewEpisodes"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val WINDOW_MS = 21 * DAY_MS          // how long a new episode stays in the row
    private const val WATCHING_MS = 120 * DAY_MS       // "being watched" = watched in the last 4 months
    private const val META_MS = 6L * 60 * 60 * 1000
    private const val MAX_ITEMS = 30

    private fun metaDir(context: Context) = File(context.filesDir, "series-meta").apply { mkdirs() }
    private fun metaFile(context: Context, id: String) = File(metaDir(context), "$id.json")

    private data class Watching(val id: String, val name: String, val season: Int, val episode: Int, val inclusive: Boolean, val poster: String?)
    private data class Ep(val season: Int, val episode: Int, val released: Long)

    /**
     * Works out the row from the saved Stremio library. With [network], episode lists older than
     * 6 hours are fetched again first (blocking: call off the main thread).
     */
    fun load(context: Context, network: Boolean): List<NewEpisode> {
        val library = runCatching { JSONArray(File(context.filesDir, "stremio-library.json").readText()) }.getOrNull()
            ?: return emptyList()
        val now = System.currentTimeMillis()
        val watching = watchedSeries(library, now)
        if (network) refreshMetas(context, watching.map { it.id }, now)

        val found = mutableListOf<NewEpisode>()
        for (w in watching) {
            val eps = readMeta(context, w.id)?.second ?: continue
            val fresh = eps.filter { ep ->
                ep.released in (now - WINDOW_MS)..now &&
                    (ep.season > w.season || (ep.season == w.season &&
                        (if (w.inclusive) ep.episode >= w.episode else ep.episode > w.episode)))
            }.sortedWith(compareBy({ it.season }, { it.episode }))
            val first = fresh.firstOrNull() ?: continue
            val label = "S${first.season} · E${first.episode}"
            found += NewEpisode(
                seriesId = w.id,
                name = w.name,
                videoId = "${w.id}:${first.season}:${first.episode}",
                released = first.released,
                meta = if (fresh.size > 1) "$label + ${fresh.size - 1} more" else "$label · ${age(first.released, now)}",
                image = "https://images.metahub.space/background/medium/${w.id}/img",
                fallbackImage = w.poster,
            )
        }
        // Newest release first.
        return found.sortedByDescending { it.released }.take(MAX_ITEMS)
    }

    private fun age(released: Long, now: Long): String {
        val days = ((now - released) / DAY_MS).toInt()
        return when {
            days <= 0 -> "Out today"
            days == 1 -> "Out yesterday"
            else -> "Out $days days ago"
        }
    }

    /** Series in the library (or watched without adding) watched recently, with the last episode played. */
    private fun watchedSeries(library: JSONArray, now: Long): List<Watching> {
        val list = mutableListOf<Watching>()
        for (i in 0 until library.length()) {
            val o = library.optJSONObject(i) ?: continue
            if (o.optString("type") != "series") continue
            if (o.optBoolean("removed") && !o.optBoolean("temp")) continue
            val id = o.optString("_id")
            if (!id.startsWith("tt")) continue
            val state = o.optJSONObject("state") ?: continue
            val last = state.optString("lastWatched").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val lastAt = runCatching { Instant.parse(last).toEpochMilli() }.getOrNull() ?: continue
            if (now - lastAt > WATCHING_MS) continue
            val video = state.optString("video_id").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val parts = video.split(":")
            if (parts.size < 3) continue
            val season = parts[1].toIntOrNull() ?: continue
            val episode = parts[2].toIntOrNull() ?: continue
            // Stremio sets the resume point to 1ms on the next episode when one finishes ("up next",
            // not started yet), so that episode counts as unwatched. 0 = finished, more = part-way.
            val offset = state.optLong("timeOffset", 0L)
            val poster = o.optString("poster").takeIf { it.startsWith("http") }
            list += Watching(id, o.optString("name", "Untitled"), season, episode, offset in 1..1000, poster)
        }
        return list
    }

    private fun refreshMetas(context: Context, ids: List<String>, now: Long) {
        val stale = ids.filter { id -> (readMeta(context, id)?.first ?: 0L) < now - META_MS }
        if (stale.isEmpty()) return
        val pool = Executors.newFixedThreadPool(4)
        try {
            pool.invokeAll(
                stale.map { id -> Callable { runCatching { fetchMeta(context, id, now) }.onFailure { Log.i(TAG, "No episode list for $id: ${it.message}") } } },
                2, TimeUnit.MINUTES,
            )
        } finally {
            pool.shutdownNow()
        }
    }

    /** Saves just season, episode and release time for each episode (keeps the files small). */
    private fun fetchMeta(context: Context, id: String, now: Long) {
        val videos = JSONObject(Net.get("https://v3-cinemeta.strem.io/meta/series/$id.json"))
            .optJSONObject("meta")?.optJSONArray("videos") ?: JSONArray()
        val eps = JSONArray()
        for (i in 0 until videos.length()) {
            val v = videos.optJSONObject(i) ?: continue
            val season = v.optInt("season", 0)
            val episode = v.optInt("episode", v.optInt("number", 0))
            if (season <= 0 || episode <= 0) continue
            val released = v.optString("released").takeIf { it.isNotBlank() && it != "null" }
                ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: continue
            eps.put(JSONArray().put(season).put(episode).put(released))
        }
        val file = metaFile(context, id)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(JSONObject().put("fetchedAt", now).put("eps", eps).toString())
        tmp.renameTo(file)
    }

    private fun readMeta(context: Context, id: String): Pair<Long, List<Ep>>? = runCatching {
        val o = JSONObject(metaFile(context, id).readText())
        val arr = o.getJSONArray("eps")
        o.optLong("fetchedAt") to (0 until arr.length()).map { i ->
            val e = arr.getJSONArray(i)
            Ep(e.getInt(0), e.getInt(1), e.getLong(2))
        }
    }.getOrNull()
}
