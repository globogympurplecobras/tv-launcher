package uk.jon.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.input.key.onPreviewKeyEvent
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
import androidx.compose.runtime.key
import androidx.lifecycle.Lifecycle
import androidx.activity.ComponentActivity
import android.os.SystemClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/** What the background is showing: a saved photo, or (with none available) the drawn landscape. */
private data class Background(val phase: Phase, val photoId: String?, val photo: ImageBitmap?, val credit: String?)

@Composable
fun LauncherApp(resumeTick: Int, homeTick: Int, homeAgain: Boolean, keyTick: Int, isHome: Boolean, onExit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Keeps the home screen's scroll positions while a details page or All apps is open.
    val homeState = rememberSaveableStateHolder()
    // Not state: changing it on every focus move mustn't redraw the whole screen.
    val prefetchJob = remember { arrayOfNulls<Job>(1) }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var showAllApps by remember { mutableStateOf(false) }
    var dockApps by remember { mutableStateOf(Prefs.dockApps(context)) }
    // Which dock slot is being swapped (0-3), or null when not choosing.
    var swapSlot by remember { mutableStateOf<Int?>(null) }
    // The details page being shown (from a watchlist or Trending tile), or null.
    var detail by remember { mutableStateOf<DetailRequest?>(null) }
    // The tile the details page was opened from, so Back puts focus back on it.
    var returnTo by remember { mutableStateOf<String?>(null) }
    // The wallpaper on its own (Up from the top row); Left/Right change the photo.
    var showcase by remember { mutableStateOf(false) }
    // The "See more" page being shown, or null.
    var moreRow by remember { mutableStateOf<HomeRow?>(null) }
    // The launcher's own settings page (Settings in the app shelf).
    var showSettings by remember { mutableStateOf(false) }
    // Search (the Search tile in the app shelf). The query and results stay while the launcher is open.
    var showSearch by remember { mutableStateOf(false) }
    // Tonight: the shortlist, and whether its screen is open (it can sit on top of a details page).
    val shortlist = remember { Shortlist(context) }
    var showTonight by remember { mutableStateOf(false) }
    shortlist.open = { showTonight = true }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<TrendingItem>>(emptyList()) }
    var searchState by remember { mutableStateOf(SearchState.IDLE) }
    var nightMode by remember { mutableStateOf(Prefs.nightMode(context)) }
    var wallpaperTheme by remember { mutableStateOf(Prefs.wallpaperTheme(context)) }
    var rowsOff by remember { mutableStateOf(Prefs.rowsOff(context)) }
    var weather by remember { mutableStateOf(WeatherService.cached(context)) }
    val version = remember { AppRepository.versionName(context) }
    // Whether focus is on the dock (it then opens out into the app shelf).
    var dockFocused by remember { mutableStateOf(false) }
    // Bumped to put focus back where the home screen normally starts.
    var focusTick by remember { mutableIntStateOf(0) }
    // Bumped to jump between the rows and the dock (Home again, or Back on the home screen).
    var jumpTick by remember { mutableIntStateOf(0) }
    var jumpToDock by remember { mutableStateOf(true) }
    val latestHomeAgain by rememberUpdatedState(homeAgain)

    // Rows start from what's saved on the device, so they appear instantly (and offline).
    var continueItems by remember { mutableStateOf(Stremio.cached(context)) }
    var trending by remember { mutableStateOf(Tmdb.cachedShown(context)) }
    var watchlistPool by remember { mutableStateOf(Watchlist.cached(context)) }
    var newEpisodes by remember { mutableStateOf(NewEpisodes.load(context, network = false)) }
    var because by remember { mutableStateOf(BecauseYouWatched.cached(context)) }
    var popular by remember { mutableStateOf(LetterboxdPopular.cached(context)) }
    var lists by remember { mutableStateOf(LetterboxdLists.cached(context)) }
    var listsRefreshing by remember { mutableStateOf(false) }
    // Row order depends on which Letterboxd lists exist; bumped when it's changed in Settings.
    var orderTick by remember { mutableIntStateOf(0) }
    val rowOrder = remember(lists, orderTick) { Prefs.rowOrder(context, lists.map { it.id }) }
    // The watchlist is shown in a random order, reshuffled every 3 hours and when the launcher is
    // reopened after an hour or more away.
    var shuffleSeed by remember { mutableIntStateOf(0) }
    var shuffledAt by remember { mutableStateOf(System.currentTimeMillis()) }
    val watchlist = remember(watchlistPool, shuffleSeed) { watchlistPool.shuffled() }
    val stremioLinked = remember(keyTick) { Prefs.stremioKey(context) != null }
    val tmdbLinked = remember(keyTick) { Prefs.tmdbKey(context) != null }

    // TV inputs (TCL: HDMI 1–3, Freeview) and screen mirroring's on/off state; read again on every return,
    // e.g. after switching mirroring on or off on Android's app info page.
    var inputs by remember { mutableStateOf<List<TvSource>>(emptyList()) }
    var mirroring by remember { mutableStateOf<Boolean?>(null) }
    var quickSettings by remember { mutableStateOf<List<QuickSetting>>(emptyList()) }
    // Apps installed or removed while the launcher is open (from the Mac, or remotely from the Play Store).
    var appsTick by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                appsTick++
            }
        }
        val changes = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        context.registerReceiver(receiver, changes)
        onDispose { context.unregisterReceiver(receiver) }
    }
    LaunchedEffect(appsTick) {
        if (appsTick == 0) return@LaunchedEffect
        delay(700)   // an app update sends "removed" then "added"; read the list once, after both
        apps = withContext(Dispatchers.IO) { AppRepository.load(context) }
    }
    LaunchedEffect(resumeTick) {
        apps = withContext(Dispatchers.IO) { AppRepository.load(context) }
        inputs = withContext(Dispatchers.IO) { TvInputs.load(context) }
        // The Picture & sound row only on TVs (devices with inputs); boxes keep the Settings tile alone.
        quickSettings = if (inputs.isEmpty()) emptyList() else withContext(Dispatchers.IO) { QuickSettings.load(context) }
        mirroring = withContext(Dispatchers.IO) { TvInputs.mirroringEnabled(context) }
    }
    // Nothing open on top of the home screen (no details page, grid, picker or wallpaper view).
    fun plainHome() = !showAllApps && swapSlot == null && detail == null && !showcase && moreRow == null && !showSettings && !showSearch && !showTonight

    // From the rows, jump to the dock; from the dock, back to the top row.
    fun toggleDock() {
        jumpToDock = !dockFocused
        jumpTick++
    }

    // Pressing Home always brings you back to the main screen. Pressing it again while already
    // there jumps between the rows and the dock.
    LaunchedEffect(homeTick) {
        val again = homeTick > 0 && latestHomeAgain && plainHome()
        showAllApps = false
        swapSlot = null
        detail = null
        returnTo = null
        showcase = false
        moreRow = null
        showSettings = false
        showSearch = false
        showTonight = false
        if (again) toggleDock() else focusTick++
    }

    // Back closes whatever is open. On the home screen it jumps between the rows and the dock
    // (opened as a normal app for testing, Back on the dock closes the launcher).
    BackHandler {
        when {
            showcase -> {
                showcase = false
                returnTo = TOP_KEY
            }
            detail != null -> detail = null
            moreRow != null -> {
                returnTo = moreRow?.let { seeMoreKey(it) }
                moreRow = null
            }
            swapSlot != null -> swapSlot = null
            showAllApps -> showAllApps = false
            showSettings -> showSettings = false
            showSearch -> {
                showSearch = false
                returnTo = SEARCH_KEY
            }
            !isHome && dockFocused -> onExit()
            else -> toggleDock()
        }
    }

    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(1000L * (60 - value.second).coerceAtLeast(1))
        }
    }

    // Continue watching: refresh every time you come back to the launcher (e.g. after watching in Stremio).
    // New episodes are worked out from the same library straight after.
    LaunchedEffect(resumeTick, keyTick) {
        withContext(Dispatchers.IO) { runCatching { Stremio.refresh(context) }.getOrNull() }
            ?.let { continueItems = it }
        withContext(Dispatchers.IO) { runCatching { NewEpisodes.load(context, network = true) }.getOrNull() }
            ?.let { newEpisodes = it }
        // Because you watched …: worked out again when something new has been finished (or daily).
        withContext(Dispatchers.IO) { runCatching { BecauseYouWatched.refreshIfNeeded(context) }.getOrNull() }
            ?.let { because = it.takeIf { row -> row.items.isNotEmpty() } }
    }
    // Self-update: shows a saved "update ready" at once, then asks tv.buildlog.fyi at most every 6 hours.
    LaunchedEffect(resumeTick, now.hour) {
        Updater.start(context)
        withContext(Dispatchers.IO) { runCatching { Updater.check(context, force = false) } }
    }
    // Weather: every 30 minutes (the saved reading shows straight away).
    LaunchedEffect(keyTick, now.hour, now.minute / 30) {
        withContext(Dispatchers.IO) { runCatching { WeatherService.refreshIfStale(context) }.getOrNull() }
            ?.let { weather = it }
        if (weather != null && System.currentTimeMillis() - (weather?.fetchedAt ?: 0L) > 3L * 60 * 60 * 1000) weather = null
    }
    // Watchlist and Trending: refreshed at most every 6 hours (checked hourly), then filtered to titles
    // that have streams in Jon's Stremio add-ons. One after the other, as they share the streams check.
    LaunchedEffect(keyTick, now.hour) {
        withContext(Dispatchers.IO) { runCatching { Watchlist.refreshIfStale(context) }.getOrNull() }
            ?.let { watchlistPool = it }
        withContext(Dispatchers.IO) {
            val fresh = runCatching { Tmdb.refreshIfStale(context) }.getOrNull()
            val candidates = fresh ?: Tmdb.cached(context).takeIf { Tmdb.cachedShown(context).isEmpty() }
            candidates?.takeIf { it.isNotEmpty() }?.let { list -> runCatching { Tmdb.streamable(context, list) }.getOrNull() }
        }?.let { trending = it }
        withContext(Dispatchers.IO) { runCatching { LetterboxdPopular.refreshIfStale(context) }.getOrNull() }
            ?.let { popular = it }
        // Letterboxd lists (Top 250 + custom lists from Stremboxd): every 12 hours, or when lists change.
        withContext(Dispatchers.IO) { runCatching { LetterboxdLists.refreshIfStale(context) }.getOrNull() }
            ?.let { lists = it }
    }

    // Tonight: get each picked title's pictures, scores and genres as soon as it's picked, so the doors open full.
    LaunchedEffect(shortlist.picks.map { it.key }, showTonight, keyTick) {
        shortlist.picks.forEach { req ->
            if (req.key in shortlist.info && req.key in shortlist.focal) return@forEach
            val found = shortlist.info[req.key]
                ?: withContext(Dispatchers.IO) { runCatching { TonightData.load(context, req) }.getOrNull() }?.also { shortlist.loaded(req, it) }
                ?: return@forEach
            val picture = found.details.backdrop?.let { Images.load(context, it, 1280, 720) } ?: return@forEach
            shortlist.focal[req.key] = withContext(Dispatchers.Default) { PictureFocus.find(picture) }
        }
    }
    LaunchedEffect(resumeTick, now.hour) { shortlist.dropIfOld() }

    // Lists sent from Multi-Story: asked for only while the launcher is on screen, every 15 seconds at first and
    // every minute after ten. A TV that isn't linked only asks while it's showing its code.
    LaunchedEffect(resumeTick, showTonight, showSettings, TvLink.linked) {
        TvLink.start(context)
        val from = SystemClock.elapsedRealtime()
        while ((context as? ComponentActivity)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false) {
            val sent = withContext(Dispatchers.IO) { runCatching { TvLink.check(context) }.getOrNull() }
            if (sent != null) {
                // Only just sent, and nothing else going on here: straight to the doors.
                val open = sent.age < 120 && plainHome()
                shortlist.receive(sent)
                if (open) {
                    returnTo = null
                    showTonight = true
                }
            }
            if (TvLink.linked != true && !showTonight && !showSettings) break
            delay(
                when {
                    showTonight || TvLink.linked != true -> 6_000L
                    SystemClock.elapsedRealtime() - from < 10 * 60_000L -> 15_000L
                    else -> 60_000L
                }
            )
        }
    }

    // Search as you type: waits for a short pause in typing, then asks TMDB.
    LaunchedEffect(searchQuery, keyTick) {
        val q = searchQuery.trim()
        if (q.length < 2) {
            searchResults = emptyList()
            searchState = SearchState.IDLE
            return@LaunchedEffect
        }
        Search.peek(q)?.let {
            searchResults = it
            searchState = SearchState.DONE
            return@LaunchedEffect
        }
        searchState = SearchState.SEARCHING
        delay(450)
        if (Prefs.tmdbKey(context) == null) {
            searchState = SearchState.NO_KEY
            return@LaunchedEffect
        }
        val found = withContext(Dispatchers.IO) { runCatching { Search.run(context, q) }.getOrNull() }
        if (found == null) searchState = SearchState.FAILED else {
            searchResults = found
            searchState = SearchState.DONE
        }
    }

    LaunchedEffect(resumeTick, now.hour / 3) {
        if (System.currentTimeMillis() - shuffledAt > 60L * 60 * 1000) {
            shuffledAt = System.currentTimeMillis()
            shuffleSeed++
        }
    }

    val phase = phaseFor(now)
    // Which photo set the theme wants today (Seasonal auto switches on 1 December and back on 1 January).
    val wantedSet = wallpaperTheme.setFor(now.toLocalDate())
    val latestWantedSet by rememberUpdatedState(wantedSet)
    var background by remember { mutableStateOf(Background(phase, null, null, null)) }
    // Crossfade length: slow for the automatic change, quick when changed with the remote.
    var fadeMs by remember { mutableIntStateOf(2000) }
    // Bumped when the photo is changed with the remote, so the 30-minute timer starts again.
    var wallpaperTick by remember { mutableIntStateOf(0) }
    var changeJob by remember { mutableStateOf<Job?>(null) }

    // Shows the photo [delta] steps along this time of day's shuffled order (remembered on the
    // device). When [starting], keeps the last photo if it was shown under 30 minutes ago, so a
    // restart carries on where it was.
    suspend fun showPhoto(p: Phase, delta: Int, starting: Boolean, fade: Int): Boolean {
        val set = withContext(Dispatchers.IO) { UnsplashWallpapers.shownSet(context, latestWantedSet, p) }
        val photos = withContext(Dispatchers.IO) { UnsplashWallpapers.cached(context, set, p) }
        if (photos.isEmpty()) {
            if (background.phase != p) background = Background(p, null, null, null)
            return false
        }
        val (lastId, lastAt) = Prefs.lastWallpaper(context, set.key(p))
        val last = photos.firstOrNull { it.id == lastId }
        val keep = starting && last != null && System.currentTimeMillis() - lastAt < 30L * 60 * 1000
        val pick = if (keep && last != null) last else withContext(Dispatchers.IO) {
            UnsplashWallpapers.step(context, set, p, photos, lastId, delta)
        }
        if (background.photoId == pick.id && background.photo != null) return true
        val image = withContext(Dispatchers.IO) {
            UnsplashWallpapers.decode(UnsplashWallpapers.photoFile(context, set, p, pick))
        } ?: return false
        fadeMs = fade
        background = Background(p, pick.id, image, "Photo by ${pick.author} on Unsplash")
        if (!keep) Prefs.setLastWallpaper(context, set.key(p), pick.id)
        withContext(Dispatchers.IO) { UnsplashWallpapers.trackUse(context, set, p, pick) }
        return true
    }

    // Left/Right in the wallpaper view (ignored while the previous change is still loading).
    fun changePhoto(delta: Int) {
        if (changeJob?.isActive == true) return
        changeJob = scope.launch {
            if (showPhoto(phaseFor(LocalDateTime.now()), delta, starting = false, fade = 600)) wallpaperTick++
        }
    }

    // Wallpaper: show a saved photo for this time of day straight away, fetch new ones in the
    // background, then change photo every 30 minutes. Restarts when the time of day changes, a new
    // Unsplash key arrives or the photo is changed with the remote.
    // A theme change (or Seasonal switching over) also restarts it: the new set shows at once if it has
    // photos, otherwise Landscapes stays up until the first festive photos have downloaded.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { UnsplashWallpapers.dropOldFestive(context) } }
    LaunchedEffect(phase, keyTick, wallpaperTick, wantedSet) {
        val shown = showPhoto(phase, 1, starting = true, fade = 2000)
        val showingWanted = withContext(Dispatchers.IO) { UnsplashWallpapers.shownSet(context, wantedSet, phase) == wantedSet }
        val arrived = withContext(Dispatchers.IO) { UnsplashWallpapers.topUp(context, wantedSet, phase) }
        var waitingForWanted = !showingWanted || !shown
        if (arrived && waitingForWanted) {
            showPhoto(phase, 1, starting = false, fade = 2000)
            waitingForWanted = false
        }
        // Checks for new photos every 5 minutes (a failed top-up, e.g. Wi-Fi still reconnecting after
        // standby, is retried then instead of half an hour later) and changes photo every 30 minutes.
        // The time of day and theme are worked out afresh each time: while the screensaver is up or the TV
        // is in standby the screen isn't redrawn, so `phase` here can be hours out of date (0.1.29 kept
        // topping up the old time of day, so the new one never got its Christmas photos).
        var sinceChange = 0L
        while (true) {
            delay(5L * 60 * 1000)
            sinceChange += 5L * 60 * 1000
            val livePhase = phaseFor(LocalDateTime.now())
            val liveSet = Prefs.wallpaperTheme(context).setFor(java.time.LocalDate.now())
            val got = withContext(Dispatchers.IO) { UnsplashWallpapers.topUp(context, liveSet, livePhase) }
            if (sinceChange >= 30L * 60 * 1000 || (got && waitingForWanted)) {
                showPhoto(livePhase, 1, starting = false, fade = 2000)
                sinceChange = 0L
                waitingForWanted = false
            }
        }
    }

    // Start-up splash 2B (Splash.kt): plays once when the launcher starts (TV start-up / after an update).
    // splashT is read only inside draw/layer callbacks, so the screen isn't recomposed every frame.
    val splashT = remember { mutableFloatStateOf(if (SplashTimeline.shouldPlay()) 0f else SplashTimeline.END) }
    val splashing by remember { derivedStateOf { splashT.floatValue < SplashTimeline.END } }
    // At TV start-up the launcher draws its first frames behind Android's boot animation, so the logo
    // used to play unseen. Wait (on black) until our window is really on screen and the photo is
    // loaded, then play the whole thing.
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(Unit) {
        if (splashT.floatValue < SplashTimeline.END) {
            val t0 = android.os.SystemClock.elapsedRealtime()
            withTimeoutOrNull(10_000) { snapshotFlow { windowInfo.isWindowFocused }.first { it } }
            android.util.Log.i("Splash", "window focused ${android.os.SystemClock.elapsedRealtime() - t0}ms, uptime ${t0 / 1000}s")
            // Just after the TV starts: also wait for Android's boot animation to finish (it can cover us
            // for a while after we have focus), then a little longer for the screen to settle.
            if (t0 < 3 * 60_000L) {
                withContext(Dispatchers.IO) { SplashTimeline.awaitBootAnimationGone() }
                android.util.Log.i("Splash", "boot animation gone ${android.os.SystemClock.elapsedRealtime() - t0}ms")
                delay(1_200)
            } else delay(600)
            withTimeoutOrNull(1_500) { snapshotFlow { background.photo != null }.first { it } }
            android.util.Log.i("Splash", "playing ${android.os.SystemClock.elapsedRealtime() - t0}ms")
            SplashTimeline.run(splashT) { background.photo != null }
        }
    }

    val scrim by animateFloatAsState(if (showcase) 0f else 1f, tween(600), label = "scrim")
    val night = nightActive(nightMode, phase)
    val nightAmount by animateFloatAsState(if (night) 1f else 0f, tween(1500), label = "night")
    // Rows switched off in Settings aren't shown; the rest keep the chosen order.
    val shownRows = remember(rowOrder, rowsOff) { rowOrder.filter { it.key !in rowsOff } }

    fun rowTitle(row: HomeRow): String = when (row.kind) {
        RowKind.LIST -> lists.firstOrNull { it.id == row.listId }?.name ?: row.kind.title
        RowKind.BECAUSE -> because?.title ?: row.kind.title
        else -> row.kind.title
    }

    fun openDetail(req: DetailRequest) {
        returnTo = req.key
        detail = req
    }
    fun prefetch(req: DetailRequest) {
        prefetchJob[0]?.cancel()
        prefetchJob[0] = scope.launch {
            delay(400)
            withContext(Dispatchers.IO) { Details.prefetch(context, req) }
        }
    }

    CompositionLocalProvider(LocalShortlist provides shortlist) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Any remote button during the splash skips straight to the home screen.
            .onPreviewKeyEvent {
                if (splashing) {
                    splashT.floatValue = SplashTimeline.END
                    true
                } else false
            }
    ) {
        Crossfade(
            targetState = background,
            animationSpec = tween(fadeMs),
            label = "wallpaper",
            modifier = Modifier.graphicsLayer {
                val s = SplashTimeline.wallpaperScale(splashT.floatValue)
                scaleX = s
                scaleY = s
            },
        ) { bg ->
            val photo = bg.photo
            if (photo != null) PhotoWallpaper(photo, scrim = scrim) else LandscapeWallpaper(bg.phase, scrim = scrim)
        }
        NightOverlay(nightAmount)
        val slot = swapSlot
        val shownDetail = detail
        val more = moreRow
        if (showTonight) {
            key(shortlist.arrivals) {
                TonightScreen(shortlist, onClose = {
                    showTonight = false
                    if (plainHome()) returnTo = TONIGHT_KEY
                })
            }
        } else if (showcase) {
            Showcase(
                now = now,
                weather = weather,
                night = night,
                credit = background.credit,
                hasPhotos = background.photo != null,
                onStep = { changePhoto(it) },
                onExit = {
                    showcase = false
                    returnTo = TOP_KEY
                },
            )
        } else if (shownDetail != null) {
            DetailScreen(shownDetail)
        } else if (showSettings) {
            SettingsScreen(
                nightMode = nightMode,
                wallpaperTheme = wallpaperTheme,
                mirroring = mirroring,
                onMirroring = { TvInputs.openMirroringSettings(context) },
                homeOverride = HomeKeyService.isEnabled(context),
                onWallpaperTheme = {
                    wallpaperTheme = it
                    Prefs.setWallpaperTheme(context, it)
                },
                rowOrder = rowOrder,
                rowsOff = rowsOff,
                rowTitle = { rowTitle(it) },
                listsStatus = when {
                    listsRefreshing -> "Refreshing…"
                    lists.isEmpty() -> "No lists yet"
                    lists.size == 1 -> "1 list"
                    else -> "${lists.size} lists"
                },
                version = version,
                updateStatus = Updater.status,
                onAndroidSettings = { AppRepository.openSettings(context) },
                onUpdate = { scope.launch(Dispatchers.IO) { Updater.press(context) } },
                onNightMode = {
                    nightMode = it
                    Prefs.setNightMode(context, it)
                },
                onRowOrder = {
                    Prefs.setRowOrder(context, it)
                    orderTick++
                },
                onRowsOff = {
                    rowsOff = it
                    Prefs.setRowsOff(context, it)
                },
                onRefreshLists = {
                    if (!listsRefreshing) scope.launch {
                        listsRefreshing = true
                        // Ask Stremio for the add-ons again, so lists just added in Stremboxd show up.
                        withContext(Dispatchers.IO) {
                            StremioAddons.invalidate(context)
                            runCatching { LetterboxdLists.refreshIfStale(context, force = true) }.getOrNull()
                        }?.let { lists = it }
                        listsRefreshing = false
                    }
                },
            )
        } else if (showSearch) {
            SearchScreen(
                query = searchQuery,
                state = searchState,
                results = searchResults,
                suggestions = trending,
                returnTo = returnTo,
                onQuery = { searchQuery = it },
                onOpen = { item ->
                    val req = if (searchQuery.isBlank()) trendingRequest(item).copy(key = searchKey(item)) else searchRequest(item)
                    openDetail(req)
                },
                onFocused = { item -> prefetch(searchRequest(item)) },
            )
        } else if (more != null) homeState.SaveableStateProvider("more:${more.key}") {
            val moreList = lists.firstOrNull { it.id == more.listId }
            val items = when (more.kind) {
                RowKind.LIST -> moreList?.let { list ->
                    list.items.map { item ->
                        val req = listRequest(list, item)
                        GridItem(req.key, item.name, item.meta, item.image, item.poster, big = false,
                            onClick = { openDetail(req) }, onFocused = { prefetch(req) }, pick = req)
                    }
                } ?: emptyList()
                RowKind.CONTINUE -> continueItems.map { item ->
                    GridItem("continue:${item.videoId}", item.name, item.meta, item.image, item.fallbackImage, big = true,
                        progress = item.progress, onClick = { Stremio.open(context, item) })
                }
                RowKind.NEW_EPISODES -> newEpisodes.map { item ->
                    GridItem("new:${item.videoId}", item.name, item.meta, item.image, item.fallbackImage, big = true,
                        badge = "NEW", onClick = { Stremio.openEpisode(context, item) })
                }
                RowKind.WATCHLIST -> watchlist.map { item ->
                    val req = watchlistRequest(item)
                    GridItem(req.key, item.name, item.meta, item.image, item.poster, big = false,
                        onClick = { openDetail(req) }, onFocused = { prefetch(req) }, pick = req)
                }
                RowKind.TRENDING -> trending.map { item ->
                    val req = trendingRequest(item)
                    GridItem(req.key, item.title, item.meta, item.image, null, big = false,
                        onClick = { openDetail(req) }, onFocused = { prefetch(req) }, pick = req)
                }
                RowKind.BECAUSE -> {
                    val row = because
                    row?.items?.map { item ->
                        val req = becauseRequest(item, row)
                        GridItem(req.key, item.title, item.meta, item.image, null, big = false,
                            onClick = { openDetail(req) }, onFocused = { prefetch(req) }, pick = req)
                    } ?: emptyList()
                }
                RowKind.POPULAR -> popular.map { item ->
                    val req = popularRequest(item)
                    GridItem(req.key, item.name, item.meta, item.image, item.poster, big = false,
                        onClick = { openDetail(req) }, onFocused = { prefetch(req) }, pick = req)
                }
            }
            MoreScreen(
                title = rowTitle(more),
                note = when (more.kind) {
                    RowKind.TRENDING, RowKind.BECAUSE -> "Data from TMDB"
                    RowKind.LIST -> moreList?.note
                    else -> null
                },
                items = items,
                returnTo = returnTo,
            )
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
                newEpisodes = newEpisodes,
                trending = trending,
                watchlist = watchlist,
                because = because,
                popular = popular,
                lists = lists,
                rowOrder = shownRows,
                weather = weather,
                night = night,
                stremioLinked = stremioLinked,
                tmdbLinked = tmdbLinked,
                version = version,
                updateReady = (Updater.status as? UpdateStatus.Available)?.info?.versionName,
                credit = background.credit,
                focusKey = focusTick,
                jumpTick = jumpTick,
                jumpToDock = jumpToDock,
                onDockFocusChanged = { dockFocused = it },
                returnTo = returnTo,
                onLaunch = { AppRepository.launch(context, it) },
                onContinue = { Stremio.open(context, it) },
                onNewEpisode = { Stremio.openEpisode(context, it) },
                onTrending = { openDetail(trendingRequest(it)) },
                onWatchlist = { openDetail(watchlistRequest(it)) },
                onBecause = { item -> because?.let { openDetail(becauseRequest(item, it)) } },
                onPopular = { openDetail(popularRequest(it)) },
                onList = { list, item -> openDetail(listRequest(list, item)) },
                // Resting on a tile for a moment starts loading its details page in the background.
                onTitleFocused = { prefetch(it) },
                onSeeMore = { row ->
                    returnTo = null
                    moreRow = row
                },
                onShowcase = {
                    showcase = true
                },
                onAllApps = { showAllApps = true },
                onSearch = {
                    returnTo = null
                    showSearch = true
                },
                onTonight = {
                    returnTo = null
                    showTonight = true
                },
                onSettings = { showSettings = true },
                onSwapDockSlot = { swapSlot = it },
                inputs = inputs,
                onInput = { TvInputs.open(context, it) },
                quickSettings = quickSettings,
                onQuickSetting = { QuickSettings.open(context, it) },
                contentAlpha = { SplashTimeline.content(splashT.floatValue) },
                clockAlpha = { SplashTimeline.handover(splashT.floatValue) },
            )
        }
        TonightNotice(shortlist, Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp))
        // Start-up splash on top of everything; gone once it has played.
        if (splashing) SplashOverlay(t = { splashT.floatValue }, now = now)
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

