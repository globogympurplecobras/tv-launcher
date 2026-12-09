package uk.jon.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val DateFormat = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)
val SoftShadow = Shadow(Color(0x59000000), Offset(0f, 2f), 12f)
val CardText = Color(0xFFD5DAE3)
val CardScrim = Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xD905070C))

// Positions follow design revision 3 (1280×720 mockup = 960×540dp on the TV).
private val ContinueTop = 159.dp   // 256px from top, minus the 33dp top margin
private val DockReserve = 56.dp    // space kept clear above the bottom margin for the dock

/** The rows on the home screen, top to bottom. */
enum class RowKind(val title: String) {
    CONTINUE("Continue watching"),
    NEW_EPISODES("New episodes"),
    WATCHLIST("From your watchlist"),
    TRENDING("Trending this week"),
}

/** How many tiles a row shows on the home screen; the rest are behind "See more". */
const val HOME_LIMIT = 12

/** returnTo value meaning "focus the first tile of the top row" (after the wallpaper-only view). */
const val TOP_KEY = "top"

fun seeMoreKey(kind: RowKind) = "more:${kind.name}"

@Composable
fun HomeScreen(
    now: LocalDateTime,
    apps: List<AppEntry>,
    dockApps: List<String>,
    continueItems: List<ContinueItem>,
    newEpisodes: List<NewEpisode>,
    trending: List<TrendingItem>,
    watchlist: List<WatchlistItem>,
    stremioLinked: Boolean,
    tmdbLinked: Boolean,
    version: String,
    credit: String?,
    focusKey: Int,
    returnTo: String?,
    onLaunch: (String) -> Unit,
    onContinue: (ContinueItem) -> Unit,
    onNewEpisode: (NewEpisode) -> Unit,
    onTrending: (TrendingItem) -> Unit,
    onWatchlist: (WatchlistItem) -> Unit,
    onTitleFocused: (DetailRequest) -> Unit,
    onSeeMore: (RowKind) -> Unit,
    onShowcase: () -> Unit,
    onAllApps: () -> Unit,
    onSettings: () -> Unit,
    onSwapDockSlot: (Int) -> Unit,
) {
    // Each dock slot with its app, or null if that app isn't installed any more (shown as "+ Add app",
    // once the app list has loaded, so the slot can still be filled).
    val favourites = dockApps.mapIndexedNotNull { slot, pkg ->
        val app = apps.firstOrNull { it.packageName == pkg }
        if (app != null || apps.isNotEmpty()) slot to app else null
    }
    val topFirst = remember { FocusRequester() }
    val firstDock = remember { FocusRequester() }
    val backTile = remember { FocusRequester() }

    fun sizeOf(kind: RowKind) = when (kind) {
        RowKind.CONTINUE -> continueItems.size
        RowKind.NEW_EPISODES -> newEpisodes.size
        RowKind.WATCHLIST -> watchlist.size
        RowKind.TRENDING -> trending.size
    }
    val rows = RowKind.entries.filter { sizeOf(it) > 0 }
    // Pressing Up on the top row (or on the dock when there are no rows) shows the wallpaper on its own.
    val top = rows.firstOrNull()

    // A tile's focus hooks: first tile of the top row, and the tile to come back to after a details page.
    fun tileMod(kind: RowKind, index: Int, key: String?): Modifier = Modifier
        .then(if (kind == top && index == 0) Modifier.focusRequester(topFirst) else Modifier)
        .then(if (key != null && key == returnTo) Modifier.focusRequester(backTile) else Modifier)

    // Margins keep everything inside the TV/projector "safe area".
    Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 33.dp, bottom = 36.dp)) {
        Clock(now, Modifier.align(Alignment.TopStart))

        // The rows sit in one column that scrolls as focus moves down, between the clock and the dock.
        // Focusing a card scrolls it into view. Each row shows up to 12, then a "See more" tile.
        Column(
            modifier = Modifier
                .padding(top = ContinueTop, bottom = DockReserve)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Continue watching (Stremio)
            when {
                continueItems.isNotEmpty() -> ContentRow(RowKind.CONTINUE.title, top == RowKind.CONTINUE, onShowcase) {
                    continueItems.take(HOME_LIMIT).forEachIndexed { index, item ->
                        BigCard(
                            title = item.name, meta = item.meta, image = item.image, fallbackImage = item.fallbackImage,
                            progress = item.progress, onClick = { onContinue(item) },
                            modifier = tileMod(RowKind.CONTINUE, index, null),
                        )
                    }
                    if (continueItems.size > HOME_LIMIT) {
                        SeeMoreTile(continueItems.size - HOME_LIMIT, big = true, onClick = { onSeeMore(RowKind.CONTINUE) },
                            modifier = tileMod(RowKind.CONTINUE, -1, seeMoreKey(RowKind.CONTINUE)))
                    }
                }
                !stremioLinked -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RowTitle("Continue watching")
                    Hint("Link Stremio from your Mac (scripts/stremio-login.sh) to see what you're part-way through.")
                }
                // Linked but nothing in progress: no row.
            }

            // New episodes of series being watched in Stremio
            if (newEpisodes.isNotEmpty()) {
                ContentRow(RowKind.NEW_EPISODES.title, top == RowKind.NEW_EPISODES, onShowcase) {
                    newEpisodes.take(HOME_LIMIT).forEachIndexed { index, item ->
                        BigCard(
                            title = item.name, meta = item.meta, image = item.image, fallbackImage = item.fallbackImage,
                            progress = null, badge = "NEW", onClick = { onNewEpisode(item) },
                            modifier = tileMod(RowKind.NEW_EPISODES, index, null),
                        )
                    }
                    if (newEpisodes.size > HOME_LIMIT) {
                        SeeMoreTile(newEpisodes.size - HOME_LIMIT, big = true, onClick = { onSeeMore(RowKind.NEW_EPISODES) },
                            modifier = tileMod(RowKind.NEW_EPISODES, -1, seeMoreKey(RowKind.NEW_EPISODES)))
                    }
                }
            }

            // From your watchlist (Letterboxd via Stremboxd), only films with streams, shuffled
            if (watchlist.isNotEmpty()) {
                ContentRow(RowKind.WATCHLIST.title, top == RowKind.WATCHLIST, onShowcase) {
                    watchlist.take(HOME_LIMIT).forEachIndexed { index, item ->
                        CompactTile(
                            item.name, item.meta, item.image, item.poster, onClick = { onWatchlist(item) },
                            onFocused = { onTitleFocused(watchlistRequest(item)) },
                            modifier = tileMod(RowKind.WATCHLIST, index, watchlistKey(item)),
                        )
                    }
                    if (watchlist.size > HOME_LIMIT) {
                        SeeMoreTile(watchlist.size - HOME_LIMIT, big = false, onClick = { onSeeMore(RowKind.WATCHLIST) },
                            modifier = tileMod(RowKind.WATCHLIST, -1, seeMoreKey(RowKind.WATCHLIST)))
                    }
                }
            }

            // Trending this week (TMDB), only titles with streams
            when {
                trending.isNotEmpty() -> ContentRow(RowKind.TRENDING.title, top == RowKind.TRENDING, onShowcase, note = "Data from TMDB") {
                    trending.take(HOME_LIMIT).forEachIndexed { index, item ->
                        CompactTile(
                            item.title, item.meta, item.image, null, onClick = { onTrending(item) },
                            onFocused = { onTitleFocused(trendingRequest(item)) },
                            modifier = tileMod(RowKind.TRENDING, index, trendingKey(item)),
                        )
                    }
                    if (trending.size > HOME_LIMIT) {
                        SeeMoreTile(trending.size - HOME_LIMIT, big = false, onClick = { onSeeMore(RowKind.TRENDING) },
                            modifier = tileMod(RowKind.TRENDING, -1, seeMoreKey(RowKind.TRENDING)))
                    }
                }
                !tmdbLinked -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RowTitle("Trending this week")
                    Hint("Add your free TMDB key to keys/api-keys.txt and run scripts/set-keys.sh.")
                }
            }
        }

        // App dock
        Row(
            modifier = Modifier.align(Alignment.BottomStart).upOpens(top == null, onShowcase),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            favourites.forEachIndexed { index, (slot, app) ->
                Pill(
                    text = app?.label ?: "+ Add app",
                    onClick = { if (app != null) onLaunch(app.packageName) else onSwapDockSlot(slot) },
                    onLongClick = { onSwapDockSlot(slot) },
                    modifier = if (index == 0) Modifier.focusRequester(firstDock) else Modifier,
                )
            }
            Pill(
                text = "All apps",
                onClick = onAllApps,
                modifier = if (favourites.isEmpty()) Modifier.focusRequester(firstDock) else Modifier,
            )
            Pill(text = "Settings", onClick = onSettings)
        }

        Column(
            modifier = Modifier.align(Alignment.BottomEnd),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (credit != null) {
                BasicText(
                    text = credit,
                    style = TextStyle(color = Color(0xCCFFFFFF), fontSize = 12.sp, shadow = SoftShadow),
                )
            }
            BasicText(
                text = version,
                style = TextStyle(color = Color(0x99FFFFFF), fontSize = 10.sp),
            )
        }
    }

    // Start on the first "Continue watching" card if there is one, otherwise the dock.
    // Also re-applied whenever Home is pressed. Coming back from a details page or a "See more"
    // page, focus goes back to the tile it was opened from; from the wallpaper view, to the top row.
    val shownKeys = buildSet {
        watchlist.take(HOME_LIMIT).forEach { add(watchlistKey(it)) }
        trending.take(HOME_LIMIT).forEach { add(trendingKey(it)) }
        rows.filter { sizeOf(it) > HOME_LIMIT }.forEach { add(seeMoreKey(it)) }
    }
    val backTileShown = returnTo != null && returnTo in shownKeys
    val wantTop = top != null && (returnTo == TOP_KEY || top == RowKind.CONTINUE)
    LaunchedEffect(focusKey, returnTo, backTileShown, wantTop, favourites.isNotEmpty()) {
        runCatching {
            when {
                backTileShown -> backTile.requestFocus()
                wantTop -> topFirst.requestFocus()
                else -> firstDock.requestFocus()
            }
        }
    }
}

