package uk.jon.launcher

import android.content.Context
import android.util.Log
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What was selected on the home screen. Trending tiles know the TMDB id; watchlist tiles know the IMDb id. */
data class DetailRequest(
    val mediaType: String,      // "movie" or "tv"
    val tmdbId: Int?,
    val imdbId: String?,
    val title: String,
    val image: String?,         // the tile's artwork, shown until the full backdrop arrives
    val eyebrow: String,        // "From your watchlist" / "Trending this week"
    val key: String,            // identifies the tile, so focus goes back to it on Back
)

fun watchlistRequest(item: WatchlistItem) =
    DetailRequest("movie", null, item.imdbId, item.name, item.image, "From your watchlist", watchlistKey(item))

fun trendingRequest(item: TrendingItem) =
    DetailRequest(item.mediaType, item.tmdbId, null, item.title, item.image, "Trending this week", trendingKey(item))

fun becauseRequest(item: TrendingItem, row: BecauseRow) =
    DetailRequest(item.mediaType, item.tmdbId, null, item.title, item.image, row.title, becauseKey(item))

fun searchRequest(item: TrendingItem) =
    DetailRequest(item.mediaType, item.tmdbId, null, item.title, item.image, "Search", searchKey(item))

fun popularRequest(item: WatchlistItem) =
    DetailRequest("movie", null, item.imdbId, item.name, item.image, "Popular on Letterboxd", popularKey(item))

fun listRequest(list: LetterboxdList, item: WatchlistItem) =
    DetailRequest("movie", null, item.imdbId, item.name, item.image, list.name, listKey(list, item))

data class CastMember(val name: String, val role: String, val photo: String?)

data class TitleDetails(
    val tmdbId: Int,
    val title: String,
    val meta: String,                 // "2025 · 2h 14m · 15 · Drama · Thriller"
    val overview: String,
    val creditLabel: String,          // "Director" / "Created by"
    val creditNames: String,
    val cast: List<CastMember>,
    val backdrop: String?,
    val imdbId: String?,
    val trailerKey: String?,          // YouTube video id
    val rottenTomatoes: String?,      // "94%"
    val imdbRating: String?,          // "7.8"
    val ratingsVia: String?,          // "MDBList" / "OMDb" / "MDBList + OMDb", for the credit line
)

/**
 * Full details for the details page: TMDB (synopsis, cast, director, certificate, trailer) and the
 * Rotten Tomatoes critics score + IMDb rating from MDBList (0.1.17; free key, ~1,000 requests a day),
 * with OMDb filling anything MDBList doesn't have. Answers are saved on the device (TMDB 3 days,
 * MDBList and OMDb 7 days) so reopening a title is instant and works offline. Blocking: call off the main thread.
 */
object Details {
    private const val TAG = "Details"
    private const val TMDB_MS = 3L * 24 * 60 * 60 * 1000
    private const val OMDB_MS = 7L * 24 * 60 * 60 * 1000
    private const val MAX_CAST = 5

    private fun dir(context: Context) = File(context.cacheDir, "details").apply { mkdirs() }

    // Details already worked out this session, so a title highlighted a moment ago opens instantly.
    private val recent = LruCache<String, TitleDetails>(40)

    /** Details already in memory (no waiting), else null. */
    fun peek(req: DetailRequest): TitleDetails? = recent.get(req.key)

    /** Forgets the in-memory copies (used when a new API key arrives). */
    fun clearMemory() = recent.evictAll()

    fun load(context: Context, req: DetailRequest): TitleDetails? {
        recent.get(req.key)?.let { return it }
        return build(context, req)?.also { recent.put(req.key, it) }
    }

    /**
     * Gets a title ready before it's opened: details plus the full-size backdrop in memory.
     * Called shortly after a tile is highlighted. Blocking: call off the main thread.
     */
    suspend fun prefetch(context: Context, req: DetailRequest) {
        val d = runCatching { load(context, req) }.getOrNull() ?: return
        d.backdrop?.let { Images.load(context, it, 1280, 720) }
    }

