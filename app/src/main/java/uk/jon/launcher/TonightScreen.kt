package uk.jon.launcher

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

const val TONIGHT_KEY = "dock:tonight"

private val Night = Color(0xFF0B0E14)
private val Quiet = Color(0xFFB9C1CE)
private val Soft = Color(0xFFD5DAE3)
private val Panel = Color(0xB306080D)
private val DoorScrim = Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xF205070C))
// Dark enough at the foot of the doors for the titles, and for the buttons that sit over them.
private val DoorsScrim = Brush.verticalGradient(0.25f to Color.Transparent, 0.62f to Color(0xA605070C), 0.86f to Color(0xF205070C), 1f to Color(0xFA05070C))
private val PageScrim = Brush.horizontalGradient(
    0f to Color(0xF006080D), 0.45f to Color(0xD106080D), 0.8f to Color(0x4006080D), 1f to Color(0x2606080D),
)

/** How much wider the door you're on is than the others. */
private const val WIDE = 2.6f
private const val MOVE_MS = 320

/** The buttons a film's page can come back to. */
private enum class FilmButton { FIRST, STILLS }

/**
 * Tonight: the shortlist as doors across the screen. OK opens one full screen, Back returns to the doors,
 * and Vote puts them side by side for everyone to choose from. Back steps out one screen at a time.
 */
@Composable
fun TonightScreen(list: Shortlist, onClose: () -> Unit) {
    val context = LocalContext.current
    val picks = list.picks
    val info = list.info
    var openKey by remember { mutableStateOf<String?>(null) }
    var stills by remember { mutableStateOf(false) }
    var filmFocus by remember { mutableStateOf(FilmButton.FIRST) }
    // The door that was just closed, so it can shrink back into its place.
    var closedKey by remember { mutableStateOf<String?>(null) }
    var voting by remember { mutableStateOf(false) }
    // Votes are the titles' keys, in the order they were cast.
    var votes by remember { mutableStateOf<List<String>>(emptyList()) }
    // After a tie: only these are left to choose from.
    var tied by remember { mutableStateOf<List<String>?>(null) }
    var winnerKey by remember { mutableStateOf<String?>(null) }

    fun backToDoors() {
        closedKey = openKey
        openKey = null
        stills = false
        filmFocus = FilmButton.FIRST
    }

    BackHandler {
        when {
            winnerKey != null -> winnerKey = null
            stills -> {
                stills = false
                filmFocus = FilmButton.STILLS
            }
            openKey != null -> backToDoors()
            tied != null -> {
                tied = null
                votes = emptyList()
            }
            voting -> voting = false
            else -> onClose()
        }
    }

    val open = picks.firstOrNull { it.key == openKey }
    val winner = picks.firstOrNull { it.key == winnerKey }
    Box(Modifier.fillMaxSize().background(Night)) {
        when {
            picks.isEmpty() -> EmptyTonight(onClose)
            winner != null -> WinnerPage(
                winner, info[winner.key],
                onWatch = { watch(context, winner, info[winner.key]) },
                onBack = { winnerKey = null },
            )
            open != null && stills -> StillsPage(listOfNotNull(info[open.key]?.details?.backdrop) + info[open.key]?.stills.orEmpty())
            open != null -> FilmPage(
                req = open, info = info[open.key], focusOn = filmFocus,
                onStills = { stills = true },
                onDoors = { backToDoors() },
                onWatch = { winnerKey = open.key },
            )
            voting -> VotePage(
                picks = picks.filter { tied?.contains(it.key) ?: true },
                info = info,
                votes = votes,
                tie = tied != null,
                onVote = { votes = votes + it.key },
                onUndo = { votes = votes.dropLast(1) },
                onResult = {
                    val leaders = tally(votes.map { v -> picks.indexOfFirst { it.key == v } }, picks.size).leaders.map { picks[it].key }
                    if (leaders.size == 1) winnerKey = leaders[0] else if (leaders.isNotEmpty()) {
                        tied = leaders
                        votes = emptyList()
                    }
                },
                onChoose = { winnerKey = tied?.random() },
            )
            else -> Doors(
                picks = picks, info = info, focal = list.focal, from = picks.indexOfFirst { it.key == closedKey }.takeIf { it >= 0 },
                onOpen = { openKey = it.key },
                onRemove = {
                    closedKey = null
                    votes = emptyList()
                    list.toggle(it)
                },
                onVote = {
                    closedKey = null
                    voting = true
                },
                onWatch = { winnerKey = it.key },
                onClear = { list.clear() },
            )
        }
    }
}

