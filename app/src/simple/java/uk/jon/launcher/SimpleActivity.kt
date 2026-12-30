package uk.jon.launcher

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Simple mode as a demo app ("Simple TV", uk.jon.launcher.simple): six or eight big tiles, a big clock and a small Settings button.
 * It opens like any other app, and can be made the device's home screen from the Mac (scripts/simple-home.sh).
 */
class SimpleActivity : ComponentActivity() {
    private val resumeTick = mutableIntStateOf(0)
    private val keyTick = mutableIntStateOf(0)

    // Goes up with every press of the Home button, so the tiles always come back.
    private val homeTick = mutableIntStateOf(0)

    // True when this is the device's home screen.
    private val isHome = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        saveKey(intent)
        SimpleUpdates.prepare(this)
        setContent { SimpleApp(resumeTick.intValue, keyTick.intValue, homeTick.intValue, isHome.value) }
    }

    override fun onStart() {
        super.onStart()
        SimpleUpdates.visible += 1
    }

    override fun onStop() {
        super.onStop()
        SimpleUpdates.visible -= 1
        SimpleUpdates.soon(this)
    }

    override fun onResume() {
        super.onResume()
        isHome.value = getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_HOME) == true
        resumeTick.intValue += 1
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homeTick.intValue += 1
        saveKey(intent)
        SimpleUpdates.prepare(this)
    }

    /** scripts/simple-demo.sh sends the Unsplash key for photo wallpapers. Without it the drawn landscape shows. */
    private fun saveKey(intent: Intent?) {
        if (intent?.hasExtra("test_updates") == true) {
            SimpleUpdates.setTestDevice(this, intent.getBooleanExtra("test_updates", false))
        }
        // Live TV setup from the Mac: a TV that doesn't show up by itself, or its code (scripts/live-tv.sh).
        intent?.getStringExtra("live_tv_host")?.let { 
            LiveTv.choose(FoundTv(intent.getStringExtra("live_tv_name") ?: "TV", it))
            intent.removeExtra("live_tv_host")   // once only, not again if Android reopens the screen
        }
        intent?.getStringExtra("live_tv_code")?.let { 
            LiveTv.enterCode(this, it)
            intent.removeExtra("live_tv_code")
        }
        // Offers Simple TV to Android as a home screen; the Mac then chooses it. On only: nothing can take it away this way.
        if (intent?.getBooleanExtra("offer_home", false) == true) {
            packageManager.setComponentEnabledSetting(
                ComponentName(packageName, "uk.jon.launcher.SimpleHome"),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        if (intent?.getBooleanExtra("watch_next_check", false) == true) WatchNextCheck.run(this)
        intent?.getStringExtra("unsplash_key")?.takeIf { it.isNotBlank() }?.let {
            Prefs.setUnsplashKey(this, it)
            keyTick.intValue += 1
        }
    }
}

private data class SimpleTile(val packageName: String, val label: String)

/** What the tiles start as. With six tiles showing, the last two wait until eight are switched on. */
private val DefaultTiles = listOf(
    SimpleTile("bbc.iplayer.android", "BBC iPlayer"),
    SimpleTile("air.ITVMobilePlayer", "ITVX"),
    SimpleTile("com.channel4.ondemand", "Channel 4"),
    SimpleTile("com.netflix.ninja", "Netflix"),
    SimpleTile("com.amazon.amazonvideo.livingroom", "Prime Video"),
    SimpleTile("com.disney.disneyplus", "Disney+"),
    SimpleTile("com.wbd.stream", "HBO Max"),
    SimpleTile("com.apple.atve.androidtv.appletv", "Apple TV"),
)

/**
 * Sharper artwork than the apps' own banners (mostly 320 x 180), supplied by Jon (29 Dec 2026). Each has two
 * crops: one for eight tiles and a wider one for six. Any other app uses its own banner.
 */
private val TileLogos = mapOf(
    // Our own design, "E3b" on the canvas (Jon's choice, 29 Dec 2026).
    LiveTv.TILE to (R.drawable.logo_livetv to R.drawable.logo_livetv_wide),
    "bbc.iplayer.android" to (R.drawable.logo_iplayer to R.drawable.logo_iplayer_wide),
    "air.ITVMobilePlayer" to (R.drawable.logo_itvx to R.drawable.logo_itvx_wide),
    "com.channel4.ondemand" to (R.drawable.logo_channel4 to R.drawable.logo_channel4_wide),
    "com.netflix.ninja" to (R.drawable.logo_netflix to R.drawable.logo_netflix_wide),
    "com.amazon.amazonvideo.livingroom" to (R.drawable.logo_prime to R.drawable.logo_prime_wide),
    "com.disney.disneyplus" to (R.drawable.logo_disney to R.drawable.logo_disney_wide),
    "com.wbd.stream" to (R.drawable.logo_hbomax to R.drawable.logo_hbomax_wide),
    "com.apple.atve.androidtv.appletv" to (R.drawable.logo_appletv to R.drawable.logo_appletv_wide),
)

private object SimpleTiles {
    private fun prefs(context: Context) = context.getSharedPreferences("simple", Context.MODE_PRIVATE)

    /** How many tiles show: 6 (bigger) or 8. */
    fun count(context: Context): Int = prefs(context).getInt("count", 8)

    fun setCount(context: Context, count: Int) {
        prefs(context).edit().putInt("count", count).apply()
    }

    /** Tiles filled by the app's logo, or a smaller logo with the name underneath. */
    fun fullLogo(context: Context): Boolean = prefs(context).getBoolean("full_logo", false)

    fun setFullLogo(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("full_logo", on).apply()
    }

    fun load(context: Context): List<SimpleTile> = DefaultTiles.mapIndexed { i, default ->
        val pkg = prefs(context).getString("tile_$i", null)
        if (pkg == null) default else SimpleTile(pkg, prefs(context).getString("label_$i", null) ?: pkg)
    }

    /** Live TV goes first and the rest move along one (the eighth waits off screen); turned off, they move back. */
    fun setLiveTv(context: Context, on: Boolean): List<SimpleTile> {
        val now = load(context)
        val others = now.filter { it.packageName != LiveTv.TILE }
        val next = if (on) {
            others.getOrNull(DefaultTiles.size - 1)?.let { prefs(context).edit().putString("waiting", it.packageName).putString("waiting_label", it.label).apply() }
            (listOf(SimpleTile(LiveTv.TILE, "Live TV")) + others).take(DefaultTiles.size)
        } else {
            val waiting = prefs(context).getString("waiting", null)?.let { SimpleTile(it, prefs(context).getString("waiting_label", null) ?: it) }
            val spare = (listOfNotNull(waiting) + DefaultTiles).filter { t -> others.none { it.packageName == t.packageName } }
            (others + spare).take(DefaultTiles.size)
        }
        save(context, next)
        return next
    }

    fun set(context: Context, slot: Int, tile: SimpleTile): List<SimpleTile> {
        val now = load(context).toMutableList()
        val other = now.indexOfFirst { it.packageName == tile.packageName }
        // Already on another tile: the two swap places.
        if (other >= 0) now[other] = now[slot]
        now[slot] = tile
        save(context, now)
        return now
    }

    private fun save(context: Context, tiles: List<SimpleTile>) {
        prefs(context).edit().apply {
            tiles.forEachIndexed { i, t ->
                putString("tile_$i", t.packageName)
                putString("label_$i", t.label)
            }
        }.apply()
    }
}

private val SimpleDate = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

@Composable
private fun SimpleApp(resumeTick: Int, keyTick: Int, homeTick: Int, isHome: Boolean) {
    val context = LocalContext.current
    // Null until the installed apps have been read.
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var tiles by remember { mutableStateOf(SimpleTiles.load(context)) }
    var choosing by remember { mutableStateOf<Int?>(null) }
    var count by remember { mutableIntStateOf(SimpleTiles.count(context)) }
    var fullLogo by remember { mutableStateOf(SimpleTiles.fullLogo(context)) }
    var showSettings by remember { mutableStateOf(false) }
    var showAllApps by remember { mutableStateOf(false) }
    var showLiveTv by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var helpTopic by remember { mutableStateOf<Int?>(null) }
    var lastHelp by remember { mutableIntStateOf(0) }
    var lastTile by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }

    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(1000L * (60 - value.second).coerceAtLeast(1))
        }
    }

    LaunchedEffect(resumeTick) {
        message = null
        apps = withContext(Dispatchers.IO) { AppRepository.load(context, largeBanners = true) }
    }

    // The Home button always comes back to the tiles.
    LaunchedEffect(homeTick) {
        // Except while setting up Live TV: the TV may have switched away or covered this screen, and Home is the way back.
        val step = LiveTv.step
        if (showLiveTv && (step is LiveTvStep.Ready || step is LiveTvStep.Connecting || step is LiveTvStep.Code || step is LiveTvStep.Try)) return@LaunchedEffect
        choosing = null
        showAllApps = false
        showLiveTv = false
        showSettings = false
        showHelp = false
    }

    // After a restart the tiles are up before the Wi-Fi is: fetch the weather as soon as it connects.
    var netTick by remember { mutableIntStateOf(0) }
    var online by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        online = connectivity.activeNetwork != null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                online = true
                netTick += 1
            }

            override fun onLost(network: Network) {
                online = false
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        onDispose { connectivity.unregisterNetworkCallback(callback) }
    }

    // Says so in plain words when the internet has been gone for a while (not for a brief drop, or while starting up).
    var offline by remember { mutableStateOf(false) }
    LaunchedEffect(online) {
        if (!online) delay(30_000)
        offline = !online
    }

    // Look for a newer Simple TV (at most every 6 hours).
    LaunchedEffect(resumeTick, now.hour) {
        withContext(Dispatchers.IO) { runCatching { Updater.check(context, force = false) } }
    }

    var weather by remember { mutableStateOf(WeatherService.cached(context)) }
    LaunchedEffect(resumeTick, netTick, now.hour, now.minute / 30) {
        withContext(Dispatchers.IO) { runCatching { WeatherService.refreshIfStale(context) } }
        weather = withContext(Dispatchers.IO) { WeatherService.cached(context) }
    }

    // Back from a list of apps returns to where it was opened: Settings or the tiles. As the home screen,
    // Back on the tiles does nothing (there's nowhere to go back to).
    BackHandler(enabled = isHome || choosing != null || showAllApps || showLiveTv || showSettings || showHelp) {
        when {
            choosing != null -> choosing = null
            showAllApps -> showAllApps = false
            showLiveTv -> when (LiveTv.step) {
                // Paired already: leaving now and coming back later carries on from here.
                is LiveTvStep.Choose, is LiveTvStep.Done, is LiveTvStep.Try -> showLiveTv = false
                else -> LiveTv.startAgain()
            }
            showHelp && helpTopic != null -> helpTopic = null
            showHelp -> showHelp = false
            else -> showSettings = false
        }
    }

    fun switchToLiveTv() {
        message = "Switching to live TV…"
        thread { message = LiveTv.show(context) ?: "Press Home to come back here" }
    }

    val phase = phaseFor(now)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        SimpleWallpaper(phase, keyTick)
        NightOverlay(if (nightActive(NightMode.AUTO, phase)) 1f else 0f)
        val slot = choosing
        if (slot != null) {
            AllAppsScreen(
                title = "Choose an app for this tile",
                subtitle = "Replaces ${tiles[slot].label}. Press Back to cancel.",
                apps = apps ?: emptyList(),
                onLaunch = { pkg ->
                    val label = apps?.firstOrNull { it.packageName == pkg }?.label ?: pkg
                    tiles = SimpleTiles.set(context, slot, SimpleTile(pkg, label))
                    choosing = null
                },
            )
        } else if (showAllApps) {
            AllAppsScreen(
                title = "All apps",
                subtitle = "Press OK to open one, or Back to return.",
                apps = apps ?: emptyList(),
                onLaunch = { AppRepository.launch(context, it) },
            )
        } else if (showLiveTv) {
            LiveTvSetup(
                tileOn = tiles.any { it.packageName == LiveTv.TILE },
                onTile = {
                    tiles = SimpleTiles.setLiveTv(context, it)
                    lastTile = 0
                },
            )
        } else if (showSettings) {
            SimpleSettings(
                onAllApps = { showAllApps = true },
                onDeviceSettings = { openDeviceSettings(context) },
                onLiveTv = {
                    LiveTv.openSetup(context)
                    showLiveTv = true
                },
                count = count,
                fullLogo = fullLogo,
                onFullLogo = {
                    fullLogo = it
                    SimpleTiles.setFullLogo(context, it)
                },
                onUpdate = { thread { Updater.press(context) } },
                tiles = tiles.take(count),
                onCount = {
                    count = it
                    SimpleTiles.setCount(context, it)
                },
                onTile = { choosing = it },
            )
        } else if (showHelp) {
            HelpScreen(
                topic = helpTopic,
                startAt = lastHelp,
                onTopic = {
                    if (it != null) lastHelp = it
                    helpTopic = it
                },
                onAction = {
                    when (it) {
                        HelpAction.WIFI -> openWifiSettings(context)
                        HelpAction.LIVE_TV -> {
                            showHelp = false   // the tiles show how it went
                            switchToLiveTv()
                        }
                    }
                },
                liveTvReady = remember { LiveTv.chosen(context) != null },
            )
        } else {
            SimpleHome(
                now = now,
                weather = weather,
                tiles = tiles.take(count),
                apps = apps,
                fullLogo = fullLogo,
                startAt = lastTile.coerceAtMost(count - 1),
                message = message ?: if (offline) "No internet. Press Help, below, for what to do" else null,
                onOpen = { i ->
                    lastTile = i
                    val tile = tiles[i]
                    if (tile.packageName == LiveTv.TILE) {
                        switchToLiveTv()
                        return@SimpleHome
                    }
                    val installed = apps?.any { it.packageName == tile.packageName }
                    val opened = when (installed) {
                        null -> return@SimpleHome
                        true -> AppRepository.launch(context, tile.packageName)
                        false -> openStorePage(context, tile.packageName)
                    }
                    message = if (opened) "Opening ${tile.label}…" else "Sorry, ${tile.label} couldn't be opened"
                },
                onChange = { i ->
                    lastTile = i
                    choosing = i
                },
                onSettings = { showSettings = true },
                onHelp = {
                    helpTopic = null
                    lastHelp = 0
                    showHelp = true
                },
            )
        }
    }
}