    private fun build(context: Context, req: DetailRequest): TitleDetails? {
        val key = Prefs.tmdbKey(context) ?: return null
        val tmdbId = req.tmdbId ?: req.imdbId?.let { findTmdbId(context, key, it, req.mediaType) } ?: return null
        val tmdb = tmdbDetails(context, key, req.mediaType, tmdbId) ?: return null
        val isMovie = req.mediaType == "movie"

        val imdb = (if (isMovie) tmdb.optString("imdb_id") else tmdb.optJSONObject("external_ids")?.optString("imdb_id"))
            ?.takeIf { it.startsWith("tt") } ?: req.imdbId
        // MDBList first (it still has Rotten Tomatoes); OMDb only if something is missing.
        val mdb = imdb?.let { mdblistRatings(context, it, isMovie) }
        val omdb = if (imdb != null && (mdb?.first == null || mdb?.second == null)) omdbDetails(context, imdb) else null

        val title = clean(tmdb.optString(if (isMovie) "title" else "name")) ?: req.title
        val meta = mutableListOf<String>()
        if (isMovie) {
            clean(tmdb.optString("release_date"))?.take(4)?.let { meta += it }
            tmdb.optInt("runtime").takeIf { it > 0 }?.let { meta += runtime(it) }
            movieCertificate(tmdb)?.let { meta += it }
        } else {
            val start = clean(tmdb.optString("first_air_date"))?.take(4)
            val end = clean(tmdb.optString("last_air_date"))?.take(4)
            val running = tmdb.optBoolean("in_production") || tmdb.optString("status") == "Returning Series"
            if (start != null) meta += when {
                running -> "$start–"
                end != null && end != start -> "$start–$end"
                else -> start
            }
            tmdb.optInt("number_of_seasons").takeIf { it > 0 }?.let { meta += if (it == 1) "1 season" else "$it seasons" }
            tvCertificate(tmdb)?.let { meta += it }
        }
        tmdb.optJSONArray("genres")?.let { g -> (0 until minOf(g.length(), 3)).mapNotNull { clean(g.optJSONObject(it)?.optString("name")) } }
            ?.let { meta += it }

        val credits = tmdb.optJSONObject("credits")
        val people = if (isMovie) {
            val crew = credits?.optJSONArray("crew") ?: JSONArray()
            (0 until crew.length()).mapNotNull { crew.optJSONObject(it) }
                .filter { it.optString("job") == "Director" }
                .mapNotNull { clean(it.optString("name")) }.distinct()
        } else {
            val by = tmdb.optJSONArray("created_by") ?: JSONArray()
            (0 until by.length()).mapNotNull { clean(by.optJSONObject(it)?.optString("name")) }
        }
        val castArr = credits?.optJSONArray("cast") ?: JSONArray()
        val cast = (0 until minOf(castArr.length(), MAX_CAST)).mapNotNull { i ->
            val c = castArr.optJSONObject(i) ?: return@mapNotNull null
            val name = clean(c.optString("name")) ?: return@mapNotNull null
            CastMember(name, clean(c.optString("character")) ?: "", clean(c.optString("profile_path"))?.let { "https://image.tmdb.org/t/p/w185$it" })
        }

        val omdbRt = omdb?.optJSONArray("Ratings")?.let { r ->
            (0 until r.length()).mapNotNull { r.optJSONObject(it) }
                .firstOrNull { it.optString("Source") == "Rotten Tomatoes" }?.optString("Value")
        }?.let { clean(it) }
        val omdbImdb = omdb?.optString("imdbRating")?.let { clean(it) }
        val rt = mdb?.first ?: omdbRt
        val imdbRating = mdb?.second ?: omdbImdb
        val fromMdb = (mdb?.first != null && rt != null) || (mdb?.second != null && imdbRating != null)
        val fromOmdb = (mdb?.first == null && omdbRt != null) || (mdb?.second == null && omdbImdb != null)
        val via = when {
            fromMdb && fromOmdb -> "MDBList + OMDb"
            fromMdb -> "MDBList"
            fromOmdb -> "OMDb"
            else -> null
        }

        return TitleDetails(
            tmdbId = tmdbId,
            title = title,
            meta = meta.joinToString("  ·  "),
            overview = clean(tmdb.optString("overview")) ?: "",
            creditLabel = if (isMovie) (if (people.size > 1) "Directors" else "Director") else "Created by",
            creditNames = people.take(3).joinToString(", "),
            cast = cast,
            backdrop = clean(tmdb.optString("backdrop_path"))?.let { "https://image.tmdb.org/t/p/w1280$it" },
            imdbId = imdb,
            trailerKey = trailer(tmdb),
            rottenTomatoes = rt,
            imdbRating = imdbRating,
            ratingsVia = via,
        )
    }

    private fun tmdbDetails(context: Context, key: String, type: String, id: Int): JSONObject? {
        val file = File(dir(context), "tmdb-$type-$id.json")
        fresh(file, TMDB_MS)?.let { return it }
        val extra = if (type == "movie") "credits,videos,release_dates" else "credits,videos,content_ratings,external_ids"
        val url = "https://api.themoviedb.org/3/$type/$id?api_key=$key&language=en-GB" +
            "&append_to_response=$extra&include_video_language=en,null"
        return runCatching { JSONObject(Net.get(url)) }
            .onSuccess { save(file, it) }
            .onFailure { Log.i(TAG, "TMDB details failed for $type/$id: ${it.message}") }
            .getOrNull() ?: stale(file)
    }