/** Opens the title in Stremio, ready to press play. */
private fun watch(context: Context, req: DetailRequest, info: TonightInfo?) {
    val imdb = info?.details?.imdbId ?: req.imdbId
    if (imdb != null) Stremio.openDetail(context, if (req.mediaType == "movie") "movie" else "series", imdb)
    else AppRepository.launch(context, Stremio.PACKAGE)
}

@Composable
private fun EmptyTonight(onClose: () -> Unit) {
    val context = LocalContext.current
    val back = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 36.dp), verticalArrangement = Arrangement.Center) {
        BasicText("What are we watching tonight?", style = TextStyle(color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.SemiBold))
        Spacer(Modifier.height(12.dp))
        BasicText(
            "Hold OK on a film or series to pick it, up to five. It works on the home screen, in Search and in See more. " +
                "Then come back here to look through them and vote.",
            modifier = Modifier.widthIn(max = 600.dp),
            style = TextStyle(color = Soft, fontSize = 18.sp, lineHeight = 26.sp),
        )
        Spacer(Modifier.height(20.dp))
        val linked = TvLink.linked == true
        BasicText(
            if (linked) "Or make the list on a phone or iPad: open Tonight in Multi-Story and tap Send to TV."
            else "Or make the list on a phone or iPad: open Tonight in Multi-Story, tap Send to TV and type this code. You only do it once.",
            modifier = Modifier.widthIn(max = 600.dp),
            style = TextStyle(color = Soft, fontSize = 18.sp, lineHeight = 26.sp),
        )
        if (!linked) {
            Spacer(Modifier.height(10.dp))
            BasicText(
                remember { TvLink.shownCode(context) },
                style = TextStyle(color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp),
            )
        }
        Spacer(Modifier.height(24.dp))
        Pill("Find something", onClick = onClose, modifier = Modifier.focusRequester(back))
    }
    LaunchedEffect(Unit) { runCatching { back.requestFocus() } }
}

// ───────────── The doors ─────────────

/** [from] is the door that was open full screen a moment ago, or null. */
@Composable
private fun Doors(
    picks: List<DetailRequest>,
    info: Map<String, TonightInfo>,
    focal: Map<String, Float>,
    from: Int?,
    onOpen: (DetailRequest) -> Unit,
    onRemove: (DetailRequest) -> Unit,
    onVote: () -> Unit,
    onWatch: (DetailRequest) -> Unit,
    onClear: () -> Unit,
) {
    val keys = picks.map { it.key }
    val n = picks.size
    val focus = remember(keys) { List(n) { FocusRequester() } }
    val firstButton = remember { FocusRequester() }
    var focused by remember(keys) { mutableIntStateOf((from ?: 0).coerceIn(0, n - 1)) }
    var opening by remember(keys) { mutableStateOf<Int?>(null) }
    val shares = remember(keys) { List(n) { i -> Animatable(if (from == null) 1f else if (i == from) WIDE else 0f) } }
    // Nothing here moves up or down as a door opens or closes: the doors are always the full height, and the titles
    // and buttons fade in and out over them. 1 = the buttons are showing.
    val bar = remember { Animatable(if (from == null) 1f else 0f) }

    // Coming back from a title: its page's shading fades away, and the doors' titles fade in.
    val leaving = remember { Animatable(if (from == null) 0f else 1f) }
    var arrived by remember { mutableStateOf(from == null) }
    LaunchedEffect(Unit) {
        arrived = true
        leaving.animateTo(0f, tween(MOVE_MS))
    }

    LaunchedEffect(keys, focused, opening) {
        val going = opening
        val spec = tween<Float>(MOVE_MS, easing = FastOutSlowInEasing)
        val moves = shares.mapIndexed { i, s ->
            launch { s.animateTo(if (i == focused) WIDE else if (going != null) 0f else 1f, spec) }
        }
        launch { bar.animateTo(if (going != null) 0f else 1f, spec) }
        if (going != null) {
            moves.joinAll()   // the door has filled the screen
            onOpen(picks[going])
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val total = maxWidth
        val tall = maxHeight
        val wide = total * (WIDE / (WIDE + n - 1))
        val narrow = total * (1f / (WIDE + n - 1))
        val barHeight = with(LocalDensity.current) { BarHeight.roundToPx() }
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                picks.forEachIndexed { i, req ->
                    Door(
                        req = req, info = info[req.key], focal = focal[req.key] ?: 0.5f, screenWidth = total, screenHeight = tall, wide = wide, narrow = narrow,
                        chosen = i == focused, showText = arrived && opening == null,
                        onClick = { if (opening == null) opening = i },
                        onRemove = { if (opening == null) onRemove(req) },
                        modifier = Modifier
                            .focusRequester(focus[i])
                            .focusProperties {
                                down = firstButton
                                // By name, because the buttons lie on top of the doors.
                                left = focus[max(0, i - 1)]
                                right = focus[minOf(n - 1, i + 1)]
                            }
                            .onFocusChanged { if (it.isFocused && opening == null) focused = i },
                    )
                }
                DoorsBar(
                    picks = picks,
                    firstButton = firstButton,
                    above = focus[focused],
                    onVote = onVote,
                    onWatch = { onWatch(picks[0]) },
                    onClear = onClear,
                )
            },
        ) { parts, c ->
            val barPart = parts.last().measure(Constraints.fixed(c.maxWidth, barHeight))
            val sum = shares.fold(0f) { a, s -> a + s.value }.coerceAtLeast(0.01f)
            var along = 0f
            val doors = parts.dropLast(1).mapIndexed { i, m ->
                val left = (along / sum * c.maxWidth).roundToInt()
                along += shares[i].value
                val right = (along / sum * c.maxWidth).roundToInt()
                left to m.measure(Constraints.fixed(max(0, right - left), c.maxHeight))
            }
            layout(c.maxWidth, c.maxHeight) {
                doors.forEach { (x, p) -> p.place(x, 0) }
                barPart.placeWithLayer(0, c.maxHeight - barHeight) { alpha = bar.value }
            }
        }
        if (from != null) Box(Modifier.fillMaxSize().graphicsLayer { alpha = leaving.value }.background(PageScrim))
        // In here, not above: what's inside BoxWithConstraints only exists once the screen has been measured.
        LaunchedEffect(keys) { runCatching { focus[focused].requestFocus() } }
    }
}

