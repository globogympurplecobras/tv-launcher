package uk.jon.launcher

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * "Popular on Letterboxd": Letterboxd's popular films this week, from the Stremboxd add-on already
 * installed in Stremio (public catalog, no Letterboxd login). Uses the add-on's own catalog if it's
 * switched on there, otherwise Stremboxd's generic public address on the same server. Only films with
 * streams, up to 30; refreshed at most every 12 hours.
 */
object LetterboxdPopular {
    private const val TAG = "LetterboxdPopular"
    private const val STALE_MS = 12L * 60 * 60 * 1000
    private const val MAX_ITEMS = 30
    private const val MAX_CHECKED = 60
    private const val CATALOG = "letterboxd-popular"

    private fun file(context: Context) = File(context.filesDir, "letterboxd-popular.json")

    fun cached(context: Context): List<WatchlistItem> = runCatching {
        val arr = JSONObject(file(context).readText()).getJSONArray("items")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            WatchlistItem(o.optString("id"), o.optString("name"), o.optString("meta"), o.optString("image"),
                o.optString("poster").takeIf { it.startsWith("http") })
        }
    }.getOrDefault(emptyList())

    /** The new list, or null if still fresh / nothing could be read. Blocking. */
    fun refreshIfStale(context: Context): List<WatchlistItem>? {
        val saved = runCatching { JSONObject(file(context).readText()) }.getOrNull()
        if (saved != null && System.currentTimeMillis() - saved.optLong("fetchedAt") < STALE_MS) return null
        val addons = StremioAddons.load(context)
        if (addons.isEmpty()) return null

        val urls = candidateUrls(addons)
        if (urls.isEmpty()) {
            save(context, JSONArray())
            return emptyList()
        }
        var metas: JSONArray? = null
        for (url in urls) {
            val found = runCatching { JSONObject(Net.get(url)).optJSONArray("metas") }
                .onFailure { Log.i(TAG, "No popular list at $url: ${it.message}") }
                .getOrNull()
            if (found != null && found.length() > 0) {
                metas = found
                break
            }
        }
        val list = metas ?: return null

        val candidates = mutableListOf<WatchlistItem>()
        for (i in 0 until minOf(list.length(), MAX_CHECKED)) {
            val m = list.optJSONObject(i) ?: continue
            val id = m.optString("id")
            if (!id.startsWith("tt")) continue
            val year = m.optString("releaseInfo").take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
                ?: m.optString("year").take(4).takeIf { it.length == 4 }
            candidates += WatchlistItem(
                imdbId = id,
                name = m.optString("name", "Untitled"),
                meta = if (year != null) "Film · $year" else "Film",
                image = "https://images.metahub.space/background/medium/$id/img",
                poster = m.optString("poster").takeIf { it.startsWith("http") },
            )
        }
        val shown = Streams.keepStreamable(context, candidates, MAX_ITEMS) { "movie" to it.imdbId }
        val arr = JSONArray()
        shown.forEach {
            arr.put(JSONObject().put("id", it.imdbId).put("name", it.name).put("meta", it.meta).put("image", it.image).put("poster", it.poster ?: ""))
        }
        save(context, arr)
        return shown
    }

    /** Where to ask, best first: the add-on's own catalog, then the same server's generic public one. */
    private fun candidateUrls(addons: List<Addon>): List<String> {
        val urls = mutableListOf<String>()
        for (addon in addons) {
            val catalogs = addon.manifest.optJSONArray("catalogs") ?: JSONArray()
            val ids = (0 until catalogs.length()).mapNotNull { catalogs.optJSONObject(it)?.optString("id") }
            val isStremboxd = ids.any { it.startsWith("letterboxd-") } &&
                (addon.name.contains("boxd", ignoreCase = true) || addon.base.contains("stremboxd", ignoreCase = true))
            if (CATALOG in ids) urls += "${addon.base}/catalog/movie/$CATALOG.json"
            if (isStremboxd) {
                urls += "${addon.base}/catalog/movie/$CATALOG.json"
                val uri = Uri.parse(addon.base)
                if (uri.scheme != null && uri.authority != null) urls += "${uri.scheme}://${uri.authority}/catalog/movie/$CATALOG.json"
            }
        }
        return urls.distinct()
    }

    private fun save(context: Context, items: JSONArray) {
        val tmp = File(context.filesDir, "letterboxd-popular.json.tmp")
        tmp.writeText(JSONObject().put("fetchedAt", System.currentTimeMillis()).put("items", items).toString())
        tmp.renameTo(file(context))
    }

    fun invalidate(context: Context) {
        file(context).delete()
    }
}