/**
 * The wallpaper on its own with just the clock and date: no rows or dock. Left/Right change the photo; Down, OK or Back
 * go back to the home screen. A small hint shows for a few seconds.
 */
@Composable
private fun Showcase(now: LocalDateTime, weather: Weather?, night: Boolean, credit: String?, hasPhotos: Boolean, onStep: (Int) -> Unit, onExit: () -> Unit) {
    val focus = remember { FocusRequester() }
    var hintShown by remember { mutableStateOf(true) }
    val hintAlpha by animateFloatAsState(if (hintShown) 1f else 0f, tween(800), label = "hint")
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        delay(4000)
        hintShown = false
    }
    // A light shade behind the clock only, so it stays readable on bright photos.
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(0f to Color(0x6605070C), 0.3f to Color.Transparent))
    )
    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .onKeyEvent { event ->
                when (event.key) {
                    Key.Back -> false   // handled by the Back handler
                    Key.DirectionLeft, Key.DirectionRight -> {
                        if (event.type == KeyEventType.KeyDown) {
                            onStep(if (event.key == Key.DirectionRight) 1 else -1)
                            hintShown = false
                        }
                        true
                    }
                    Key.DirectionDown, Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (event.type == KeyEventType.KeyUp) onExit()
                        true
                    }
                    Key.DirectionUp -> true
                    else -> false        // volume etc. still work
                }
            }
            .focusable()
            .padding(start = 48.dp, end = 48.dp, top = 33.dp, bottom = 36.dp),
    ) {
        Clock(now, weather, night, Modifier.align(Alignment.TopStart))
        if (hasPhotos) {
            BasicText(
                text = "◀ ▶  Change photo     ▼  Back to home",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { alpha = hintAlpha }
                    .background(Glass, RoundedCornerShape(50))
                    .padding(horizontal = 18.dp, vertical = 9.dp),
                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium),
            )
        }
        if (credit != null) {
            BasicText(
                text = credit,
                modifier = Modifier.align(Alignment.BottomEnd),
                style = TextStyle(color = Color(0xCCFFFFFF), fontSize = 12.sp, shadow = SoftShadow),
            )
        }
    }
}