private val BarHeight = 72.dp

@Composable
private fun Door(
    req: DetailRequest,
    info: TonightInfo?,
    focal: Float,
    screenWidth: Dp,
    screenHeight: Dp,
    wide: Dp,
    narrow: Dp,
    chosen: Boolean,
    showText: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lit by animateFloatAsState(if (chosen) 1f else 0f, tween(MOVE_MS), label = "door")
    val text by animateFloatAsState(if (showText) 1f else 0f, tween(180), label = "doorText")
    val centre by animateFloatAsState(focal, tween(MOVE_MS), label = "doorCentre")
    val d = info?.details
    FocusSurface(
        onClick = onClick,
        shape = RectangleShape,
        modifier = modifier,
        background = Color.Black,
        onLongClick = onRemove,
        focusScale = 1f,
    ) {
        // The picture is always the size of the whole screen and the door is a window onto it. It only ever slides
        // sideways, to keep the people in it centred: resizing it on every frame made it judder.
        Box(
            Modifier.fillMaxSize().clipToBounds().layout { m, c ->
                val w = screenWidth.roundToPx()
                val p = m.measure(Constraints.fixed(w, screenHeight.roundToPx()))
                val door = c.maxWidth
                layout(door, c.maxHeight) {
                    p.placeWithLayer(0, 0) { translationX = doorSlide(w.toFloat(), door.toFloat(), centre) }
                }
            }
        ) {
            RemoteImage(d?.backdrop ?: req.image, req.image, width = 1280, height = 720, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - lit) * 0.45f }.background(Color.Black))
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = text }.background(DoorsScrim))
        BasicText(
            d?.title ?: req.title,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .width(narrow)
                .padding(start = 14.dp, end = 14.dp, bottom = BarHeight + 6.dp)
                .graphicsLayer { alpha = (1f - lit) * text },
            style = TextStyle(color = Color.White, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, shadow = SoftShadow),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .width(wide)
                .padding(start = 24.dp, end = 20.dp, bottom = BarHeight + 6.dp)
                .graphicsLayer { alpha = lit * text },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(
                d?.title ?: req.title,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color.White, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, shadow = SoftShadow),
            )
            if (d != null && d.meta.isNotBlank()) {
                BasicText(d.meta, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Soft, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium))
            }
            if (info != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    scores(info).forEach { (value, source) ->
                        Column {
                            BasicText(value, maxLines = 1, style = TextStyle(color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold))
                            BasicText(source, maxLines = 1, style = TextStyle(color = Quiet, fontSize = 12.sp))
                        }
                    }
                }
            }
        }
    }
}

