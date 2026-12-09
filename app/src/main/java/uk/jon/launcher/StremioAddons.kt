package uk.jon.launcher

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One add-on installed in Jon's Stremio account. [base] is its address without "/manifest.json". */
data class Addon(val base: String, val manifest: JSONObject) {
    val name: String get() = manifest.optString("name", base)

    /** True if the add-on offers [resource] (e.g. "stream") for [type] and IMDb ids. */
    fun offers(resource: String, type: String): Boolean {
        val resources = manifest.optJSONArray("resources") ?: return false
        val topTypes = manifest.optJSONArray("types").strings()
        val topPrefixes = manifest.optJSONArray("idPrefixes").strings()
        for (i in 0 until resources.length()) {
            val r = resources.opt(i)
            val (name, types, prefixes) = when (r) {
                is String -> Triple(r, topTypes, topPrefixes)
                is JSONObject -> Triple(
                    r.optString("name"),
                    r.optJSONArray("types")?.strings() ?: topTypes,
                    r.optJSONArray("idPrefixes")?.strings() ?: topPrefixes,
                )
                else -> Triple("", emptyList(), emptyList())
            }
            if (name != resource) continue
            if (types.isNotEmpty() && type !in types) continue
            if (prefixes.isNotEmpty() && prefixes.none { "tt".startsWith(it) || it.startsWith("tt") }) continue
            return true
        }
        return false
    }
}

private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }

/**
 * Reads the add-ons installed in Jon's Stremio account (using the auth key from set-keys.sh), so the
 * launcher can ask them things the same way Stremio does: the Letterboxd watchlist (Stremboxd) and
 * whether a title has any streams. The list is saved on the device and re-read every 6 hours.
 */
object StremioAddons {
    private const val TAG = "StremioAddons"
    private const val STALE_MS = 6L * 60 * 60 * 1000

    private fun cacheFile(context: Context) = File(context.filesDir, "stremio-addons.json")

    fun load(context: Context): List<Addon> {
        val file = cacheFile(context)
        val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
        val fresh = saved != null && System.currentTimeMillis() - saved.optLong("fetchedAt") < STALE_MS
        val addons = if (fresh) {
            saved!!.getJSONArray("addons")
        } else {
            val fetched = runCatching { fetch(context) }
                .onFailure { Log.w(TAG, "Couldn't read Stremio add-ons", it) }
                .getOrNull()
            if (fetched != null) {
                val tmp = File(context.filesDir, "stremio-addons.json.tmp")
                tmp.writeText(JSONObject().put("fetchedAt", System.currentTimeMillis()).put("addons", fetched).toString())
                tmp.renameTo(file)
                fetched
            } else {
                saved?.optJSONArray("addons") ?: return emptyList()
            }
        }
        val list = mutableListOf<Addon>()
        for (i in 0 until addons.length()) {
            val o = addons.optJSONObject(i) ?: continue
            val url = o.optString("transportUrl")
            val manifest = o.optJSONObject("manifest") ?: continue
            if (!url.startsWith("http")) continue
            list += Addon(url.removeSuffix("/manifest.json").trimEnd('/'), manifest)
        }
        return list
    }

    private fun fetch(context: Context): JSONArray? {
        val authKey = Prefs.stremioKey(context) ?: return null
        val request = JSONObject().put("authKey", authKey).put("type", "AddonCollectionGet").put("update", true)
        val response = JSONObject(Net.postJson("https://api.strem.io/api/addonCollectionGet", request.toString()))
        response.optJSONObject("error")?.let { throw IOException("Stremio: ${it.optString("message", "error")}") }
        return response.getJSONObject("result").getJSONArray("addons")
    }

    /** Clears the saved list so the next load asks Stremio again (e.g. a new auth key arrived). */
    fun invalidate(context: Context) {
        cacheFile(context).delete()
    }
}

/**
 * "Does this title have any streams?" — asks each of Jon's stream add-ons in turn (like Stremio's
 * stream list) and stops at the first one that returns something. Answers are saved: "yes" for
 * 3 days, "no" for 12 hours (new releases get streams later).
 */
object Streams {
    private const val TAG = "Streams"
    private const val YES_MS = 3L * 24 * 60 * 60 * 1000
    private const val NO_MS = 12L * 60 * 60 * 1000
    private const val PARALLEL = 6

    private fun cacheFile(context: Context) = File(context.filesDir, "stream-availability.json")
    private val lock = Any()

    /**
     * Keeps items that have streams, in order, until [limit] are found. Titles are checked [PARALLEL]
     * at a time. Items whose answer is unknown (no stream add-ons, or every add-on failed to answer)
     * are kept, so a network problem never empties a row. Blocking: call off the main thread.
     */
    fun <T> keepStreamable(
        context: Context,
        items: List<T>,
        limit: Int,
        videoOf: (T) -> Pair<String, String>?,   // (type, video id), or null to drop the item
    ): List<T> {
        val addons = StremioAddons.load(context)
        val cache = synchronized(lock) { readCache(context) }
        val pool = Executors.newFixedThreadPool(PARALLEL)
        val kept = mutableListOf<T>()
        try {
            for (batch in items.chunked(PARALLEL)) {
                if (kept.size >= limit) break
                val answers = pool.invokeAll(
                    batch.map { item ->
                        Callable<Boolean?> {
                            val video = videoOf(item)
                            if (video == null) false else check(addons, cache, video.first, video.second)
                        }
                    },
                    3, TimeUnit.MINUTES,
                ).map { f -> runCatching { f.get() }.getOrNull() }
                batch.forEachIndexed { i, item ->
                    if (answers[i] != false && kept.size < limit) kept += item
                }
            }
        } finally {
            pool.shutdownNow()
            synchronized(lock) { writeCache(context, cache) }
        }
        return kept
    }