    private fun findTmdbId(context: Context, key: String, imdb: String, type: String): Int? {
        val file = File(dir(context), "find-$imdb.json")
        val o = fresh(file, 30L * TMDB_MS) ?: runCatching {
            JSONObject(Net.get("https://api.themoviedb.org/3/find/$imdb?api_key=$key&external_source=imdb_id")).also { save(file, it) }
        }.getOrNull() ?: stale(file) ?: return null
        val arr = o.optJSONArray(if (type == "movie") "movie_results" else "tv_results") ?: return null
        return arr.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }
    }

    private fun omdbDetails(context: Context, imdb: String): JSONObject? {
        val key = Prefs.omdbKey(context) ?: return null
        val file = File(dir(context), "omdb-$imdb.json")
        fresh(file, OMDB_MS)?.let { return it }
        return runCatching {
            val o = JSONObject(Net.get("https://www.omdbapi.com/?i=$imdb&apikey=$key"))
            if (o.optString("Response") == "True") o.also { save(file, it) } else {
                Log.i(TAG, "OMDb: ${o.optString("Error")}"); null
            }
        }.onFailure { Log.i(TAG, "OMDb failed for $imdb: ${it.message}") }.getOrNull() ?: stale(file)
    }

    /**
     * (Rotten Tomatoes critics "94%", IMDb "7.8") from MDBList, either may be null; null if there's no
     * key or no answer. New API first (api.mdblist.com/imdb/{movie|show}/{id}), then the older one.
     */
    private fun mdblistRatings(context: Context, imdb: String, isMovie: Boolean): Pair<String?, String?>? {
        val key = Prefs.mdblistKey(context) ?: return null
        val file = File(dir(context), "mdb-$imdb.json")
        val o = fresh(file, OMDB_MS) ?: run {
            val urls = listOf(
                "https://api.mdblist.com/imdb/${if (isMovie) "movie" else "show"}/$imdb?apikey=$key",
                "https://mdblist.com/api/?apikey=$key&i=$imdb",
            )
            urls.firstNotNullOfOrNull { url ->
                runCatching { JSONObject(Net.get(url)) }
                    .onFailure { Log.i(TAG, "MDBList failed for $imdb: ${it.message}") }
                    .getOrNull()
                    ?.takeIf { it.has("ratings") }
            }?.also { save(file, it) }
        } ?: stale(file) ?: return null
        val ratings = o.optJSONArray("ratings") ?: return null
        fun value(source: String): Double? = (0 until ratings.length()).mapNotNull { ratings.optJSONObject(it) }
            .firstOrNull { it.optString("source") == source }
            ?.let { r -> if (r.isNull("value")) null else r.optDouble("value").takeIf { !it.isNaN() && it > 0 } }
        val rt = value("tomatoes")?.let { "${it.toInt()}%" }
        val imdbRating = value("imdb")?.let { "%.1f".format(java.util.Locale.UK, it) }
        return rt to imdbRating
    }

    /** The official YouTube trailer if there is one (English first), else any trailer, else a teaser. */
    private fun trailer(tmdb: JSONObject): String? {
        val v = tmdb.optJSONObject("videos")?.optJSONArray("results") ?: return null
        val vids = (0 until v.length()).mapNotNull { v.optJSONObject(it) }.filter { it.optString("site") == "YouTube" && clean(it.optString("key")) != null }
        fun score(o: JSONObject): Int =
            (if (o.optString("type") == "Trailer") 4 else if (o.optString("type") == "Teaser") 2 else 0) +
                (if (o.optBoolean("official")) 2 else 0) +
                (if (o.optString("iso_639_1") == "en") 1 else 0)
        return vids.filter { score(it) >= 2 }.maxByOrNull { score(it) }?.optString("key")
    }

    private fun movieCertificate(tmdb: JSONObject): String? {
        val results = tmdb.optJSONObject("release_dates")?.optJSONArray("results") ?: return null
        val gb = (0 until results.length()).mapNotNull { results.optJSONObject(it) }.firstOrNull { it.optString("iso_3166_1") == "GB" } ?: return null
        val dates = gb.optJSONArray("release_dates") ?: return null
        return (0 until dates.length()).mapNotNull { dates.optJSONObject(it) }
            .sortedBy { if (it.optInt("type") == 3) 0 else 1 }
            .firstNotNullOfOrNull { clean(it.optString("certification")) }
    }

    private fun tvCertificate(tmdb: JSONObject): String? {
        val results = tmdb.optJSONObject("content_ratings")?.optJSONArray("results") ?: return null
        return (0 until results.length()).mapNotNull { results.optJSONObject(it) }
            .firstOrNull { it.optString("iso_3166_1") == "GB" }?.optString("rating")?.let { clean(it) }
    }

    private fun runtime(min: Int): String = if (min >= 60) "${min / 60}h ${"%02d".format(min % 60)}m" else "${min}m"

    private fun fresh(file: File, maxAge: Long): JSONObject? =
        if (file.exists() && System.currentTimeMillis() - file.lastModified() < maxAge) stale(file) else null

    private fun stale(file: File): JSONObject? = runCatching { JSONObject(file.readText()) }.getOrNull()

    private fun save(file: File, o: JSONObject) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }

    /** optString gives "null" for JSON nulls, OMDb uses "N/A": treat those and blanks as missing. */
    private fun clean(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() && it != "null" && it != "N/A" }
}