/** The scores there are, with where each comes from. */
private fun scores(info: TonightInfo): List<Pair<String, String>> = listOfNotNull(
    info.details.rottenTomatoes?.let { it to "Rotten Tomatoes" },
    info.details.imdbRating?.let { it to "IMDb" },
    info.letterboxd?.let { it.average to "Letterboxd" },
)

@Composable
private fun DoorsBar(
    picks: List<DetailRequest>,
    firstButton: FocusRequester,
    above: FocusRequester,
    onVote: () -> Unit,
    onWatch: () -> Unit,
    onClear: () -> Unit,
) {
    // Clearing the list takes two presses.
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) {
        if (sure) {
            delay(4000)
            sure = false
        }
    }
    Row(
        Modifier.fillMaxSize().padding(horizontal = 48.dp).padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText(
            "OK opens a title. Hold OK to take it off the list.",
            modifier = Modifier.weight(1f),
            style = TextStyle(color = Quiet, fontSize = 14.sp),
        )
        val clear = remember { FocusRequester() }
        val first = Modifier.focusRequester(firstButton).focusProperties {
            up = above
            left = firstButton
            right = clear
        }
        if (picks.size > 1) Pill("Vote", onClick = onVote, modifier = first) else Pill("Watch it", onClick = onWatch, modifier = first)
        Pill(
            if (sure) "Press again to clear" else "Clear",
            onClick = { if (sure) onClear() else sure = true },
            modifier = Modifier.focusRequester(clear).focusProperties {
                up = above
                left = firstButton
                right = clear
            },
        )
    }
}

// ───────────── One title, full screen ─────────────

@Composable
private fun FilmPage(
    req: DetailRequest,
    info: TonightInfo?,
    focusOn: FilmButton,
    onStills: () -> Unit,
    onDoors: () -> Unit,
    onWatch: () -> Unit,
) {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    val stillsButton = remember { FocusRequester() }
    // The picture is already there from the door; everything else fades in over it.
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(MOVE_MS)) }
    val d = info?.details
    var streams by remember(req.key) { mutableStateOf<Boolean?>(null) }
    val imdb = d?.imdbId ?: req.imdbId
    LaunchedEffect(imdb) {
        if (imdb == null) return@LaunchedEffect
        val type = if (req.mediaType == "movie") "movie" else "series"
        val video = if (req.mediaType == "movie") imdb else "$imdb:1:1"
        streams = withContext(Dispatchers.IO) {
            Streams.known(context, type, video) ?: runCatching { Streams.checkOne(context, type, video) }.getOrNull()
        }
    }

    Box(Modifier.fillMaxSize()) {
        RemoteImage(d?.backdrop ?: req.image, req.image, width = 1280, height = 720, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) {
            Box(Modifier.fillMaxSize().background(PageScrim))
            Box(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 36.dp)) {
                Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    BasicText(
                        d?.title ?: req.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.White, fontSize = 42.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold, shadow = SoftShadow),
                    )
                    if (d == null) {
                        BasicText("Loading details…", style = TextStyle(color = Soft, fontSize = 15.sp))
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (d.meta.isNotBlank()) Line(d.meta, Soft)
                            if (info.styles.isNotEmpty()) Line(info.styles.joinToString("  ·  "), Color.White)
                        }
                        if (d.overview.isNotBlank()) {
                            BasicText(
                                d.overview,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(500.dp),
                                style = TextStyle(color = Color(0xFFE4E8EF), fontSize = 15.sp, lineHeight = 21.sp),
                            )
                        }
                        if (d.creditNames.isNotBlank()) Line("${d.creditLabel}: ${d.creditNames}", Soft)
                        if (d.cast.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(15.dp)) { d.cast.forEach { CastFace(it) } }
                        }
                    }
                }

                if (info != null) ScorePanel(info, Modifier.align(Alignment.TopEnd))

                Row(
                    Modifier.align(Alignment.BottomStart),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val trailer = d?.trailerKey
                    if (trailer != null) Pill("Trailer", onClick = { openTrailer(context, trailer) }, modifier = Modifier.focusRequester(first))
                    if (info != null && info.stills.isNotEmpty()) {
                        Pill("Stills", onClick = onStills, modifier = Modifier.focusRequester(stillsButton))
                    }
                    Pill("Back to the doors", onClick = onDoors, modifier = if (trailer == null) Modifier.focusRequester(first) else Modifier)
                    Pill("Watch this one", onClick = onWatch)
                    streams?.let { StreamsNote(it) }
                }
                BasicText(
                    d?.ratingsVia?.let { "Data from TMDB, ratings via $it" } ?: "Data from TMDB",
                    // Above the buttons, which can reach right across.
                    modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 54.dp),
                    style = TextStyle(color = Color(0xFFAEB6C4), fontSize = 12.sp, shadow = SoftShadow),
                )
            }
        }
    }
    LaunchedEffect(d == null) {
        runCatching { if (focusOn == FilmButton.STILLS) stillsButton.requestFocus() else first.requestFocus() }
    }
}

