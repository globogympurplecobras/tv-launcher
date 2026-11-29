package uk.jon.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/** What the background is showing: a saved photo, or (with none available) the drawn landscape. */
private data class Background(val phase: Phase, val photoId: String?, val photo: ImageBitmap?, val credit: String?)

@Composable
fun LauncherApp(resumeTick: Int, homeTick: Int, keyTick: Int, isHome: Boolean, onExit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Keeps the home screen's scroll positions while a details page or All apps is open.
    val homeState = rememberSaveableStateHolder()
    var prefetchJob by remember { mutableStateOf<Job?>(null) }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var showAllApps by remember { mutableStateOf(false) }
    var dockApps by remember { mutableStateOf(Prefs.dockApps(context)) }
    // Which dock slot is being swapped (0-3), or null when not choosing.
    var swapSlot by remember { mutableStateOf<Int?>(null) }
    // The details page being shown (from a watchlist or Trending tile), or null.
    var detail by remember { mutableStateOf<DetailRequest?>(null) }
    // The tile the details page was opened from, so Back puts focus back on it.
    var returnTo by remember { mutableStateOf<String?>(null) }
    val version = remember { AppRepository.versionName(context) }

    // Rows start from what's saved on the device, so they appear instantly (and offline).
    var continueItems by remember { mutableStateOf(Stremio.cached(context)) }
    var trending by remember { mutableStateOf(Tmdb.cachedShown(context)) }
    var watchlist by remember { mutableStateOf(Watchlist.cached(context)) }
    val stremioLinked = remember(keyTick) { Prefs.stremioKey(context) != null }
    val tmdbLinked = remember(keyTick) { Prefs.tmdbKey(context) != null }

    LaunchedEffect(resumeTick) {
        apps = withContext(Dispatchers.IO) { AppRepository.load(context) }
    }
    // Pressing Home always brings you back to the main screen.
    LaunchedEffect(homeTick) {
        showAllApps = false
        swapSlot = null
        detail = null
        returnTo = null
    }

    // Back closes "All apps". On the home screen it does nothing (unless opened as a normal app for testing).
    BackHandler {
        when {
            detail != null -> detail = null
            swapSlot != null -> swapSlot = null
            showAllApps -> showAllApps = false
            !isHome -> onExit()
        }
    }

    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(1000L * (60 - value.second).coerceAtLeast(1))
        }
    }

    // Continue watching: refresh every time you come back to the launcher (e.g. after watching in Stremio).
    LaunchedEffect(resumeTick, keyTick) {
        withContext(Dispatchers.IO) { runCatching { Stremio.refresh(context) }.getOrNull() }
            ?.let { continueItems = it }
    }
    // Watchlist and Trending: refreshed at most every 6 hours (checked hourly), then filtered to titles
    // that have streams in Jon's Stremio add-ons. One after the other, as they share the streams check.
    LaunchedEffect(keyTick, now.hour) {
        withContext(Dispatchers.IO) { runCatching { Watchlist.refreshIfStale(context) }.getOrNull() }
            ?.let { watchlist = it }
        withContext(Dispatchers.IO) {
            val fresh = runCatching { Tmdb.refreshIfStale(context) }.getOrNull()
            val candidates = fresh ?: Tmdb.cached(context).takeIf { Tmdb.cachedShown(context).isEmpty() }
            candidates?.takeIf { it.isNotEmpty() }?.let { list -> runCatching { Tmdb.streamable(context, list) }.getOrNull() }
        }?.let { trending = it }
    }

    val phase = phaseFor(now)
    var background by remember { mutableStateOf(Background(phase, null, null, null)) }

    // Wallpaper: show a saved photo for this time of day straight away, fetch new ones in the
    // background (at most daily), then change photo every 30 minutes. Restarts when the time of
    // day changes or a new Unsplash key arrives.
    LaunchedEffect(phase, keyTick) {
        // Goes through the saved photos in order, remembering where it got to on the device, so a
        // restart carries on from the last photo (kept if it was shown under 30 minutes ago).
        suspend fun showNext(starting: Boolean): Boolean {
            val photos = withContext(Dispatchers.IO) { UnsplashWallpapers.cached(context, phase) }
            if (photos.isEmpty()) {
                if (background.phase != phase) background = Background(phase, null, null, null)
                return false
            }
            val (lastId, lastAt) = Prefs.lastWallpaper(context, phase.name)
            val lastIndex = photos.indexOfFirst { it.id == lastId }
            val keep = starting && lastIndex >= 0 && System.currentTimeMillis() - lastAt < 30L * 60 * 1000
            val pick = if (keep) photos[lastIndex] else photos[(lastIndex + 1).mod(photos.size)]
            val image = withContext(Dispatchers.IO) {
                UnsplashWallpapers.decode(UnsplashWallpapers.photoFile(context, phase, pick))
            } ?: return false
            background = Background(phase, pick.id, image, "Photo by ${pick.author} on Unsplash")
            if (!keep) Prefs.setLastWallpaper(context, phase.name, pick.id)
            withContext(Dispatchers.IO) { UnsplashWallpapers.trackUse(context, phase, pick) }
            return true
        }

        val shown = showNext(starting = true)
        val arrived = withContext(Dispatchers.IO) {
            runCatching { UnsplashWallpapers.refreshIfNeeded(context, phase) }.getOrDefault(false)
        }
        if (arrived && !shown) showNext(starting = true)
        while (true) {
            delay(30L * 60 * 1000)
            withContext(Dispatchers.IO) { runCatching { UnsplashWallpapers.refreshIfNeeded(context, phase) } }
            showNext(starting = false)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(targetState = background, animationSpec = tween(2000), label = "wallpaper") { bg ->
            val photo = bg.photo
            if (photo != null) PhotoWallpaper(photo) else LandscapeWallpaper(bg.phase)
        }
        val slot = swapSlot
        val shownDetail = detail
        if (shownDetail != null) {
            DetailScreen(shownDetail)
        } else if (slot != null) {
            val current = apps.firstOrNull { it.packageName == dockApps[slot] }?.label
            AllAppsScreen(
                title = "Choose an app for dock slot ${slot + 1}",
                subtitle = (if (current != null) "Replaces $current. " else "") + "Press Back to cancel.",
                apps = apps,
                onLaunch = { pkg ->
                    dockApps = Prefs.setDockApp(context, slot, pkg)
                    swapSlot = null
                },
            )
        } else if (showAllApps) {
            AllAppsScreen(
                title = "All apps",
                subtitle = null,
                apps = apps,
                onLaunch = { AppRepository.launch(context, it) },
            )
        } else homeState.SaveableStateProvider("home") {
            HomeScreen(
                now = now,
                apps = apps,
                dockApps = dockApps,
                continueItems = continueItems,
                trending = trending,
                watchlist = watchlist,
                stremioLinked = stremioLinked,
                tmdbLinked = tmdbLinked,
                version = version,
                credit = background.credit,
                focusKey = homeTick,
                returnTo = returnTo,
                onLaunch = { AppRepository.launch(context, it) },
                onContinue = { Stremio.open(context, it) },
                onTrending = { item ->
                    val req = trendingRequest(item)
                    returnTo = req.key
                    detail = req
                },
                onWatchlist = { item ->
                    val req = watchlistRequest(item)
                    returnTo = req.key
                    detail = req
                },
                // Resting on a tile for a moment starts loading its details page in the background.
                onTitleFocused = { req ->
                    prefetchJob?.cancel()
                    prefetchJob = scope.launch {
                        delay(400)
                        withContext(Dispatchers.IO) { Details.prefetch(context, req) }
                    }
                },
                onAllApps = { showAllApps = true },
                onSettings = { AppRepository.openSettings(context) },
                onSwapDockSlot = { swapSlot = it },
            )
        }
    }
}

