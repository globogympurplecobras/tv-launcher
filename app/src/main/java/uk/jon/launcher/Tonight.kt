package uk.jon.launcher

import android.content.Context
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Tonight's shortlist for the tiles and pages under [LauncherApp]; null where there isn't one (previews). */
val LocalShortlist = staticCompositionLocalOf<Shortlist?> { null }

/**
 * Up to five titles picked for tonight, by holding OK on a tile or from a details page. Saved on the device,
 * and emptied once it's 18 hours old, so last night's list isn't still there today.
 */
class Shortlist(private val context: Context) {
    // Has to come before picks: load() fills it in.
    private var savedAt = 0L

    var picks by mutableStateOf(load())
        private set

    /** What each title's screens show, by [DetailRequest.key]. Filled in as it arrives. */
    val info = mutableStateMapOf<String, TonightInfo>()

    /** How far across each title's picture its people are (0 to 1), by the same key. See [PictureFocus]. */
    val focal = mutableStateMapOf<String, Float>()

    /** A short message for the bottom of the screen ("Added to Tonight…"), and a count that goes up with each one. */
    var notice by mutableStateOf<String?>(null)
        private set
    var noticeTick by mutableIntStateOf(0)
        private set

    /** Opens the Tonight screen (set by [LauncherApp]). */
    var open: () -> Unit = {}

    private fun find(req: DetailRequest): Int {
        val imdb = req.imdbId ?: Details.peek(req)?.imdbId
        return picks.indexOfFirst { it.key == req.key || sameTitle(it.mediaType, it.tmdbId, it.imdbId, it.title, req.mediaType, req.tmdbId, imdb, req.title) }
    }

    /** Its place in the shortlist from 1, or null when it isn't picked. */
    fun numberOf(req: DetailRequest): Int? = find(req).takeIf { it >= 0 }?.plus(1)

    fun toggle(req: DetailRequest) {
        val at = find(req)
        when {
            at >= 0 -> {
                picks = picks.filterIndexed { i, _ -> i != at }
                say("Removed from Tonight")
            }
            picks.size >= MAX_PICKS -> {
                say("Tonight is full. Hold OK on a picked title to remove it.")
                return
            }
            else -> {
                picks = picks + req.copy(imdbId = req.imdbId ?: Details.peek(req)?.imdbId)
                say("Added to Tonight: ${picks.size} of $MAX_PICKS")
            }
        }
        save()
    }

    /** Goes up when a list arrives from Multi-Story, so the Tonight screen starts again with it. */
    var arrivals by mutableIntStateOf(0)
        private set

    /** Takes a list sent from Multi-Story, in place of whatever was here. */
    fun receive(sent: SentList) {
        Prefs.setTvSentAt(context, sent.sentAt)
        picks = sent.picks.distinctBy { it.key }.take(MAX_PICKS)
        arrivals++
        say("From Multi-Story: ${if (picks.size == 1) "1 title" else "${picks.size} titles"} for tonight")
        save()
    }

    fun clear() {
        picks = emptyList()
        save()
    }

    fun loaded(req: DetailRequest, found: TonightInfo) {
        info[req.key] = found
        // Now both ids are known, the same title is recognised in every row.
        picks = picks.map { if (it.key == req.key) it.copy(tmdbId = found.details.tmdbId, imdbId = found.details.imdbId ?: it.imdbId) else it }
        save(touch = false)
    }

    fun noticeDone() {
        notice = null
    }

    private fun say(text: String) {
        notice = text
        noticeTick++
    }

    private fun save(touch: Boolean = true) {
        if (touch || savedAt == 0L) savedAt = System.currentTimeMillis()
        val list = JSONArray()
        picks.forEach {
            list.put(
                JSONObject().put("type", it.mediaType).put("tmdb", it.tmdbId ?: 0).put("imdb", it.imdbId ?: "").put("title", it.title)
                    .put("image", it.image ?: "").put("eyebrow", it.eyebrow).put("key", it.key)
            )
        }
        Prefs.setTonight(context, JSONObject().put("at", savedAt).put("picks", list).toString())
    }

    private fun load(): List<DetailRequest> = runCatching {
        val o = JSONObject(Prefs.tonight(context) ?: return emptyList())
        val at = o.optLong("at")
        if (System.currentTimeMillis() - at > KEEP_MS) return emptyList()
        savedAt = at
        val list = o.getJSONArray("picks")
        (0 until list.length()).map { list.getJSONObject(it) }.map {
            DetailRequest(
                it.getString("type"), it.optInt("tmdb").takeIf { id -> id > 0 }, it.optString("imdb").ifBlank { null }, it.getString("title"),
                it.optString("image").ifBlank { null }, it.optString("eyebrow"), it.getString("key"),
            )
        }.take(MAX_PICKS)
    }.getOrDefault(emptyList())

    /** Empties a list left from yesterday (the launcher can stay running for days). */
    fun dropIfOld() {
        if (picks.isNotEmpty() && System.currentTimeMillis() - savedAt > KEEP_MS) clear()
    }

    private companion object {
        const val KEEP_MS = 18L * 60 * 60 * 1000
    }
}

/** Everything the Tonight screens show about a title: the details page's facts, and the extras below. */
data class TonightInfo(
    val details: TitleDetails,
    val styles: List<String>,          // finer genres: "Whodunnit", "Satire"
    val stills: List<String>,
    val letterboxd: LetterboxdScore?,  // films only
    val friends: List<FriendRating>,
)

