package uk.jon.launcher

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

val TimeFormat = DateTimeFormatter.ofPattern("HH:mm")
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
    BECAUSE("Because you watched…"),
    NEW_EPISODES("New episodes"),
    WATCHLIST("From your watchlist"),
    POPULAR("Popular on Letterboxd"),
    TRENDING("Trending this week"),
    LIST("Letterboxd list"),
}

/** The fixed rows (Letterboxd lists come and go with what's switched on in Stremboxd). */
val FixedRows = RowKind.entries.filter { it != RowKind.LIST }

/** A home screen row: one of the fixed kinds, or one Letterboxd list (kind LIST + its Stremboxd catalog id). */
data class HomeRow(val kind: RowKind, val listId: String? = null) {
    val key: String get() = if (listId == null) kind.name else "LIST:$listId"

    companion object {
        fun parse(key: String): HomeRow? =
            if (key.startsWith("LIST:")) key.removePrefix("LIST:").takeIf { it.isNotBlank() }?.let { HomeRow(RowKind.LIST, it) }
            else FixedRows.firstOrNull { it.name == key }?.let { HomeRow(it) }
    }
}

/** How many tiles a row shows on the home screen; the rest are behind "See more". */
const val HOME_LIMIT = 12

/** returnTo value meaning "focus the first tile of the top row" (after the wallpaper-only view). */
const val TOP_KEY = "top"