/** Wi-Fi, sound, remotes and so on. As the home screen, this is the way to them. */
private fun openDeviceSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun openWifiSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { openDeviceSettings(context) }
}

private fun openStorePage(context: Context, packageName: String): Boolean = runCatching {
    context.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
            .setPackage(PLAY_STORE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    true
}.getOrDefault(false)

/** Same photos and times of day as the main launcher, changed every 30 minutes; the drawn landscape without a key. */
@Composable
private fun SimpleWallpaper(phase: Phase, keyTick: Int) {
    val context = LocalContext.current
    var photo by remember { mutableStateOf<Pair<Phase, ImageBitmap>?>(null) }
    var credit by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(phase, keyTick) {
        val set = WallpaperSet.LANDSCAPES
        suspend fun show() = withContext(Dispatchers.IO) {
            val photos = UnsplashWallpapers.cached(context, set, phase)
            if (photos.isEmpty()) return@withContext
            val pick = UnsplashWallpapers.step(context, set, phase, photos, Prefs.lastWallpaper(context, set.key(phase)).first, 1)
            val image = UnsplashWallpapers.decode(UnsplashWallpapers.photoFile(context, set, phase, pick)) ?: return@withContext
            photo = phase to image
            credit = "Photo by ${pick.author} on Unsplash"
            Prefs.setLastWallpaper(context, set.key(phase), pick.id)
            UnsplashWallpapers.trackUse(context, set, phase, pick)
        }
        show()
        while (true) {
            withContext(Dispatchers.IO) { runCatching { UnsplashWallpapers.topUp(context, set, phase) } }
            if (photo?.first != phase) show()
            delay(30L * 60 * 1000)
            show()
        }
    }
    val shown = photo?.takeIf { it.first == phase }?.second
    Crossfade(shown, animationSpec = tween(2000), label = "wallpaper") {
        if (it != null) PhotoWallpaper(it) else LandscapeWallpaper(phase)
    }
    if (shown != null) credit?.let {
        Box(Modifier.fillMaxSize().padding(start = 48.dp, bottom = 14.dp), contentAlignment = Alignment.BottomStart) {
            BasicText(it, style = TextStyle(color = Color(0xCCFFFFFF), fontSize = 11.sp, shadow = SoftShadow))
        }
    }
}

@Composable
private fun SimpleHome(
    now: LocalDateTime,
    weather: Weather?,
    tiles: List<SimpleTile>,
    apps: List<AppEntry>?,
    fullLogo: Boolean,
    startAt: Int,
    message: String?,
    onOpen: (Int) -> Unit,
    onChange: (Int) -> Unit,
    onSettings: () -> Unit,
    onHelp: () -> Unit,
) {
    val focus = remember { List(DefaultTiles.size) { FocusRequester() } }
    val helpFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    val columns = tiles.size / 2
    Box(Modifier.fillMaxSize().padding(horizontal = 48.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 28.dp).height(76.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                BasicText(
                    now.format(TimeFormat),
                    style = TextStyle(color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Medium, shadow = SoftShadow),
                )
                BasicText(
                    now.format(SimpleDate),
                    style = TextStyle(color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Medium, shadow = SoftShadow),
                )
            }
            if (weather != null) WeatherBadge(weather, dim = false)
        }

        Column(
            Modifier.padding(top = 128.dp).height(328.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            tiles.indices.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    row.forEach { i ->
                        val app = apps?.firstOrNull { it.packageName == tiles[i].packageName }
                        BigTile(
                            label = tiles[i].label,
                            app = app,
                            liveTv = tiles[i].packageName == LiveTv.TILE,
                            missing = apps != null && app == null && tiles[i].packageName != LiveTv.TILE,
                            onOpen = { onOpen(i) },
                            onChange = { onChange(i) },
                            labelSize = if (columns > 3) 21 else 24,
                            fullLogo = fullLogo,
                            wide = columns <= 3,
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focus[i])
                                // Down from anywhere in the bottom row reaches Help, with Settings to its right.
                                .then(if (i >= columns) Modifier.focusProperties { down = helpFocus } else Modifier),
                        )
                    }
                }
            }
        }

        BasicText(
            message ?: "Choose with the arrows, then press OK",
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp),
            style = TextStyle(color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium, shadow = SoftShadow),
        )
        Row(
            Modifier.align(Alignment.BottomEnd).padding(bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Pill(
                "Help",
                onClick = onHelp,
                modifier = Modifier.focusRequester(helpFocus).focusProperties {
                    up = focus[tiles.size - 1]
                    right = settingsFocus
                },
            )
            Pill(
                if (!SimpleUpdates.automatic && Updater.status is UpdateStatus.Available) "Update ready" else "Settings",
                onClick = onSettings,
                modifier = Modifier.focusRequester(settingsFocus).focusProperties {
                    up = focus[tiles.size - 1]
                    left = helpFocus
                },
            )
        }
    }
    LaunchedEffect(Unit) { runCatching { focus[startAt].requestFocus() } }
}