    /** The saved answer for one title (no network): true/false, or null if not checked recently. */
    fun known(context: Context, type: String, videoId: String): Boolean? {
        val saved = synchronized(lock) { readCache(context) }.optJSONObject("$type/$videoId") ?: return null
        val ok = saved.optBoolean("ok")
        return if (System.currentTimeMillis() - saved.optLong("at") < if (ok) YES_MS else NO_MS) ok else null
    }

    /**
     * Checks one title now (saved answer if recent, else asks the stream add-ons) and saves the answer.
     * Used by the details page for titles no row has checked yet (e.g. search results). Blocking.
     */
    fun checkOne(context: Context, type: String, videoId: String): Boolean? {
        val addons = StremioAddons.load(context)
        val cache = synchronized(lock) { readCache(context) }
        val answer = check(addons, cache, type, videoId)
        synchronized(lock) {
            // Merge into whatever is saved now, so answers saved meanwhile by a row aren't lost.
            val latest = readCache(context)
            cache.optJSONObject("$type/$videoId")?.let { latest.put("$type/$videoId", it) }
            writeCache(context, latest)
        }
        return answer
    }

    /** true = has streams, false = every stream add-on answered with none, null = couldn't tell. */
    private fun check(addons: List<Addon>, cache: JSONObject, type: String, videoId: String): Boolean? {
        val key = "$type/$videoId"
        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache.optJSONObject(key)?.let { saved ->
                val ok = saved.optBoolean("ok")
                if (now - saved.optLong("at") < if (ok) YES_MS else NO_MS) return ok
            }
        }
        val sources = addons.filter { it.offers("stream", type) }
        if (sources.isEmpty()) return null
        var answered = 0
        for (addon in sources) {
            val count = runCatching {
                val url = "${addon.base}/stream/$type/${Uri.encode(videoId, ":")}.json"
                val streams = JSONObject(Net.get(url)).optJSONArray("streams") ?: JSONArray()
                // Count only playable streams: a direct link, a torrent or a YouTube video. Link-outs
                // ("externalUrl", e.g. buttons that open another app or website) don't count.
                (0 until streams.length()).count { i ->
                    val st = streams.optJSONObject(i)
                    st != null && (st.optString("url").isNotBlank() || st.optString("infoHash").isNotBlank() || st.optString("ytId").isNotBlank())
                }
            }.onFailure { Log.i(TAG, "${addon.name} didn't answer for $videoId: ${it.message}") }.getOrNull()
            if (count == null) continue
            answered++
            if (count > 0) {
                synchronized(cache) { cache.put(key, JSONObject().put("ok", true).put("at", now)) }
                return true
            }
        }
        if (answered == 0) return null
        synchronized(cache) { cache.put(key, JSONObject().put("ok", false).put("at", now)) }
        return false
    }

    private fun readCache(context: Context): JSONObject =
        runCatching { JSONObject(cacheFile(context).readText()) }.getOrDefault(JSONObject())

    private fun writeCache(context: Context, cache: JSONObject) {
        // Drop answers older than the longest expiry so the file doesn't grow forever.
        val now = System.currentTimeMillis()
        val stale = cache.keys().asSequence().filter { now - (cache.optJSONObject(it)?.optLong("at") ?: 0L) > YES_MS }.toList()
        stale.forEach { cache.remove(it) }
        val tmp = File(context.filesDir, "stream-availability.json.tmp")
        tmp.writeText(cache.toString())
        tmp.renameTo(cacheFile(context))
    }

    fun clear(context: Context) {
        synchronized(lock) { cacheFile(context).delete() }
    }
}

/** A film from Jon's Letterboxd watchlist (via the Stremboxd add-on). */
data class WatchlistItem(val imdbId: String, val name: String, val meta: String, val image: String, val poster: String?)

/**
 * "From your watchlist": reads the watchlist catalog of the Stremboxd add-on installed in Stremio
 * (several pages if it has them), picks films at random from the whole list, keeps up to 40 that have
 * streams and saves them so the row shows instantly. Refreshed (with a new random pick) at most every
 * 6 hours; the home screen also shuffles which ones it shows.
 */
object Watchlist {
    private const val TAG = "Watchlist"
    private const val STALE_MS = 6L * 60 * 60 * 1000
    private const val MAX_ITEMS = 40      // films kept (the row shows 12, "See more" shows them all)
    private const val MAX_CHECKED = 150   // random films checked for streams, at most
    private const val MAX_PAGES = 6