fun seeMoreKey(row: HomeRow) = "more:${row.key}"

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    now: LocalDateTime,
    apps: List<AppEntry>,
    dockApps: List<String>,
    continueItems: List<ContinueItem>,
    newEpisodes: List<NewEpisode>,
    trending: List<TrendingItem>,
    watchlist: List<WatchlistItem>,
    because: BecauseRow?,
    popular: List<WatchlistItem>,
    lists: List<LetterboxdList>,
    rowOrder: List<HomeRow>,
    weather: Weather?,
    night: Boolean,
    stremioLinked: Boolean,
    tmdbLinked: Boolean,
    version: String,
    updateReady: String?,
    credit: String?,
    focusKey: Int,
    jumpTick: Int,
    jumpToDock: Boolean,
    onDockFocusChanged: (Boolean) -> Unit,
    returnTo: String?,
    onLaunch: (String) -> Unit,
    onContinue: (ContinueItem) -> Unit,
    onNewEpisode: (NewEpisode) -> Unit,
    onTrending: (TrendingItem) -> Unit,
    onWatchlist: (WatchlistItem) -> Unit,
    onBecause: (TrendingItem) -> Unit,
    onPopular: (WatchlistItem) -> Unit,
    onList: (LetterboxdList, WatchlistItem) -> Unit,
    onTitleFocused: (DetailRequest) -> Unit,
    onSeeMore: (HomeRow) -> Unit,
    onShowcase: () -> Unit,
    onAllApps: () -> Unit,
    onSearch: () -> Unit,
    onTonight: () -> Unit,
    onSettings: () -> Unit,
    onSwapDockSlot: (Int) -> Unit,
    // TV inputs (HDMI, Freeview…) shown under the apps in the shelf; empty on boxes with none.
    inputs: List<TvSource> = emptyList(),
    onInput: (TvSource) -> Unit = {},
    // Shortcuts to the TV's own settings screens (Picture, Sound…), shown under the inputs on TVs.
    quickSettings: List<QuickSetting> = emptyList(),
    onQuickSetting: (QuickSetting) -> Unit = {},
    // 0..1, read while drawing: the start-up splash slides the rows and dock up and in, and fades the clock in.
    contentAlpha: () -> Float = { 1f },
    clockAlpha: () -> Float = { 1f },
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
    val searchTile = remember { FocusRequester() }
    val tonightTile = remember { FocusRequester() }
    val picked = LocalShortlist.current?.picks?.size ?: 0
    // The dock opens out into a bigger app shelf while it has focus, and the rows fade behind it.
    var dockFocused by remember { mutableStateOf(false) }
    val rowsScroll = rememberScrollState()
    val rowsAlpha by animateFloatAsState(if (dockFocused) 0.35f else 1f, tween(250), label = "rowsAlpha")
    // The collapsed dock is invisible (but still there, so Down from the bottom row reaches it and opens
    // the shelf); the "HOME or BACK for apps" line sits in its place.
    val dockAlpha by animateFloatAsState(if (dockFocused) 1f else 0f, tween(200), label = "dockAlpha")
    DisposableEffect(Unit) { onDispose { onDockFocusChanged(false) } }

    val becauseItems = because?.items ?: emptyList()
    val listsById = lists.associateBy { it.id }
    fun sizeOf(row: HomeRow) = when (row.kind) {
        RowKind.LIST -> listsById[row.listId]?.items?.size ?: 0
        RowKind.CONTINUE -> continueItems.size
        RowKind.BECAUSE -> becauseItems.size
        RowKind.NEW_EPISODES -> newEpisodes.size
        RowKind.WATCHLIST -> watchlist.size
        RowKind.POPULAR -> popular.size
        RowKind.TRENDING -> trending.size
    }
    // Rows in the order chosen in Settings (rows switched off aren't passed in); empty rows are skipped.
    val rows = rowOrder.filter { sizeOf(it) > 0 }
    // Pressing Up on the top row (or on the dock when there are no rows) shows the wallpaper on its own.
    val top = rows.firstOrNull()

    // A tile's focus hooks: first tile of the top row, and the tile to come back to after a details page.
    fun tileMod(row: HomeRow, index: Int, key: String?): Modifier = Modifier
        .then(if (row == top && index == 0) Modifier.focusRequester(topFirst) else Modifier)
        .then(if (key != null && key == returnTo) Modifier.focusRequester(backTile) else Modifier)

    // Margins keep everything inside the TV/projector "safe area".
    Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 33.dp, bottom = 36.dp)) {
        Clock(now, weather, night, Modifier.align(Alignment.TopStart).graphicsLayer { alpha = clockAlpha() })

        // The rows sit in one column between the clock and the dock. It only scrolls when focus moves to
        // another row (that row slides to the top); moving left/right never moves it up or down.
        // Each row shows up to 12, then a "See more" tile.
        val sidewaysSpec = rememberEdgeScrollSpec()
        CompositionLocalProvider(LocalBringIntoViewSpec provides NoAutoScroll) {
        Column(
            modifier = Modifier
                .padding(top = ContinueTop, bottom = DockReserve)
                .fillMaxSize()
                .graphicsLayer {
                    val c = contentAlpha()
                    alpha = rowsAlpha * c
                    translationY = (1f - c) * 24.dp.toPx()
                }
                .verticalScroll(rowsScroll),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            for (row in rowOrder) {
                val kind = row.kind
                when (kind) {
                    // Continue watching (Stremio)
                    RowKind.CONTINUE -> when {
                        continueItems.isNotEmpty() -> ContentRow(kind.title, top == row, onShowcase, rowsScroll, sidewaysSpec) {
                            continueItems.take(HOME_LIMIT).forEachIndexed { index, item ->
                                BigCard(
                                    title = item.name, meta = item.meta, image = item.image, fallbackImage = item.fallbackImage,
                                    progress = item.progress, onClick = { onContinue(item) },
                                    modifier = tileMod(row, index, null),
                                )
                            }
                            if (continueItems.size > HOME_LIMIT) {
                                SeeMoreTile(continueItems.size - HOME_LIMIT, big = true, onClick = { onSeeMore(row) },
                                    modifier = tileMod(row, -1, seeMoreKey(row)))
                            }
                        }
                        !stremioLinked -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            RowTitle("Continue watching")
                            Hint("Link Stremio from your Mac (scripts/stremio-login.sh) to see what you're part-way through.")
                        }
                        // Linked but nothing in progress: no row.
                        else -> Unit
                    }

                    // Because you watched … (TMDB recommendations for the last thing finished), only titles with streams
                    RowKind.BECAUSE -> if (because != null && becauseItems.isNotEmpty()) {
                        ContentRow(because.title, top == row, onShowcase, rowsScroll, sidewaysSpec, note = "Data from TMDB") {
                            becauseItems.take(HOME_LIMIT).forEachIndexed { index, item ->
                                CompactTile(
                                    item.title, item.meta, item.image, null, onClick = { onBecause(item) },
                                    onFocused = { onTitleFocused(becauseRequest(item, because)) }, pick = becauseRequest(item, because),
                                    modifier = tileMod(row, index, becauseKey(item)),
                                )
                            }
                            if (becauseItems.size > HOME_LIMIT) {
                                SeeMoreTile(becauseItems.size - HOME_LIMIT, big = false, onClick = { onSeeMore(row) },
                                    modifier = tileMod(row, -1, seeMoreKey(row)))
                            }
                        }
                    }

                    // New episodes of series being watched in Stremio
                    RowKind.NEW_EPISODES -> if (newEpisodes.isNotEmpty()) {
                        ContentRow(kind.title, top == row, onShowcase, rowsScroll, sidewaysSpec) {
                            newEpisodes.take(HOME_LIMIT).forEachIndexed { index, item ->
                                BigCard(
                                    title = item.name, meta = item.meta, image = item.image, fallbackImage = item.fallbackImage,
                                    progress = null, badge = "NEW", onClick = { onNewEpisode(item) },
                                    modifier = tileMod(row, index, null),
                                )
                            }
                            if (newEpisodes.size > HOME_LIMIT) {
                                SeeMoreTile(newEpisodes.size - HOME_LIMIT, big = true, onClick = { onSeeMore(row) },
                                    modifier = tileMod(row, -1, seeMoreKey(row)))
                            }
                        }
                    }

                    // From your watchlist (Letterboxd via Stremboxd), only films with streams, shuffled
                    RowKind.WATCHLIST -> if (watchlist.isNotEmpty()) {
                        ContentRow(kind.title, top == row, onShowcase, rowsScroll, sidewaysSpec) {
                            watchlist.take(HOME_LIMIT).forEachIndexed { index, item ->
                                CompactTile(
                                    item.name, item.meta, item.image, item.poster, onClick = { onWatchlist(item) },
                                    onFocused = { onTitleFocused(watchlistRequest(item)) }, pick = watchlistRequest(item),
                                    modifier = tileMod(row, index, watchlistKey(item)),
                                )
                            }
                            if (watchlist.size > HOME_LIMIT) {
                                SeeMoreTile(watchlist.size - HOME_LIMIT, big = false, onClick = { onSeeMore(row) },
                                    modifier = tileMod(row, -1, seeMoreKey(row)))
                            }
                        }
                    }

                    // Popular on Letterboxd this week (via Stremboxd), only films with streams
                    RowKind.POPULAR -> if (popular.isNotEmpty()) {
                        ContentRow(kind.title, top == row, onShowcase, rowsScroll, sidewaysSpec) {
                            popular.take(HOME_LIMIT).forEachIndexed { index, item ->
                                CompactTile(
                                    item.name, item.meta, item.image, item.poster, onClick = { onPopular(item) },
                                    onFocused = { onTitleFocused(popularRequest(item)) }, pick = popularRequest(item),
                                    modifier = tileMod(row, index, popularKey(item)),
                                )
                            }
                            if (popular.size > HOME_LIMIT) {
                                SeeMoreTile(popular.size - HOME_LIMIT, big = false, onClick = { onSeeMore(row) },
                                    modifier = tileMod(row, -1, seeMoreKey(row)))
                            }
                        }
                    }

                    // A Letterboxd list (Top 250 or a custom list from Stremboxd), in the list's order, only films with streams
                    RowKind.LIST -> listsById[row.listId]?.takeIf { it.items.isNotEmpty() }?.let { list ->
                        ContentRow(list.name, top == row, onShowcase, rowsScroll, sidewaysSpec, note = list.note) {
                            list.items.take(HOME_LIMIT).forEachIndexed { index, item ->
                                CompactTile(
                                    item.name, item.meta, item.image, item.poster, onClick = { onList(list, item) },
                                    onFocused = { onTitleFocused(listRequest(list, item)) }, pick = listRequest(list, item),
                                    modifier = tileMod(row, index, listKey(list, item)),
                                )
                            }
                            if (list.items.size > HOME_LIMIT) {
                                SeeMoreTile(list.items.size - HOME_LIMIT, big = false, onClick = { onSeeMore(row) },
                                    modifier = tileMod(row, -1, seeMoreKey(row)))
                            }
                        }
                    }

                    // Trending this week (TMDB), rated 6.5+ and only titles with streams
                    RowKind.TRENDING -> when {
                        trending.isNotEmpty() -> ContentRow(kind.title, top == row, onShowcase, rowsScroll, sidewaysSpec, note = "Data from TMDB") {
                            trending.take(HOME_LIMIT).forEachIndexed { index, item ->
                                CompactTile(
                                    item.title, item.meta, item.image, null, onClick = { onTrending(item) },
                                    onFocused = { onTitleFocused(trendingRequest(item)) }, pick = trendingRequest(item),
                                    modifier = tileMod(row, index, trendingKey(item)),
                                )
                            }
                            if (trending.size > HOME_LIMIT) {
                                SeeMoreTile(trending.size - HOME_LIMIT, big = false, onClick = { onSeeMore(row) },
                                    modifier = tileMod(row, -1, seeMoreKey(row)))
                            }
                        }
                        !tmdbLinked -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            RowTitle("Trending this week")
                            Hint("Add your free TMDB key to keys/api-keys.txt and run scripts/set-keys.sh.")
                        }
                        else -> Unit
                    }
                }
            }
        }
        }

        // App dock. While it has focus it opens out into the app shelf: bigger tiles on a glass panel.
        if (!dockFocused) {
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
                if (picked > 0) {
                    BasicText(
                        text = "$picked of $MAX_PICKS picked · Apps → Tonight",
                        modifier = Modifier
                            .background(Glass, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        style = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    )
                }
                if (updateReady != null) {
                    // A newer launcher is on the update site (Settings → Updates installs it).
                    BasicText(
                        text = "Update $updateReady ready · Apps → Settings",
                        modifier = Modifier
                            .background(Glass, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        style = TextStyle(color = UpdateAmber, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    )
                }
                BasicText(
                    text = version,
                    style = TextStyle(color = Color(0x99FFFFFF), fontSize = 10.sp),
                )
            }
        }

        AppsHint(
            Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = 6.dp)
                .graphicsLayer { alpha = (1f - dockAlpha) * contentAlpha() }
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .graphicsLayer {
                    val c = contentAlpha()
                    alpha = dockAlpha * c
                    translationY = (1f - c) * 24.dp.toPx()
                }
                .then(
                    if (dockFocused) Modifier
                        .offset(x = (-12).dp, y = 14.dp)
                        .background(ShelfGlass, RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                    else Modifier
                )
                .onFocusChanged {
                    if (it.hasFocus != dockFocused) {
                        dockFocused = it.hasFocus
                        onDockFocusChanged(it.hasFocus)
                    }
                }
                .upOpens(top == null, onShowcase),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (dockFocused) {
                Row(
                    modifier = Modifier.width(ShelfWidth).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText("Apps", style = TextStyle(color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
                    if (top != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            KeyChip("BACK")
                            BasicText("back to the top row", style = TextStyle(color = CardText, fontSize = 13.sp))
                        }
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (dockFocused) ShelfGap else 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                favourites.forEachIndexed { index, (slot, app) ->
                    DockItem(
                        expanded = dockFocused,
                        label = app?.label ?: "+ Add app",
                        app = app,
                        glyph = if (app == null) DockGlyph.ADD else null,
                        onClick = { if (app != null) onLaunch(app.packageName) else onSwapDockSlot(slot) },
                        onLongClick = { onSwapDockSlot(slot) },
                        modifier = if (index == 0) Modifier.focusRequester(firstDock) else Modifier,
                    )
                }
                DockItem(
                    expanded = dockFocused,
                    label = if (picked > 0) "Tonight ($picked)" else "Tonight",
                    app = null,
                    glyph = DockGlyph.TONIGHT,
                    onClick = onTonight,
                    modifier = Modifier.focusRequester(tonightTile),
                )
                DockItem(
                    expanded = dockFocused,
                    label = "Search",
                    app = null,
                    glyph = DockGlyph.SEARCH,
                    onClick = onSearch,
                    modifier = Modifier.focusRequester(searchTile)
                        .then(if (favourites.isEmpty()) Modifier.focusRequester(firstDock) else Modifier),
                )
                DockItem(
                    expanded = dockFocused,
                    label = "All apps",
                    app = null,
                    glyph = DockGlyph.ALL_APPS,
                    onClick = onAllApps,
                )
                DockItem(
                    expanded = dockFocused,
                    label = "Settings",
                    app = null,
                    glyph = DockGlyph.SETTINGS,
                    onClick = onSettings,
                    badge = updateReady != null,
                )
            }
            if (dockFocused && inputs.isNotEmpty()) {
                BasicText(
                    "Live TV & inputs",
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                    style = TextStyle(color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(ShelfGap), verticalAlignment = Alignment.CenterVertically) {
                    inputs.take(7).forEach { source ->
                        DockItem(
                            expanded = true,
                            label = source.label,
                            app = null,
                            glyph = if (source.isTuner) null else DockGlyph.INPUT,
                            liveTv = source.isTuner,
                            onClick = { onInput(source) },
                        )
                    }
                }
                if (quickSettings.isNotEmpty()) {
                    BasicText(
                        "Picture & sound",
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        style = TextStyle(color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(ShelfGap), verticalAlignment = Alignment.CenterVertically) {
                        quickSettings.take(7).forEach { q ->
                            DockItem(
                                expanded = true,
                                label = q.label,
                                app = null,
                                glyph = null,
                                quickIcon = q.icon,
                                onClick = { onQuickSetting(q) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Home again, or Back on the home screen: jump to the dock, or from the dock back to the top row.
    LaunchedEffect(jumpTick) {
        if (jumpTick > 0) runCatching {
            if (jumpToDock || top == null) firstDock.requestFocus() else topFirst.requestFocus()
        }
    }

    // Start on the first "Continue watching" card if there is one, otherwise the dock.
    // Also re-applied whenever Home is pressed. Coming back from a details page or a "See more"
    // page, focus goes back to the tile it was opened from; from the wallpaper view, to the top row.
    val shownKeys = buildSet {
        watchlist.take(HOME_LIMIT).forEach { add(watchlistKey(it)) }
        trending.take(HOME_LIMIT).forEach { add(trendingKey(it)) }
        becauseItems.take(HOME_LIMIT).forEach { add(becauseKey(it)) }
        popular.take(HOME_LIMIT).forEach { add(popularKey(it)) }
        lists.forEach { list -> list.items.take(HOME_LIMIT).forEach { add(listKey(list, it)) } }
        rows.filter { sizeOf(it) > HOME_LIMIT }.forEach { add(seeMoreKey(it)) }
    }
    val backTileShown = returnTo != null && returnTo in shownKeys
    val wantTop = top != null && (returnTo == TOP_KEY || top.kind == RowKind.CONTINUE)
    LaunchedEffect(focusKey, returnTo, backTileShown, wantTop, favourites.isNotEmpty()) {
        runCatching {
            when {
                returnTo == SEARCH_KEY -> searchTile.requestFocus()
                returnTo == TONIGHT_KEY -> tonightTile.requestFocus()
                backTileShown -> backTile.requestFocus()
                wantTop -> topFirst.requestFocus()
                else -> firstDock.requestFocus()
            }
        }
    }
}

/**
 * The big clock and date, top left (also shown in the wallpaper-only view), with the weather beside the time.
 * [dim] = night mode (softer white).
 */
@Composable
fun Clock(now: LocalDateTime, weather: Weather?, dim: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                text = now.format(TimeFormat),
                style = TextStyle(color = if (dim) Color(0xB8FFFFFF) else Color.White, fontSize = 72.sp, fontWeight = FontWeight.Normal, shadow = SoftShadow),
            )
            if (weather != null) WeatherBadge(weather, dim, Modifier.padding(start = 28.dp, top = 6.dp))
        }
        BasicText(
            text = now.format(DateFormat),
            style = TextStyle(color = if (dim) Color(0xA6F1F3F7) else Ink, fontSize = 18.sp, fontWeight = FontWeight.Medium, shadow = SoftShadow),
        )
    }
}

/**
 * Sideways scrolling inside a row (0.1.18). Android TV's default keeps the focused tile at a fixed
 * point about a third of the way in, so every move between rows slid the new row sideways to line the
 * tile up. Now a row only scrolls when the tile is partly off screen, just far enough to show it plus
 * a little of the next one ([margin]); a fully visible tile never moves the row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberEdgeScrollSpec(): BringIntoViewSpec {
    val margin = with(LocalDensity.current) { 40.dp.toPx() }
    return remember(margin) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val end = offset + size
                return when {
                    offset >= 0f && end <= containerSize -> 0f                       // already fully visible
                    size >= containerSize -> offset                                   // bigger than the row: line up its start
                    offset < 0f -> offset - margin.coerceAtMost(containerSize - size) // off the left: scroll back
                    else -> end - containerSize + margin.coerceAtMost(containerSize - size) // off the right
                }
            }
        }
    }
}

/** Stops the rows column scrolling by itself when a tile gets focus (ContentRow scrolls it instead). */
@OptIn(ExperimentalFoundationApi::class)
private val NoAutoScroll = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * A row with its title; on the top row, Up opens the wallpaper-only view. When focus comes into the row
 * from elsewhere, the rows column slides it to the top; moving along the row doesn't move the column.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContentRow(
    title: String,
    isTop: Boolean,
    onUp: () -> Unit,
    scroll: ScrollState,
    sidewaysSpec: BringIntoViewSpec,
    note: String? = null,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Where this row sits in the column (not state: reading it shouldn't redraw anything).
    val top = remember { FloatArray(1) }
    Column(
        Modifier
            .onPlaced { top[0] = it.positionInParent().y }
            .onFocusChanged { if (it.hasFocus) scope.launch { scroll.animateScrollTo(top[0].roundToInt()) } }
            .upOpens(isTop, onUp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (note == null) {
            RowTitle(title)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                RowTitle(title)
                BasicText(note, style = TextStyle(color = CardText, fontSize = 12.sp, shadow = SoftShadow))
            }
        }
        // Sideways scrolling inside the row works as normal.
        CompositionLocalProvider(LocalBringIntoViewSpec provides sidewaysSpec) {
            ScrollingRow(content)
        }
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
    // What holding OK (or the Menu button) adds to Tonight's shortlist, or null when it can't be picked.
    pick: DetailRequest? = null,
) {
    val tonight = LocalShortlist.current
    val number = if (pick != null) tonight?.numberOf(pick) else null
    FocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        modifier = modifier
            .onFocusChanged { if (it.isFocused) onFocused() }
            .then(if (fill) Modifier.aspectRatio(16f / 9f) else Modifier.size(136.dp, 76.dp)),
        onLongClick = if (pick != null && tonight != null) ({ tonight.toggle(pick) }) else null,
    ) {
        RemoteImage(image, fallbackImage, width = 300, height = 169, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(CardScrim))
        // Picked for tonight: its place in the shortlist.
        if (number != null) Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).background(Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            BasicText("$number", style = TextStyle(color = Color(0xFF05070C), fontSize = 12.sp, fontWeight = FontWeight.Bold))
        }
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
fun becauseKey(item: TrendingItem) = "because:${item.mediaType}:${item.tmdbId}"
fun popularKey(item: WatchlistItem) = "popular:${item.imdbId}"
fun listKey(list: LetterboxdList, item: WatchlistItem) = "list:${list.id}:${item.imdbId}"

// A dark glass panel behind the app shelf.
private val ShelfGlass = Color(0xC7080A10)
// Eight shelf tiles of 96dp with 10dp gaps (four apps, Tonight, Search, All apps, Settings).
private val ShelfTileWidth = 96.dp
private val ShelfTileHeight = 58.dp
private val ShelfGap = 10.dp
private val ShelfWidth = 838.dp

private enum class DockGlyph { ADD, TONIGHT, SEARCH, ALL_APPS, SETTINGS, INPUT }

/**
 * One dock item. Collapsed it's a pill with the app's name; in the opened-out shelf it's a bigger tile
 * with the app's TV banner (or its icon and name). The same item is reused either way, so focus stays put.
 */
@Composable
private fun DockItem(
    expanded: Boolean,
    label: String,
    app: AppEntry?,
    glyph: DockGlyph?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    badge: Boolean = false,
    quickIcon: QuickIcon? = null,
    liveTv: Boolean = false,
) {
    FocusSurface(
        onClick = onClick,
        shape = if (expanded) RoundedCornerShape(12.dp) else RoundedCornerShape(50),
        modifier = modifier.then(if (expanded) Modifier.size(ShelfTileWidth, ShelfTileHeight) else Modifier),
        background = if (expanded) Color(0x26FFFFFF) else Glass,
        onLongClick = onLongClick,
    ) {
        val banner = app?.banner
        when {
            !expanded -> BasicText(
                text = label,
                modifier = Modifier.padding(horizontal = 17.dp, vertical = 10.dp),
                style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium),
            )
            // The same picture as Simple TV's Live TV tile.
            liveTv -> Image(
                bitmap = ImageBitmap.imageResource(R.drawable.live_tv),
                contentDescription = label,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
                modifier = Modifier.fillMaxSize(),
            )
            banner != null -> Image(
                bitmap = banner,
                contentDescription = label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            else -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(6.dp),
            ) {
                val icon = app?.icon
                if (icon != null) {
                    Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(28.dp))
                } else if (quickIcon != null) {
                    QuickGlyph(quickIcon)
                } else if (glyph != null) {
                    Box {
                        GlyphIcon(glyph)
                        // Gold dot: an update is ready (Settings → Updates).
                        if (badge) Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 6.dp, y = (-4).dp)
                                .size(9.dp)
                                .background(UpdateAmber, CircleShape)
                        )
                    }
                }
                BasicText(
                    text = label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                )
            }
        }
    }
}

/** Small drawn icons for the shelf tiles that aren't apps. */
@Composable
private fun GlyphIcon(glyph: DockGlyph) {
    when (glyph) {
        DockGlyph.ALL_APPS -> Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(2) { Box(Modifier.size(10.dp).background(Color.White, RoundedCornerShape(3.dp))) }
                }
            }
        }
        DockGlyph.SETTINGS -> Box(
            Modifier.size(22.dp).border(3.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(6.dp).background(Color.White, CircleShape))
        }
        DockGlyph.SEARCH -> SearchGlyph(size = 22.dp)
        // Three doors, the middle one open wider.
        DockGlyph.TONIGHT -> Row(horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
            Box(Modifier.size(5.dp, 20.dp).background(Color(0xB3FFFFFF), RoundedCornerShape(1.5.dp)))
            Box(Modifier.size(13.dp, 20.dp).background(Color.White, RoundedCornerShape(1.5.dp)))
            Box(Modifier.size(5.dp, 20.dp).background(Color(0xB3FFFFFF), RoundedCornerShape(1.5.dp)))
        }
        // A small screen outline with a plug line under it.
        DockGlyph.INPUT -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.size(26.dp, 17.dp).border(2.5.dp, Color.White, RoundedCornerShape(3.dp)))
            Box(Modifier.size(10.dp, 2.5.dp).background(Color.White, RoundedCornerShape(1.dp)))
        }
        DockGlyph.ADD -> BasicText("+", style = TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium))
    }
}

/** A remote button name in an outlined pill, e.g. HOME or BACK. */
@Composable
private fun KeyChip(text: String) {
    BasicText(
        text = text,
        modifier = Modifier
            .border(1.dp, Color(0xB3FFFFFF), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        style = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
    )
}

/** "HOME or BACK for apps", shown where the dock sits while it's closed. */
@Composable
private fun AppsHint(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Glass, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyChip("HOME")
        BasicText("or", style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium))
        KeyChip("BACK")
        BasicText("for apps", style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium))
    }
}