/** The big clock and date, top left (also shown in the wallpaper-only view). */
@Composable
fun Clock(now: LocalDateTime, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(
            text = now.format(TimeFormat),
            style = TextStyle(color = Color.White, fontSize = 72.sp, fontWeight = FontWeight.Normal, shadow = SoftShadow),
        )
        BasicText(
            text = now.format(DateFormat),
            style = TextStyle(color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Medium, shadow = SoftShadow),
        )
    }
}

/** A row with its title; on the top row, Up opens the wallpaper-only view. */
@Composable
private fun ContentRow(title: String, isTop: Boolean, onUp: () -> Unit, note: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.upOpens(isTop, onUp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (note == null) {
            RowTitle(title)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                RowTitle(title)
                BasicText(note, style = TextStyle(color = CardText, fontSize = 12.sp, shadow = SoftShadow))
            }
        }
        ScrollingRow(content)
    }
}

/** Catches Up before focus tries to move (there's nothing focusable above the top row). */
private fun Modifier.upOpens(enabled: Boolean, action: () -> Unit): Modifier =
    if (!enabled) this else onPreviewKeyEvent { event ->
        if (event.key == Key.DirectionUp) {
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) action()
            true
        } else {
            false
        }
    }

/** The last tile in a row: opens the full list. */
@Composable
private fun SeeMoreTile(extra: Int, big: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val width = if (big) 192.dp else 136.dp
    val height = if (big) 108.dp else 76.dp
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(if (big) 10.dp else 9.dp), modifier = modifier.size(width, height)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                "See more",
                style = TextStyle(color = Color.White, fontSize = if (big) 16.sp else 14.sp, fontWeight = FontWeight.SemiBold),
            )
            BasicText("+$extra", style = TextStyle(color = CardText, fontSize = 12.sp))
        }
    }
}

