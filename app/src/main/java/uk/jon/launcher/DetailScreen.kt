package uk.jon.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Sizes follow the "Details" boards on the design canvas (1280×720 mockup = 960×540dp on the TV).
private val Muted = Color(0xFFB9C1CE)
private val Soft = Color(0xFFD5DAE3)
private val Dark = Color(0xFF0B0E14)
private val ScrimLeft = Brush.horizontalGradient(
    0f to Color(0xF006080D), 0.42f to Color(0xD106080D), 0.72f to Color(0x4006080D), 1f to Color(0x1A06080D),
)
private val ScrimBottom = Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xD906080D))

/**
 * The page shown when a "From your watchlist" or "Trending this week" tile is selected:
 * backdrop, title, year/runtime/certificate/genres, Rotten Tomatoes + IMDb ratings, synopsis,
 * director (or creators) and cast, with "Open in Stremio" and "Trailer" buttons. Back returns home.
 */
@Composable
fun DetailScreen(req: DetailRequest) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val openFocus = remember { FocusRequester() }
    var details by remember(req.key) { mutableStateOf(Details.peek(req)) }
    var failed by remember(req.key) { mutableStateOf(false) }
    var streams by remember(req.key) { mutableStateOf<Boolean?>(null) }
    val isMovie = req.mediaType == "movie"

    LaunchedEffect(req.key) {
        val d = details ?: withContext(Dispatchers.IO) { runCatching { Details.load(context, req) }.getOrNull() }
        details = d
        failed = d == null
        val imdb = d?.imdbId ?: req.imdbId
        if (imdb != null) {
            val type = if (isMovie) "movie" else "series"
            val video = if (isMovie) imdb else "$imdb:1:1"
            // Titles no row has checked (e.g. from Search) are checked now.
            streams = withContext(Dispatchers.IO) {
                Streams.known(context, type, video) ?: runCatching { Streams.checkOne(context, type, video) }.getOrNull()
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { openFocus.requestFocus() } }

    val d = details
    Box(Modifier.fillMaxSize().background(Dark)) {
        RemoteImage(d?.backdrop ?: req.image, req.image, width = 1280, height = 720, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(ScrimLeft))
        Box(Modifier.fillMaxSize().background(ScrimBottom))

        Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 36.dp, bottom = 36.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Eyebrow(req.eyebrow, trending = !req.eyebrow.startsWith("From your watchlist"))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(
                        text = d?.title ?: req.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 720.dp),
                        style = TextStyle(color = Color.White, fontSize = 42.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold, shadow = SoftShadow),
                    )
                    if (d != null && d.meta.isNotBlank()) {
                        BasicText(d.meta, style = TextStyle(color = Soft, fontSize = 15.sp, fontWeight = FontWeight.Medium))
                    }
                }

                if (d == null) {
                    BasicText(
                        if (failed) "Couldn't load the details right now. You can still open it in Stremio." else "Loading details…",
                        style = TextStyle(color = Soft, fontSize = 15.sp),
                    )
                } else {
                    val ratings = listOfNotNull(
                        d.rottenTomatoes?.let { it to "Rotten Tomatoes" },
                        d.imdbRating?.let { it to "IMDb" },
                    )
                    if (ratings.isNotEmpty() || streams != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                            ratings.forEach { (value, source) -> RatingChip(value, source) }
                            streams?.let { StreamsNote(it) }
                        }
                    }
                    if (d.overview.isNotBlank()) {
                        BasicText(
                            d.overview,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(465.dp),
                            style = TextStyle(color = Color(0xFFE4E8EF), fontSize = 15.sp, lineHeight = 22.sp),
                        )
                    }
                    if (d.creditNames.isNotBlank()) {
                        BasicText(
                            buildAnnotatedString {
                                withStyle(SpanStyle(color = Color(0xFF9AA3B2), fontWeight = FontWeight.Medium)) { append(d.creditLabel) }
                                append("   ")
                                append(d.creditNames)
                            },
                            style = TextStyle(color = Soft, fontSize = 15.sp),
                        )
                    }
                    if (d.cast.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                            d.cast.forEach { CastFace(it) }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.align(Alignment.BottomStart),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FocusSurface(
                    onClick = {
                        scope.launch {
                            val imdb = d?.imdbId ?: req.imdbId ?: withContext(Dispatchers.IO) {
                                req.tmdbId?.let { Tmdb.imdbId(context, TrendingItem(it, req.mediaType, req.title, "", null)) }
                            }
                            if (imdb != null) Stremio.openDetail(context, if (isMovie) "movie" else "series", imdb)
                            else AppRepository.launch(context, Stremio.PACKAGE)
                        }
                    },
                    shape = RoundedCornerShape(50),
                    background = Color.White,
                    modifier = Modifier.height(42.dp).focusRequester(openFocus),
                ) {
                    Row(Modifier.padding(horizontal = 21.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlayIcon(Dark)
                        BasicText("Open in Stremio", style = TextStyle(color = Dark, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                    }
                }
                val trailerKey = d?.trailerKey
                if (trailerKey != null) {
                    FocusSurface(
                        onClick = { openTrailer(context, trailerKey) },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.height(42.dp),
                    ) {
                        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TrailerIcon(Color.White)
                            BasicText("Trailer", style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium))
                        }
                    }
                }
                val tonight = LocalShortlist.current
                if (tonight != null) {
                    Pill(
                        if (tonight.numberOf(req) != null) "Remove from Tonight" else "Add to Tonight",
                        onClick = { tonight.toggle(req) },
                    )
                    if (tonight.picks.isNotEmpty()) Pill("See tonight's list", onClick = { tonight.open() })
                }
            }

            BasicText(
                text = d?.ratingsVia?.let { "Data from TMDB · ratings via $it" } ?: "Data from TMDB",
                modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 6.dp),
                style = TextStyle(color = Color(0xFFAEB6C4), fontSize = 12.sp, shadow = SoftShadow),
            )
        }
    }
}

