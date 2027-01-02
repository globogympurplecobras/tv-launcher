package uk.jon.launcher

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.security.SecureRandom

/** A shortlist sent from Multi-Story. [age] is in seconds, by the website's clock. */
data class SentList(val sentAt: Long, val age: Long, val picks: List<DetailRequest>)

/**
 * "Send to TV" in Multi-Story. This TV makes up its own code and shows it (Apps → Tonight, or Settings); once it has
 * been typed into Multi-Story, the code lets this TV read the last shortlist sent, and nothing else. It is never
 * built into the app or logged. Multi-Story's side is src/lib/tv-send.ts there.
 */
object TvLink {
    private const val ADDRESS = "https://story.buildlog.fyi/api/tv/tonight"
    private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"   // nothing that looks like something else

    /** Whether Multi-Story knows this TV, as far as we last heard; null until [start]. */
    var linked by mutableStateOf<Boolean?>(null)
        private set

    fun start(context: Context) {
        if (linked == null) linked = Prefs.tvLinked(context)
    }

    /** This TV's own code, made the first time it's needed. */
    @Synchronized
    fun code(context: Context): String = Prefs.tvCode(context) ?: SecureRandom().let { random ->
        String(CharArray(12) { LETTERS[random.nextInt(LETTERS.length)] }).also { Prefs.setTvCode(context, it) }
    }

    /** "ABCD-EFGH-JKLM", easier to read across a room. */
    fun shownCode(context: Context): String = code(context).chunked(4).joinToString("-")

    /** Asks for a list newer than the last one taken. Null when there isn't one. Blocking: call off the main thread. */
    fun check(context: Context): SentList? {
        val answer = try {
            Net.get(ADDRESS, mapOf("Authorization" to "Bearer ${code(context)}", "X-TV-Name" to Build.MODEL.orEmpty().filter { it.code in 32..126 }))
        } catch (e: java.io.IOException) {
            // Turned away: not linked yet, or unlinked in Multi-Story. Anything else (offline…) says nothing either way.
            if (e.message.orEmpty().startsWith("HTTP 401")) setLinked(context, false)
            return null
        }
        val list = read(answer) ?: return null
        setLinked(context, true)
        return list.takeIf { it.picks.isNotEmpty() && it.sentAt > Prefs.tvSentAt(context) }
    }

    private fun setLinked(context: Context, now: Boolean) {
        if (linked == now) return
        Prefs.setTvLinked(context, now)
        linked = now
    }

    fun read(json: String): SentList? = runCatching {
        val o = JSONObject(json)
        val picks = o.getJSONArray("picks")
        SentList(
            o.getLong("sentAt"), o.optLong("age"),
            (0 until picks.length()).map { picks.getJSONObject(it) }.mapNotNull { p ->
                val type = p.optString("type").takeIf { it == "movie" || it == "tv" } ?: return@mapNotNull null
                val id = p.optString("id").toIntOrNull() ?: return@mapNotNull null
                val cover = if (p.isNull("coverUrl")) null else p.optString("coverUrl").takeIf { it.startsWith("https://") }
                DetailRequest(type, id, null, p.optString("title"), cover, "Tonight", "sent:$type:$id")
            }.take(MAX_PICKS),
        )
    }.getOrNull()
}