/**
 * The extras for Tonight: stills and finer genres (TMDB), and the Letterboxd average and friends' ratings, from
 * the Stremboxd add-on in Jon's Stremio account when it offers them. Stremboxd's address and its answers are
 * private (they include links that act on his account), so only the scores are ever saved or logged.
 * Blocking: call off the main thread.
 */
object TonightData {
    private const val TAG = "Tonight"
    private const val EXTRAS_MS = 3L * 24 * 60 * 60 * 1000
    private const val SCORE_MS = 24L * 60 * 60 * 1000
    private const val FRIENDS_MS = 60L * 60 * 1000
    private const val MAX_STILLS = 8

    private val recent = LruCache<String, TonightInfo>(20)
    private var friends: Map<String, List<FriendRating>> = emptyMap()
    private var friendsAt = 0L

    fun load(context: Context, req: DetailRequest): TonightInfo? {
        recent.get(req.key)?.let { return it }
        val details = Details.load(context, req) ?: return null
        val extras = extras(context, req.mediaType, details.tmdbId)
        val genres = extras?.optJSONArray("genres").objects().map { it.optString("name") }
        val words = extras?.optJSONObject("keywords")
        val keywords = (words?.optJSONArray("keywords") ?: words?.optJSONArray("results")).objects().map { it.optString("name") }
        val stills = extras?.optJSONObject("images")?.optJSONArray("backdrops").objects()
            .filter { it.isNull("iso_639_1") }   // no writing on them
            .map { "https://image.tmdb.org/t/p/w1280${it.optString("file_path")}" }
            .filter { it != details.backdrop }
            .take(MAX_STILLS)
        val imdb = details.imdbId?.takeIf { req.mediaType == "movie" }
        val addon = imdb?.let { stremboxd(context) }
        val info = TonightInfo(
            details = details,
            styles = stylesFrom(keywords, genres),
            stills = stills,
            letterboxd = if (addon != null && imdb != null) letterboxd(context, addon, imdb) else null,
            friends = if (addon != null && imdb != null) friendsWho(addon)[imdb].orEmpty() else emptyList(),
        )
        // Keep it only when everything answered, so a passing problem isn't remembered.
        if (extras != null && (addon == null || info.letterboxd != null)) recent.put(req.key, info)
        return info
    }

    private fun extras(context: Context, type: String, id: Int): JSONObject? {
        val key = Prefs.tmdbKey(context) ?: return null
        val file = File(dir(context), "tonight-$type-$id.json")
        val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
        if (saved != null && System.currentTimeMillis() - file.lastModified() < EXTRAS_MS) return saved
        return runCatching {
            JSONObject(
                Net.get(
                    "https://api.themoviedb.org/3/$type/$id?api_key=$key&language=en-GB" +
                        "&append_to_response=keywords,images&include_image_language=en,null"
                )
            )
        }.onSuccess { save(file, it) }
            .onFailure { Log.i(TAG, "TMDB extras failed for $type/$id: ${it.javaClass.simpleName}") }
            .getOrNull() ?: saved
    }

    /** The Stremboxd add-on; if there are two, the one that gives scores. */
    private fun stremboxd(context: Context): Addon? {
        val all = StremioAddons.load(context).filter { a ->
            a.catalogIds().any { it.startsWith("letterboxd-") } && (a.name.contains("boxd", true) || a.base.contains("stremboxd", true))
        }
        return all.firstOrNull { it.offers("stream", "movie") } ?: all.firstOrNull()
    }

    private fun letterboxd(context: Context, addon: Addon, imdb: String): LetterboxdScore? {
        val file = File(dir(context), "letterboxd-$imdb.json")
        val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
            ?.let { LetterboxdScore(it.getString("average"), it.optString("count").ifBlank { null }) }
        if (saved != null && System.currentTimeMillis() - file.lastModified() < SCORE_MS) return saved
        if (!addon.offers("stream", "movie")) return saved
        return runCatching {
            JSONObject(Net.get("${addon.base}/stream/movie/$imdb.json")).optJSONArray("streams").objects()
                .filter { it.optString("name") == "Letterboxd" }
                .firstNotNullOfOrNull { parseLetterboxdLine(it.optString("description")) }
        }.onFailure { Log.i(TAG, "Letterboxd score failed for $imdb: ${it.javaClass.simpleName}") }
            .getOrNull()
            ?.also { save(file, JSONObject().put("average", it.average).put("count", it.count ?: "")) } ?: saved
    }

    /** Ratings in Stremboxd's "Friends Activity" list, by IMDb id. It only goes back a little way. */
    @Synchronized
    private fun friendsWho(addon: Addon): Map<String, List<FriendRating>> {
        if (System.currentTimeMillis() - friendsAt < FRIENDS_MS || FRIENDS !in addon.catalogIds()) return friends
        runCatching {
            JSONObject(Net.get("${addon.base}/catalog/movie/$FRIENDS.json")).optJSONArray("metas").objects()
                .mapNotNull { m -> parseFriendLine(m.optString("description"))?.let { m.optString("id") to it } }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, list) -> list.distinctBy { it.name } }
        }.onSuccess {
            friends = it
            friendsAt = System.currentTimeMillis()
        }.onFailure { Log.i(TAG, "Friends' ratings failed: ${it.javaClass.simpleName}") }
        return friends
    }

    private const val FRIENDS = "letterboxd-friends"

    private fun Addon.catalogIds(): List<String> = manifest.optJSONArray("catalogs").objects().map { it.optString("id") }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun dir(context: Context) = File(context.cacheDir, "details").apply { mkdirs() }

    private fun save(file: File, o: JSONObject) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }
}
