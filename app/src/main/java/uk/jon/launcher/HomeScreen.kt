package uk.jon.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
private val CardText = Color(0xFFD5DAE3)
private val CardScrim = Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xD905070C))

// Positions follow design revision 3 (1280×720 mockup = 960×540dp on the TV).
private val ContinueTop = 159.dp   // 256px from top, minus the 33dp top margin
private val DockReserve = 56.dp    // space kept clear above the bottom margin for the dock

@Composable
fun HomeScreen(
    now: LocalDateTime,
    apps: List<AppEntry>,
    dockApps: List<String>,
    continueItems: List<ContinueItem>,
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
    onTrending: (TrendingItem) -> Unit,
    onWatchlist: (WatchlistItem) -> Unit,
    onTitleFocused: (DetailRequest) -> Unit,
    onAllApps: () -> Unit,
    onSettings: () -> Unit,
    onSwapDockSlot: (Int) -> Unit,
) {
    // Slot number goes with each app so a swap replaces the right one (apps not installed are skipped).
    // Each dock slot with its app, or null if that app isn't installed any more (shown as "+ Add app",
    // once the app list has loaded, so the slot can still be filled).
    val favourites = dockApps.mapIndexedNotNull { slot, pkg ->
        val app = apps.firstOrNull { it.packageName == pkg }
        if (app != null || apps.isNotEmpty()) slot to app else null
    }
    val firstContinue = remember { FocusRequester() }
    val firstDock = remember { FocusRequester() }
    val backTile = remember { FocusRequester() }

    // Margins keep everything inside the TV/projector "safe area".
    Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 33.dp, bottom = 36.dp)) {
        Column(Modifier.align(Alignment.TopStart), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(
                text = now.format(TimeFormat),
                style = TextStyle(color = Color.White, fontSize = 72.sp, fontWeight = FontWeight.Normal, shadow = SoftShadow),
            )
            BasicText(
                text = now.format(DateFormat),
                style = TextStyle(color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Medium, shadow = SoftShadow),
            )
        }

        // The rows sit in one column that scrolls as focus moves down (Continue watching, watchlist,
        // trending), between the clock and the dock. Focusing a card scrolls it into view.
        Column(
            modifier = Modifier
                .padding(top = ContinueTop, bottom = DockReserve)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Continue watching (Stremio)
            when {
                continueItems.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RowTitle("Continue watching")
                    ScrollingRow {
                        continueItems.forEachIndexed { index, item ->
                            ContinueCard(
                                item = item,
                                onClick = { onContinue(item) },
                                modifier = if (index == 0) Modifier.focusRequester(firstContinue) else Modifier,
                            )
                        }
                    }
                }
                !stremioLinked -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RowTitle("Continue watching")
                    Hint("Link Stremio from your Mac (scripts/stremio-login.sh) to see what you're part-way through.")
                }
                // Linked but nothing in progress: no row.
            }

            // From your watchlist (Letterboxd via Stremboxd), only films with streams
            if (watchlist.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RowTitle("From your watchlist")
                    ScrollingRow {
                        watchlist.forEach { item ->
                            CompactTile(
                                item.name, item.meta, item.image, item.poster, onClick = { onWatchlist(item) },
                                onFocused = { onTitleFocused(watchlistRequest(item)) },
                                modifier = if (watchlistKey(item) == returnTo) Modifier.focusRequester(backTile) else Modifier,
                            )
                        }
                    }
                }
            }

            // Trending this week (TMDB), only titles with streams
            when {
                trending.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        RowTitle("Trending this week")
                        BasicText(
                            "Data from TMDB",
                            style = TextStyle(color = CardText, fontSize = 12.sp, shadow = SoftShadow),
                        )
                    }
                    ScrollingRow {
                        trending.forEach { item ->
                            CompactTile(
                                item.title, item.meta, item.image, null, onClick = { onTrending(item) },
                                onFocused = { onTitleFocused(trendingRequest(item)) },
                                modifier = if (trendingKey(item) == returnTo) Modifier.focusRequester(backTile) else Modifier,
                            )
                        }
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
            modifier = Modifier.align(Alignment.BottomStart),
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
    // Also re-applied whenever Home is pressed. Coming back from a details page, focus goes
    // back to the tile it was opened from.
    val startOnContinue = continueItems.isNotEmpty()
    val backTileShown = returnTo != null &&
        (watchlist.any { watchlistKey(it) == returnTo } || trending.any { trendingKey(it) == returnTo })
    LaunchedEffect(focusKey, startOnContinue, favourites.isNotEmpty(), backTileShown) {
        runCatching {
            when {
                backTileShown -> backTile.requestFocus()
                startOnContinue -> firstContinue.requestFocus()
                else -> firstDock.requestFocus()
            }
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

@Composable
private fun ContinueCard(item: ContinueItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(10.dp), modifier = modifier.size(192.dp, 108.dp)) {
        RemoteImage(item.image, item.fallbackImage, width = 384, height = 216, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(CardScrim))
        Column(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = item.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            )
            BasicText(
                text = item.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = CardText, fontSize = 13.sp),
            )
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x33FFFFFF)))
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(item.progress.coerceIn(0.02f, 1f))
                .height(4.dp)
                .background(Color.White)
        )
    }
}

@Composable
private fun CompactTile(
    title: String, meta: String, image: String?, fallbackImage: String?, onClick: () -> Unit,
    onFocused: () -> Unit = {}, modifier: Modifier = Modifier,
) {
    FocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        modifier = modifier.onFocusChanged { if (it.isFocused) onFocused() }.size(136.dp, 76.dp),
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
