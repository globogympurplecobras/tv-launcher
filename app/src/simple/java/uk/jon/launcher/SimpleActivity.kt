package uk.jon.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Simple mode as a demo app ("Simple TV", uk.jon.launcher.simple): six big tiles, a big clock and nothing else.
 * It opens like any other app and never replaces the device's home screen.
 */
class SimpleActivity : ComponentActivity() {
    private val resumeTick = mutableIntStateOf(0)
    private val keyTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        saveKey(intent)
        setContent { SimpleApp(resumeTick.intValue, keyTick.intValue) }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue += 1
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        saveKey(intent)
    }

    /** scripts/simple-demo.sh sends the Unsplash key for photo wallpapers. Without it the drawn landscape shows. */
    private fun saveKey(intent: Intent?) {
        intent?.getStringExtra("unsplash_key")?.takeIf { it.isNotBlank() }?.let {
            Prefs.setUnsplashKey(this, it)
            keyTick.intValue += 1
        }
    }
}

private data class SimpleTile(val packageName: String, val label: String)

/** What the six tiles start as. */
private val DefaultTiles = listOf(
    SimpleTile("bbc.iplayer.android", "BBC iPlayer"),
    SimpleTile("air.ITVMobilePlayer", "ITVX"),
    SimpleTile("com.channel4.ondemand", "Channel 4"),
    SimpleTile("com.channel5.my5", "5"),
    SimpleTile("com.google.android.youtube.tv", "YouTube"),
    SimpleTile("com.netflix.ninja", "Netflix"),
)

private object SimpleTiles {
    private fun prefs(context: Context) = context.getSharedPreferences("simple", Context.MODE_PRIVATE)

    fun load(context: Context): List<SimpleTile> = DefaultTiles.mapIndexed { i, default ->
        val pkg = prefs(context).getString("tile_$i", null)
        if (pkg == null) default else SimpleTile(pkg, prefs(context).getString("label_$i", null) ?: pkg)
    }

    fun set(context: Context, slot: Int, tile: SimpleTile): List<SimpleTile> {
        val now = load(context).toMutableList()
        val other = now.indexOfFirst { it.packageName == tile.packageName }
        // Already on another tile: the two swap places.
        if (other >= 0) now[other] = now[slot]
        now[slot] = tile
        prefs(context).edit().apply {
            now.forEachIndexed { i, t ->
                putString("tile_$i", t.packageName)
                putString("label_$i", t.label)
            }
        }.apply()
        return now
    }
}

private val SimpleDate = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

@Composable
private fun SimpleApp(resumeTick: Int, keyTick: Int) {
    val context = LocalContext.current
    // Null until the installed apps have been read.
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var tiles by remember { mutableStateOf(SimpleTiles.load(context)) }
    var choosing by remember { mutableStateOf<Int?>(null) }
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
        apps = withContext(Dispatchers.IO) { AppRepository.load(context) }
    }

    var weather by remember { mutableStateOf(WeatherService.cached(context)) }
    LaunchedEffect(resumeTick, now.hour, now.minute / 30) {
        withContext(Dispatchers.IO) { runCatching { WeatherService.refreshIfStale(context) } }
        weather = withContext(Dispatchers.IO) { WeatherService.cached(context) }
    }

    BackHandler(enabled = choosing != null) { choosing = null }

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
        } else {
            SimpleHome(
                now = now,
                weather = weather,
                tiles = tiles,
                apps = apps,
                startAt = lastTile,
                message = message,
                onOpen = { i ->
                    lastTile = i
                    val tile = tiles[i]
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
            )
        }
    }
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
        Box(Modifier.fillMaxSize().padding(end = 48.dp, bottom = 14.dp), contentAlignment = Alignment.BottomEnd) {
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
    startAt: Int,
    message: String?,
    onOpen: (Int) -> Unit,
    onChange: (Int) -> Unit,
) {
    val focus = remember { List(6) { FocusRequester() } }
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

        Column(Modifier.padding(top = 128.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            tiles.indices.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    row.forEach { i ->
                        val app = apps?.firstOrNull { it.packageName == tiles[i].packageName }
                        BigTile(
                            label = tiles[i].label,
                            app = app,
                            missing = apps != null && app == null,
                            onOpen = { onOpen(i) },
                            onChange = { onChange(i) },
                            modifier = Modifier.weight(1f).focusRequester(focus[i]),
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
    }
    LaunchedEffect(Unit) { runCatching { focus[startAt].requestFocus() } }
}

/** OK has to be held this long to change a tile, so a slow press never opens the app picker by accident. */
private const val CHANGE_HOLD_MS = 3000L

@Composable
private fun BigTile(
    label: String,
    app: AppEntry?,
    missing: Boolean,
    onOpen: () -> Unit,
    onChange: () -> Unit,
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
            .then(if (focused) Modifier.border(4.dp, Color.White, shape) else Modifier)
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
        val logo = Modifier.clip(RoundedCornerShape(10.dp))
        when {
            app?.banner != null -> Image(app.banner, contentDescription = null, contentScale = ContentScale.Crop, modifier = logo.size(121.dp, 68.dp))
            app?.icon != null -> Image(app.icon, contentDescription = null, modifier = logo.size(64.dp))
        }
        BasicText(
            label,
            modifier = Modifier.padding(horizontal = 12.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
        )
        if (missing) BasicText("Press OK to install", style = TextStyle(color = CardText, fontSize = 16.sp))
    }
}