@Composable
private fun AllAppsScreen(title: String, subtitle: String?, apps: List<AppEntry>, onLaunch: (String) -> Unit) {
    val firstFocus = remember { FocusRequester() }
    val columns = 5

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xB305070C))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 33.dp),
    ) {
        BasicText(
            text = title,
            style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
        )
        if (subtitle != null) {
            Spacer(Modifier.height(6.dp))
            BasicText(subtitle, style = TextStyle(color = Ink, fontSize = 16.sp))
        }
        Spacer(Modifier.height(18.dp))
        if (apps.isEmpty()) {
            BasicText("Loading apps…", style = TextStyle(color = Ink, fontSize = 16.sp))
        }
        apps.chunked(columns).forEachIndexed { rowIndex, row ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                row.forEachIndexed { colIndex, app ->
                    AppTile(
                        app = app,
                        onClick = { onLaunch(app.packageName) },
                        modifier = Modifier
                            .weight(1f)
                            .then(if (rowIndex == 0 && colIndex == 0) Modifier.focusRequester(firstFocus) else Modifier),
                    )
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }

    LaunchedEffect(apps.isNotEmpty()) {
        runCatching { firstFocus.requestFocus() }
    }
}

@Composable
private fun AppTile(app: AppEntry, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.aspectRatio(16f / 9f),
    ) {
        if (app.banner != null) {
            Image(
                bitmap = app.banner,
                contentDescription = app.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(8.dp),
            ) {
                if (app.icon != null) {
                    Image(bitmap = app.icon, contentDescription = null, modifier = Modifier.size(40.dp))
                }
                BasicText(
                    text = app.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                )
            }
        }
    }
}
