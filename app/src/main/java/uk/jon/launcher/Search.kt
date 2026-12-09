package uk.jon.launcher

import android.content.Context
import android.net.Uri
import android.util.LruCache
import org.json.JSONObject

/**
 * Search (0.1.17): TMDB /search/multi for films and series, best matches first. Results open the
 * details page. Answers are kept in memory for the session, so going back and forth is instant.
 * Blocking: call off the main thread.
 */
object Search {
    private const val MAX_RESULTS = 30
    private val recent = LruCache<String, List<TrendingItem>>(30)

    /** Results already in memory for [query], else null. */
    fun peek(query: String): List<TrendingItem>? = recent.get(norm(query))

    /** Films and series matching [query] (people are left out). Null if there's no TMDB key or the search failed. */
    fun run(context: Context, query: String): List<TrendingItem>? {
        val q = norm(query)
        if (q.length < 2) return emptyList()
        recent.get(q)?.let { return it }
        val key = Prefs.tmdbKey(context) ?: return null
        val items = mutableListOf<TrendingItem>()
        for (page in 1..2) {
            val url = "https://api.themoviedb.org/3/search/multi?api_key=$key&language=en-GB&region=GB" +
                "&include_adult=false&page=$page&query=${Uri.encode(q)}"
            val o = runCatching { JSONObject(Net.get(url)) }.getOrNull() ?: if (page == 1) return null else break
            val arr = o.optJSONArray("results") ?: break
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                parse(r)?.let { items += it }
            }
            if (page >= o.optInt("total_pages", 1) || items.size >= MAX_RESULTS) break
        }
        // TMDB's order is good for exact titles; obscure entries with no votes and no artwork go last.
        val result = items.distinctBy { "${it.mediaType}:${it.tmdbId}" }
            .sortedBy { if (it.image == null) 1 else 0 }
            .take(MAX_RESULTS)
        recent.put(q, result)
        return result
    }

    private fun parse(r: JSONObject): TrendingItem? {
        val type = r.optString("media_type")
        if (type != "movie" && type != "tv") return null
        val id = r.optInt("id").takeIf { it > 0 } ?: return null
        val title = clean(r.optString(if (type == "movie") "title" else "name")) ?: return null
        val year = clean(r.optString(if (type == "movie") "release_date" else "first_air_date"))?.take(4)
        val meta = listOfNotNull(if (type == "movie") "Film" else "Series", year).joinToString(" · ")
        val image = clean(r.optString("backdrop_path"))?.let { "https://image.tmdb.org/t/p/w300$it" }
            ?: clean(r.optString("poster_path"))?.let { "https://image.tmdb.org/t/p/w342$it" }
        // Hide unreleased placeholders and empty entries nobody has rated or pictured.
        if (image == null && r.optInt("vote_count") == 0) return null
        return TrendingItem(id, type, title, meta, image)
    }

    private fun norm(q: String) = q.trim().replace(Regex("\\s+"), " ").lowercase()

    private fun clean(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
}

fun searchKey(item: TrendingItem) = "search:${item.mediaType}:${item.tmdbId}"

/** returnTo value meaning "focus the Search tile on the app shelf" (after closing Search). */
const val SEARCH_KEY = "dock:search"