@Composable
private fun RowTitle(text: String) {
    BasicText(
        text = text,
        style = TextStyle(color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, shadow = SoftShadow),
    )
}

@Composable
private fun Hint(text: String) {
    BasicText(
        text = text,
        modifier = Modifier
            .background(Glass, RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        style = TextStyle(color = CardText, fontSize = 14.sp),
    )
}

/** A row that scrolls sideways as focus moves along it; extra padding stops the focus zoom being clipped. */
@Composable
private fun ScrollingRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .offset(x = (-8).dp)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        content()
    }
}

/** The large card used by Continue watching and New episodes (and their "See more" pages). */
@Composable
fun BigCard(
    title: String, meta: String, image: String?, fallbackImage: String?, progress: Float?,
    onClick: () -> Unit, modifier: Modifier = Modifier, badge: String? = null, onFocused: () -> Unit = {},
    fill: Boolean = false,
) {
    FocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .onFocusChanged { if (it.isFocused) onFocused() }
            .then(if (fill) Modifier.aspectRatio(16f / 9f) else Modifier.size(192.dp, 108.dp)),
    ) {
        RemoteImage(image, fallbackImage, width = 384, height = 216, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(CardScrim))
        if (badge != null) {
            BasicText(
                text = badge,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Color.White, RoundedCornerShape(50))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                style = TextStyle(color = Color(0xFF05070C), fontSize = 10.sp, fontWeight = FontWeight.Bold),
            )
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            )
            BasicText(
                text = meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = CardText, fontSize = 13.sp),
            )
        }
        if (progress != null) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x33FFFFFF)))
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                    .height(4.dp)
                    .background(Color.White)
            )
        }
    }
}

@Composable
fun CompactTile(
    title: String, meta: String, image: String?, fallbackImage: String?, onClick: () -> Unit,
    onFocused: () -> Unit = {}, modifier: Modifier = Modifier, fill: Boolean = false,
) {
    FocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        modifier = modifier
            .onFocusChanged { if (it.isFocused) onFocused() }
            .then(if (fill) Modifier.aspectRatio(16f / 9f) else Modifier.size(136.dp, 76.dp)),
    ) {
        RemoteImage(image, fallbackImage, width = 300, height = 169, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(CardScrim))
        Column(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 9.dp, bottom = 8.dp),
        ) {
            BasicText(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            )
            BasicText(
                text = meta,
                maxLines = 1,
                style = TextStyle(color = CardText, fontSize = 11.sp),
            )
        }
    }
}

fun watchlistKey(item: WatchlistItem) = "watchlist:${item.imdbId}"
fun trendingKey(item: TrendingItem) = "trending:${item.mediaType}:${item.tmdbId}"
