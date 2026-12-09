package uk.jon.launcher

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One Letterboxd list shown as its own home row. [id] is Stremboxd's catalog id. */
data class LetterboxdList(val id: String, val name: String, val note: String?, val items: List<WatchlistItem>)

/**
 * Letterboxd lists as home rows (Jon, 9 Dec): the Letterboxd Top 250, plus every custom list (his own
 * or anyone's public list) switched on in the Stremboxd add-on at stremboxd.com/configure. Lists are
 * read from Stremboxd's catalogs in Jon's Stremio account, so adding a list there (and reinstalling the
 * add-on) adds a row here. Top 250 also works without being switched on, from Stremboxd's generic
 * public address. Films keep the list's order; ranked lists show each film's position ("#12").
 * Only films with streams, up to 30 per list; refreshed at most every 12 hours, or straight away when
 * the set of lists changes.
 */
object LetterboxdLists {
    private const val TAG = "LetterboxdLists"
    private const val STALE_MS = 12L * 60 * 60 * 1000
    private const val MAX_ITEMS = 30
    private const val MAX_CHECKED = 60
    const val TOP250 = "letterboxd-top250"
    private const val LIST_PREFIX = "letterboxd-list-"
    private val RankAtEnd = Regex("""#(\d{1,4})\s*$""")

    /** Where a list can be read from (best address first). */
    private data class Source(val id: String, val name: String, val note: String?, val urls: List<String>)

    private fun file(context: Context) = File(context.filesDir, "letterboxd-lists.json")

    fun cached(context: Context): List<LetterboxdList> = runCatching {
        parse(JSONObject(file(context).readText()).getJSONArray("lists"))
    }.getOrDefault(emptyList()).filter { it.items.isNotEmpty() }

    /** The new lists, or null if still fresh / nothing could be read. Blocking: call off the main thread. */
    fun refreshIfStale(context: Context, force: Boolean = false): List<LetterboxdList>? {
        val saved = runCatching { JSONObject(file(context).readText()) }.getOrNull()
        val addons = StremioAddons.load(context)
        if (addons.isEmpty()) return null
        val sources = sources(addons)
        val ids = sources.joinToString(",") { it.id }
        val fresh = saved != null && System.currentTimeMillis() - saved.optLong("fetchedAt") < STALE_MS
        if (!force && fresh && saved?.optString("catalogs") == ids) return null

        val previous = saved?.optJSONArray("lists")?.let { parse(it) }?.associateBy { it.id } ?: emptyMap()
        val lists = sources.map { source ->
            val items = runCatching { read(context, source) }
                .onFailure { Log.i(TAG, "Couldn't read ${source.id}: ${it.message}") }
                .getOrNull()
            // A list that can't be read right now keeps what it showed last time.
            LetterboxdList(source.id, source.name, source.note, items ?: previous[source.id]?.items ?: emptyList())
        }
        save(context, ids, lists)
        return lists.filter { it.items.isNotEmpty() }
    }

    private fun read(context: Context, source: Source): List<WatchlistItem>? {
        var metas: JSONArray? = null
        for (url in source.urls) {
            val found = runCatching { JSONObject(Net.get(url)).optJSONArray("metas") }
                .onFailure { Log.i(TAG, "No list at $url: ${it.message}") }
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
                ?: m.optString("year").take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
            // Stremboxd puts a ranked list's position at the end of the description ("…\n\n#42").
            // Top 250 is always in rank order, so its position in the list is the rank.
            val rank = RankAtEnd.find(m.optString("description"))?.groupValues?.get(1)?.toIntOrNull()
                ?: if (source.id == TOP250) i + 1 else null
            val meta = listOfNotNull(rank?.let { "#$it" }, year).joinToString(" · ").ifEmpty { "Film" }
            candidates += WatchlistItem(
                imdbId = id,
                name = m.optString("name", "Untitled"),
                meta = meta,
                image = "https://images.metahub.space/background/medium/$id/img",
                poster = m.optString("poster").takeIf { it.startsWith("http") },
            )
        }
        return Streams.keepStreamable(context, candidates, MAX_ITEMS) { "movie" to it.imdbId }
    }

    /** Top 250 first, then the custom lists in the order Stremboxd has them. */
    private fun sources(addons: List<Addon>): List<Source> {
        val top250Urls = mutableListOf<String>()
        val lists = mutableListOf<Source>()
        for (addon in addons) {
            val catalogs = addon.manifest.optJSONArray("catalogs") ?: JSONArray()
            val ids = (0 until catalogs.length()).mapNotNull { catalogs.optJSONObject(it)?.optString("id") }
            val isStremboxd = ids.any { it.startsWith("letterboxd-") } &&
                (addon.name.contains("boxd", ignoreCase = true) || addon.base.contains("stremboxd", ignoreCase = true))
            if (!isStremboxd) continue
            for (i in 0 until catalogs.length()) {
                val c = catalogs.optJSONObject(i) ?: continue
                val id = c.optString("id")
                if (c.optString("type") != "movie" || !id.startsWith(LIST_PREFIX)) continue
                if (lists.any { it.id == id }) continue
                val name = c.optString("name").ifBlank { "Letterboxd list" }
                lists += Source(id, name, "Letterboxd list", listOf("${addon.base}/catalog/movie/$id.json"))
            }
            if (TOP250 in ids) top250Urls += "${addon.base}/catalog/movie/$TOP250.json"
            val uri = Uri.parse(addon.base)
            if (uri.scheme != null && uri.authority != null) top250Urls += "${uri.scheme}://${uri.authority}/catalog/movie/$TOP250.json"
        }
        val top = if (top250Urls.isEmpty()) emptyList()
            else listOf(Source(TOP250, "Top 250 on Letterboxd", null, top250Urls.distinct()))
        return top + lists
    }

    private fun parse(arr: JSONArray): List<LetterboxdList> = (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val items = o.optJSONArray("items") ?: JSONArray()
        LetterboxdList(
            id = o.optString("id"),
            name = o.optString("name"),
            note = o.optString("note").takeIf { it.isNotBlank() },
            items = (0 until items.length()).mapNotNull { j ->
                val it = items.optJSONObject(j) ?: return@mapNotNull null
                WatchlistItem(it.optString("id"), it.optString("name"), it.optString("meta"), it.optString("image"),
                    it.optString("poster").takeIf { p -> p.startsWith("http") })
            },
        )
    }

    private fun save(context: Context, catalogs: String, lists: List<LetterboxdList>) {
        val arr = JSONArray()
        lists.forEach { list ->
            val items = JSONArray()
            list.items.forEach {
                items.put(JSONObject().put("id", it.imdbId).put("name", it.name).put("meta", it.meta).put("image", it.image).put("poster", it.poster ?: ""))
            }
            arr.put(JSONObject().put("id", list.id).put("name", list.name).put("note", list.note ?: "").put("items", items))
        }
        val tmp = File(context.filesDir, "letterboxd-lists.json.tmp")
        tmp.writeText(JSONObject().put("fetchedAt", System.currentTimeMillis()).put("catalogs", catalogs).put("lists", arr).toString())
        tmp.renameTo(file(context))
    }

    fun invalidate(context: Context) {
        file(context).delete()
    }
}