    private fun cacheFile(context: Context) = File(context.filesDir, "watchlist.json")

    fun cached(context: Context): List<WatchlistItem> = runCatching {
        parse(JSONObject(cacheFile(context).readText()).getJSONArray("items"))
    }.getOrDefault(emptyList())

    /** True if a Letterboxd watchlist catalog was found last time (decides whether to show a hint). */
    fun found(context: Context): Boolean =
        runCatching { JSONObject(cacheFile(context).readText()).optBoolean("found") }.getOrDefault(false)

    /** Returns the new list, or null if it's still fresh / nothing could be read. */
    fun refreshIfStale(context: Context, force: Boolean = false): List<WatchlistItem>? {
        val saved = runCatching { JSONObject(cacheFile(context).readText()) }.getOrNull()
        if (!force && saved != null && System.currentTimeMillis() - saved.optLong("fetchedAt") < STALE_MS) return null
        val addons = StremioAddons.load(context)
        if (addons.isEmpty()) return null

        val (addon, catalogId) = findCatalog(addons) ?: run {
            save(context, JSONArray(), found = false)
            return emptyList()
        }
        val catalogUrl = "${addon.base}/catalog/movie/${Uri.encode(catalogId)}"
        val first = runCatching {
            JSONObject(Net.get("$catalogUrl.json")).optJSONArray("metas")
        }.onFailure { Log.w(TAG, "Couldn't read the watchlist", it) }.getOrNull() ?: return null
        // Stremio catalogs page with "skip"; keep asking until a page brings nothing new.
        val all = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        fun addPage(arr: JSONArray): Int {
            var added = 0
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                if (seen.add(m.optString("id"))) {
                    all += m
                    added++
                }
            }
            return added
        }
        addPage(first)
        var pages = 1
        while (pages < MAX_PAGES && first.length() > 0) {
            val next = runCatching { JSONObject(Net.get("$catalogUrl/skip=${all.size}.json")).optJSONArray("metas") }
                .getOrNull() ?: break
            if (addPage(next) == 0) break
            pages++
        }

        val candidates = mutableListOf<WatchlistItem>()
        for (m in all.shuffled().take(MAX_CHECKED)) {
            val id = m.optString("id")
            if (!id.startsWith("tt")) continue
            val year = m.optString("releaseInfo").take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
                ?: m.optString("year").take(4).takeIf { it.length == 4 }
            val poster = m.optString("poster").takeIf { it.startsWith("http") }
            candidates += WatchlistItem(
                imdbId = id,
                name = m.optString("name", "Untitled"),
                meta = if (year != null) "Film · $year" else "Film",
                image = "https://images.metahub.space/background/medium/$id/img",
                poster = poster,
            )
        }
        val shown = Streams.keepStreamable(context, candidates, MAX_ITEMS) { "movie" to it.imdbId }
        val arr = JSONArray()
        shown.forEach {
            arr.put(JSONObject().put("id", it.imdbId).put("name", it.name).put("meta", it.meta).put("image", it.image).put("poster", it.poster ?: ""))
        }
        save(context, arr, found = true)
        return shown
    }

    /** Stremboxd's catalog is "letterboxd-watchlist"; any other add-on's movie "…watchlist" catalog with IMDb ids also works. */
    private fun findCatalog(addons: List<Addon>): Pair<Addon, String>? {
        var fallback: Pair<Addon, String>? = null
        for (addon in addons) {
            val catalogs = addon.manifest.optJSONArray("catalogs") ?: continue
            for (i in 0 until catalogs.length()) {
                val c = catalogs.optJSONObject(i) ?: continue
                val id = c.optString("id")
                if (c.optString("type") != "movie") continue
                val needsExtra = c.optJSONArray("extra")?.let { ex ->
                    (0 until ex.length()).any { ex.optJSONObject(it)?.optBoolean("isRequired") == true }
                } ?: false
                if (needsExtra) continue
                if (id == "letterboxd-watchlist") return addon to id
                if (fallback == null && id.contains("watchlist", ignoreCase = true) &&
                    (addon.name.contains("letterboxd", true) || addon.name.contains("boxd", true))
                ) fallback = addon to id
            }
        }
        return fallback
    }

    private fun save(context: Context, items: JSONArray, found: Boolean) {
        val tmp = File(context.filesDir, "watchlist.json.tmp")
        tmp.writeText(JSONObject().put("fetchedAt", System.currentTimeMillis()).put("found", found).put("items", items).toString())
        tmp.renameTo(cacheFile(context))
    }

    private fun parse(items: JSONArray): List<WatchlistItem> = (0 until items.length()).mapNotNull { i ->
        val o = items.optJSONObject(i) ?: return@mapNotNull null
        WatchlistItem(
            imdbId = o.optString("id"),
            name = o.optString("name"),
            meta = o.optString("meta"),
            image = o.optString("image"),
            poster = o.optString("poster").takeIf { it.startsWith("http") },
        )
    }

    fun invalidate(context: Context) {
        cacheFile(context).takeIf { it.exists() }?.let { f ->
            runCatching { f.writeText(JSONObject(f.readText()).put("fetchedAt", 0L).toString()) }
        }
    }
}