@Composable
private fun Line(text: String, color: Color) {
    BasicText(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium))
}

@Composable
private fun ScorePanel(info: TonightInfo, modifier: Modifier = Modifier) {
    val rows = scores(info).map { (value, source) ->
        val count = info.letterboxd?.count
        Triple(value, source, if (source == "Letterboxd" && count != null) "$count ratings" else null)
    }
    if (rows.isEmpty() && info.friends.isEmpty()) return
    Column(
        modifier.width(230.dp).background(Panel, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        rows.forEach { (value, source, note) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(value, modifier = Modifier.width(76.dp), style = TextStyle(color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold))
                Column {
                    BasicText(source, maxLines = 1, style = TextStyle(color = Soft, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                    if (note != null) BasicText(note, maxLines = 1, style = TextStyle(color = Quiet, fontSize = 12.sp))
                }
            }
        }
        if (info.friends.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                BasicText("Friends on Letterboxd", style = TextStyle(color = Quiet, fontSize = 13.sp))
                info.friends.take(4).forEach { f ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        BasicText(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), style = TextStyle(color = Color.White, fontSize = 14.sp))
                        BasicText(stars(f.rating), maxLines = 1, style = TextStyle(color = Color.White, fontSize = 14.sp))
                    }
                }
            }
        }
    }
}

/** The stills on their own: left and right to go through them. */
@Composable
private fun StillsPage(pictures: List<String>) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var at by remember { mutableIntStateOf(if (pictures.size > 1) 1 else 0) }
    Box(
        Modifier
            .fillMaxSize()
            .onKeyEvent { e ->
                val step = when (e.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight, Key.DirectionCenter, Key.Enter -> 1
                    Key.DirectionUp, Key.DirectionDown -> 0
                    else -> return@onKeyEvent false
                }
                if (e.type == KeyEventType.KeyDown && pictures.isNotEmpty()) at = (at + step + pictures.size) % pictures.size
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        RemoteImage(pictures.getOrNull(at), null, width = 1280, height = 720, modifier = Modifier.fillMaxSize())
        BasicText(
            "${at + 1} of ${pictures.size}",
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 30.dp)
                .background(Panel, RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium),
        )
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // Get the next one ready while this one is being looked at.
    LaunchedEffect(at) { pictures.getOrNull(at + 1)?.let { Images.load(context, it, 1280, 720) } }
}

// ───────────── The vote ─────────────