/** All apps, the device's own settings, 6 or 8 tiles, and which app each one opens. */
@Composable
private fun SimpleSettings(
    count: Int,
    fullLogo: Boolean,
    tiles: List<SimpleTile>,
    onCount: (Int) -> Unit,
    onFullLogo: (Boolean) -> Unit,
    onTile: (Int) -> Unit,
    onUpdate: () -> Unit,
    onAllApps: () -> Unit,
    onDeviceSettings: () -> Unit,
    onLiveTv: () -> Unit,
) {
    val first = remember { FocusRequester() }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xD905070C))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 33.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText("Settings", style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold))
        BasicText("Simple TV ${AppRepository.versionName(LocalContext.current)} · Press Back to return", style = TextStyle(color = CardText, fontSize = 14.sp))
        SettingItem(
            title = "All apps",
            value = "Open",
            hint = "OK to see everything installed",
            onClick = onAllApps,
            modifier = Modifier.focusRequester(first),
        )
        SettingItem(title = "TV settings", value = "Open", hint = "Wi-Fi, sound, remote and more", onClick = onDeviceSettings)
        val context = LocalContext.current
        SettingItem(title = "Live TV", value = remember { LiveTv.chosen(context)?.name } ?: "Not set up", hint = "A tile for the TV's own channels", onClick = onLiveTv)
        SettingItem(
            title = "Tiles on screen",
            value = "$count",
            hint = "OK for ${if (count == 8) 6 else 8}",
            onClick = { onCount(if (count == 8) 6 else 8) },
        )
        SettingItem(
            title = "Tile style",
            value = if (fullLogo) "Full logo" else "Logo and name",
            hint = "OK to change",
            onClick = { onFullLogo(!fullLogo) },
        )
        val (updateValue, updateHint) = updateText(Updater.status)
        SettingItem(title = "Updates", value = updateValue, hint = updateHint, onClick = onUpdate)
        tiles.forEachIndexed { i, tile ->
            SettingItem(title = "Tile ${i + 1}", value = tile.label, hint = "OK to change", onClick = { onTile(i) })
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** OK has to be held this long to change a tile, so a slow press never opens the app picker by accident. */
private const val CHANGE_HOLD_MS = 3000L

@Composable
private fun BigTile(
    label: String,
    app: AppEntry?,
    liveTv: Boolean,
    missing: Boolean,
    onOpen: () -> Unit,
    onChange: () -> Unit,
    labelSize: Int,
    fullLogo: Boolean,
    wide: Boolean,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "tileScale")
    val shape = RoundedCornerShape(17.dp)
    Column(
        modifier
            .height(147.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(if (focused) 18.dp else 0.dp, shape, clip = false)
            .clip(shape)
            .background(if (focused) Color(0xE60A0C12) else Color(0x9E0A0C12))
            // White outline with a dark line inside it, so it also shows on logos with a white background.
            .then(if (focused) Modifier.border(4.dp, Color.White, shape).border(8.dp, Color(0xFF0A0C12), shape) else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) pressed = false
            }
            .onKeyEvent { event ->
                val native = event.nativeKeyEvent
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (event.type == KeyEventType.KeyDown) {
                            if (native.repeatCount == 0) pressed = true
                            if (pressed && native.eventTime - native.downTime >= CHANGE_HOLD_MS) {
                                pressed = false
                                onChange()
                            }
                        } else if (event.type == KeyEventType.KeyUp) {
                            if (pressed) onOpen()
                            pressed = false
                        }
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        val own = TileLogos[if (liveTv) LiveTv.TILE else app?.packageName]
        // The small logo above a name is banner-shaped, so it uses the wider crop.
        val banner = if (own != null) ImageBitmap.imageResource(if (wide || !fullLogo) own.second else own.first) else app?.banner
        if (fullLogo && banner != null) {
            // Fills the whole tile; the edges of the logo artwork (usually plain colour) may be trimmed.
            Image(banner, contentDescription = label, contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium, modifier = Modifier.fillMaxSize())
            return@Column
        }
        val logo = Modifier.clip(RoundedCornerShape(10.dp))
        when {
            banner != null -> Image(banner, contentDescription = null, contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium, modifier = logo.size(121.dp, 68.dp))
            app?.icon != null -> Image(app.icon, contentDescription = null, modifier = logo.size(64.dp))
        }
        BasicText(
            label,
            modifier = Modifier.padding(horizontal = 12.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = Color.White, fontSize = labelSize.sp, fontWeight = FontWeight.SemiBold),
        )
        if (missing) BasicText("Press OK to install", style = TextStyle(color = CardText, fontSize = 16.sp))
    }
}