@Composable
private fun Eyebrow(text: String, trending: Boolean) {
    Row(
        modifier = Modifier.background(Color(0x24FFFFFF), RoundedCornerShape(50)).padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(13.dp)) {
            val w = size.width
            val path = Path().apply {
                if (trending) {
                    moveTo(0f, w * 0.75f); lineTo(w * 0.33f, w * 0.42f); lineTo(w * 0.5f, w * 0.58f); lineTo(w, w * 0.2f)
                } else {
                    moveTo(w * 0.2f, 0f); lineTo(w * 0.8f, 0f); lineTo(w * 0.8f, w); lineTo(w * 0.5f, w * 0.78f); lineTo(w * 0.2f, w); close()
                }
            }
            drawPath(path, Color(0xFFE9ECF2), style = Stroke(width = w * 0.13f))
        }
        BasicText(text, style = TextStyle(color = Color(0xFFE9ECF2), fontSize = 13.sp, fontWeight = FontWeight.Medium))
    }
}

@Composable
private fun RatingChip(value: String, source: String) {
    Column(
        modifier = Modifier.background(Color(0x1FFFFFFF), RoundedCornerShape(10.dp)).padding(horizontal = 13.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        BasicText(value, style = TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold))
        BasicText(source, style = TextStyle(color = Muted, fontSize = 13.sp))
    }
}

@Composable
internal fun StreamsNote(available: Boolean) {
    Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(8.dp).background(if (available) Color(0xFF7BD88F) else Color(0xFF8A93A3), CircleShape))
        BasicText(
            if (available) "Streams available" else "No streams found",
            style = TextStyle(color = Soft, fontSize = 13.sp, fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
internal fun CastFace(person: CastMember) {
    Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(Color(0x29FFFFFF)),
            contentAlignment = Alignment.Center,
        ) {
            val initials = person.name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }
            BasicText(initials, style = TextStyle(color = Color(0xFFE9ECF2), fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
            RemoteImage(person.photo, null, width = 96, height = 96, modifier = Modifier.fillMaxSize())
        }
        BasicText(
            person.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center),
        )
        if (person.role.isNotBlank()) {
            BasicText(
                person.role, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color(0xFFAEB6C4), fontSize = 12.sp, textAlign = TextAlign.Center),
            )
        }
    }
}

@Composable
internal fun PlayIcon(color: Color) {
    Canvas(Modifier.size(16.dp)) {
        val w = size.width
        drawPath(Path().apply { moveTo(w * 0.22f, w * 0.12f); lineTo(w * 0.22f, w * 0.88f); lineTo(w * 0.86f, w * 0.5f); close() }, color)
    }
}

@Composable
private fun TrailerIcon(color: Color) {
    Canvas(Modifier.size(17.dp)) {
        val w = size.width
        drawRoundRect(color, Offset(w * 0.06f, w * 0.18f), Size(w * 0.88f, w * 0.64f), CornerRadius(w * 0.14f), style = Stroke(width = w * 0.09f))
        drawPath(Path().apply { moveTo(w * 0.42f, w * 0.36f); lineTo(w * 0.42f, w * 0.64f); lineTo(w * 0.65f, w * 0.5f); close() }, color)
    }
}

/** Plays the trailer in the YouTube app (any app that handles YouTube links if that isn't installed). */
internal fun openTrailer(context: Context, key: String) {
    val uri = Uri.parse("https://www.youtube.com/watch?v=$key")
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val ok = runCatching { context.startActivity(Intent(intent).setPackage("com.google.android.youtube.tv")) }.isSuccess
    if (!ok) runCatching { context.startActivity(intent) }
}
