package uk.jon.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** One film or episode you're part-way through in Stremio. */
data class ContinueItem(
    val id: String,          // IMDb id, e.g. tt0903747
    val type: String,        // "movie" or "series"
    val name: String,
    val videoId: String,     // e.g. tt0903747:2:4 for an episode, the IMDb id for a film
    val meta: String,        // e.g. "S2 · E4 · 18 min left"
    val progress: Float,     // 0..1
    val image: String?,
    val fallbackImage: String?,
)

/**
 * Reads your Stremio library (with the auth key sent from the Mac by set-keys.sh) and picks out
 * what you're part-way through, most recent first. The library is saved on the device so the row
 * still shows offline. Your Stremio password is never stored anywhere.
 */
object Stremio {
    const val PACKAGE = "com.stremio.one"
    private const val MAX_ITEMS = 30

    private fun cacheFile(context: Context) = File(context.filesDir, "stremio-library.json")

    fun cached(context: Context): List<ContinueItem> =
        runCatching { parse(JSONArray(cacheFile(context).readText())) }.getOrDefault(emptyList())

    /** Fetches the latest library. Returns null when Stremio isn't linked yet. */
    fun refresh(context: Context): List<ContinueItem>? {
        val authKey = Prefs.stremioKey(context) ?: return null
        val request = JSONObject()
            .put("authKey", authKey)
            .put("collection", "libraryItem")
            .put("ids", JSONArray())
            .put("all", true)
        val response = JSONObject(Net.postJson("https://api.strem.io/api/datastoreGet", request.toString()))
        response.optJSONObject("error")?.let { throw IOException("Stremio: ${it.optString("message", "error")}") }
        val items = response.getJSONArray("result")
        val tmp = File(context.filesDir, "stremio-library.json.tmp")
        tmp.writeText(items.toString())
        tmp.renameTo(cacheFile(context))
        return parse(items)
    }

    private fun parse(items: JSONArray): List<ContinueItem> {
        val found = mutableListOf<Pair<String, ContinueItem>>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            // Same rule as Stremio's own "Continue watching" (stremio-core is_in_continue_watching):
            // not type "other", in the library OR watched without adding it ("temp" items are
            // flagged removed but still count), and a resume point saved. Stremio sets the resume
            // point to 1ms on the next episode when one finishes, so "up next" episodes show too.
            val removed = o.optBoolean("removed")
            val temp = o.optBoolean("temp")
            if (removed && !temp) continue
            val type = o.optString("type")
            if (type.isBlank() || type == "other") continue
            val state = o.optJSONObject("state") ?: continue
            val offset = state.optLong("timeOffset", 0L)
            val duration = state.optLong("duration", 0L)
            if (offset <= 0L) continue
            if (duration > 0L && offset > duration * 0.95) continue // basically finished (Jon's choice: hide these)

            val id = o.optString("_id")
            if (id.isBlank()) continue
            val videoId = state.cleanString("video_id") ?: id
            val poster = o.cleanString("poster")
            found += (state.cleanString("lastWatched") ?: o.cleanString("_mtime") ?: "") to ContinueItem(
                id = id,
                type = type,
                name = o.optString("name", "Untitled"),
                videoId = videoId,
                meta = describe(type, videoId, offset, duration),
                progress = if (duration > 0L) (offset.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                image = if (id.startsWith("tt")) "https://images.metahub.space/background/medium/$id/img" else poster,
                fallbackImage = poster,
            )
        }
        // ISO dates sort correctly as text; newest first.
        return found.sortedByDescending { it.first }.map { it.second }.take(MAX_ITEMS)
    }

    private fun describe(type: String, videoId: String, offset: Long, duration: Long): String {
        val left = if (offset <= 1_000L) {
            "Up next"
        } else if (duration > offset) {
            val minutes = ((duration - offset) / 60_000L).toInt()
            if (minutes >= 60) "${minutes / 60}h ${"%02d".format(minutes % 60)}m left" else "${minutes.coerceAtLeast(1)} min left"
        } else {
            "Resume"
        }
        if (type == "series") {
            val parts = videoId.split(":")
            if (parts.size >= 3) return "S${parts[1]} · E${parts[2]} · $left"
        }
        return left
    }

    /** Opens the item in Stremio, ready to resume. Falls back to just opening Stremio. */
    fun open(context: Context, item: ContinueItem) {
        openUri(context, "stremio:///detail/${item.type}/${item.id}/${item.videoId}")
    }

    /** Opens a title's page in Stremio (used by the Trending row). */
    fun openDetail(context: Context, type: String, imdbId: String) {
        openUri(context, "stremio:///detail/$type/$imdbId")
    }

    /** Opens a new episode in Stremio (used by the New episodes row). */
    fun openEpisode(context: Context, item: NewEpisode) {
        openUri(context, "stremio:///detail/series/${item.seriesId}/${item.videoId}")
    }

    private fun openUri(context: Context, uri: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            .setPackage(PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(intent) }.isSuccess
        if (!ok) AppRepository.launch(context, PACKAGE)
    }

    /** optString returns "null" for JSON nulls; treat that and blanks as missing. */
    private fun JSONObject.cleanString(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() && it != "null" }
}