@Composable
private fun VotePage(
    picks: List<DetailRequest>,
    info: Map<String, TonightInfo>,
    votes: List<String>,
    tie: Boolean,
    onVote: (DetailRequest) -> Unit,
    onUndo: () -> Unit,
    onResult: () -> Unit,
    onChoose: () -> Unit,
) {
    val first = remember { FocusRequester() }
    // The first button under the cards, so Down always reaches "See the result" rather than whichever is nearest.
    val button = remember { FocusRequester() }
    val below = if (votes.isNotEmpty() || tie) button else FocusRequester.Default
    val counts = picks.map { p -> votes.count { it == p.key } }
    val infos = picks.map { info[it.key] }
    val rt = bestOf(infos.map { scoreNumber(it?.details?.rottenTomatoes) })
    val imdb = bestOf(infos.map { scoreNumber(it?.details?.imdbRating) })
    val boxd = bestOf(infos.map { scoreNumber(it?.letterboxd?.average) })
    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 33.dp)) {
        BasicText(
            if (tie && votes.isEmpty()) "It's a tie" else "Vote ${votes.size + 1}",
            style = TextStyle(color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(4.dp))
        BasicText(
            when {
                tie && votes.isEmpty() -> "Vote again between these, or let the TV choose."
                votes.isEmpty() -> "Move to the one you want, press OK, then pass the remote on."
                else -> "Pass the remote on, or go down to see the result."
            },
            style = TextStyle(color = Soft, fontSize = 16.sp),
        )
        Spacer(Modifier.height(20.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            picks.forEachIndexed { i, req ->
                val x = infos[i]
                val d = x?.details
                FocusSurface(
                    onClick = { onVote(req) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f, fill = false).widthIn(max = 270.dp).fillMaxHeight()
                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .focusProperties { down = below },
                    background = Color(0xFF1A1F2A),
                    focusScale = 1.03f,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().height(96.dp)) {
                            RemoteImage(d?.backdrop ?: req.image, req.image, width = 640, height = 360, modifier = Modifier.fillMaxSize())
                        }
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            BasicText(
                                d?.title ?: req.title, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = TextStyle(color = Color.White, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
                            )
                            VoteFact("Rotten Tomatoes", d?.rottenTomatoes, rt[i])
                            VoteFact("IMDb", d?.imdbRating, imdb[i])
                            VoteFact("Letterboxd", x?.letterboxd?.average, boxd[i])
                            BasicText(
                                d?.meta.orEmpty(), minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = TextStyle(color = Quiet, fontSize = 12.sp, lineHeight = 16.sp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 12.dp).height(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            repeat(minOf(counts[i], 6)) { Box(Modifier.size(11.dp).background(Color.White, CircleShape)) }
                            if (counts[i] > 0) {
                                BasicText(
                                    if (counts[i] == 1) "1 vote" else "${counts[i]} votes",
                                    maxLines = 1,
                                    style = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.height(42.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (votes.isNotEmpty()) {
                Pill("See the result", onClick = onResult, modifier = Modifier.focusRequester(button))
                Pill("Undo last vote", onClick = onUndo)
            }
            if (tie) Pill("Choose for us", onClick = onChoose, modifier = if (votes.isEmpty()) Modifier.focusRequester(button) else Modifier)
        }
    }
    // Starting, after a tie, or when undoing the only vote takes its button away.
    LaunchedEffect(tie, votes.isEmpty()) { if (votes.isEmpty()) runCatching { first.requestFocus() } }
}

/** One score in a vote card. The best in its row is white, the rest are quieter. */
@Composable
private fun VoteFact(label: String, value: String?, best: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), style = TextStyle(color = Quiet, fontSize = 13.sp))
        BasicText(
            value ?: "–",
            maxLines = 1,
            style = TextStyle(color = if (best) Color.White else Quiet, fontSize = 15.sp, fontWeight = if (best) FontWeight.Bold else FontWeight.Medium),
        )
    }
}

@Composable
private fun WinnerPage(req: DetailRequest, info: TonightInfo?, onWatch: () -> Unit, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    val d = info?.details
    Box(Modifier.fillMaxSize()) {
        RemoteImage(d?.backdrop ?: req.image, req.image, width = 1280, height = 720, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(DoorScrim))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 48.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText("Tonight we're watching", style = TextStyle(color = Soft, fontSize = 20.sp, fontWeight = FontWeight.Medium, shadow = SoftShadow))
            BasicText(
                d?.title ?: req.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color.White, fontSize = 60.sp, lineHeight = 64.sp, fontWeight = FontWeight.SemiBold, shadow = SoftShadow),
            )
            if (d != null && d.meta.isNotBlank()) Line(d.meta, Soft)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FocusSurface(onClick = onWatch, shape = RoundedCornerShape(50), background = Color.White, modifier = Modifier.height(42.dp).focusRequester(focus)) {
                    Row(Modifier.padding(horizontal = 21.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlayIcon(Night)
                        BasicText("Watch in Stremio", style = TextStyle(color = Night, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                    }
                }
                Pill("Go back", onClick = onBack)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/** The short message after picking a title, bottom centre. */
@Composable
fun TonightNotice(list: Shortlist, modifier: Modifier = Modifier) {
    val text = list.notice ?: return
    LaunchedEffect(list.noticeTick) {
        delay(2600)
        list.noticeDone()
    }
    BasicText(
        text,
        modifier = modifier.background(Color(0xF2141821), RoundedCornerShape(50)).padding(horizontal = 20.dp, vertical = 11.dp),
        style = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium),
    )
}
