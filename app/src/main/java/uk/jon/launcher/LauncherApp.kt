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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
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
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val DateFormat = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)
private val SoftShadow = Shadow(Color(0x59000000), Offset(0f, 2f), 12f)

@Composable
fun LauncherApp(resumeTick: Int, homeTick: Int, isHome: Boolean, onExit: () -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var showAllApps by remember { mutableStateOf(false) }
    val version = remember { AppRepository.versionName(context) }

    LaunchedEffect(resumeTick) {
        apps = withContext(Dispatchers.IO) { AppRepository.load(context) }
    }
    // Pressing Home always brings you back to the main screen.
    LaunchedEffect(homeTick) { showAllApps = false }

    // Back closes "All apps". On the home screen it does nothing (unless opened as a normal app for testing).
    BackHandler {
        when {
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

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(targetState = phaseFor(now.hour), animationSpec = tween(2000), label = "wallpaper") { phase ->
            LandscapeWallpaper(phase)
        }
        if (showAllApps) {
            AllAppsScreen(
                apps = apps,
                onLaunch = { AppRepository.launch(context, it) },
            )
        } else {
            HomeScreen(
                now = now,
                apps = apps,
                version = version,
                onLaunch = { AppRepository.launch(context, it) },
                onAllApps = { showAllApps = true },
                onSettings = { AppRepository.openSettings(context) },
            )
        }
    }
}

@Composable
private fun HomeScreen(
    now: LocalDateTime,
    apps: List<AppEntry>,
    version: String,
    onLaunch: (String) -> Unit,
    onAllApps: () -> Unit,
    onSettings: () -> Unit,
) {
    val favourites = FavouritePackages.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
    val firstFocus = remember { FocusRequester() }

    // Margins keep everything inside the TV/projector "safe area" (design revision 3).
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

        Row(
            modifier = Modifier.align(Alignment.BottomStart),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            favourites.forEachIndexed { index, app ->
                Pill(
                    text = app.label,
                    onClick = { onLaunch(app.packageName) },
                    modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                )
            }
            Pill(
                text = "All apps",
                onClick = onAllApps,
                modifier = if (favourites.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier,
            )
            Pill(text = "Settings", onClick = onSettings)
        }

        BasicText(
            text = version,
            modifier = Modifier.align(Alignment.BottomEnd),
            style = TextStyle(color = Color(0x99FFFFFF), fontSize = 11.sp),
        )
    }

    LaunchedEffect(favourites.size) {
        runCatching { firstFocus.requestFocus() }
    }
}

@Composable
private fun AllAppsScreen(apps: List<AppEntry>, onLaunch: (String) -> Unit) {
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
            text = "All apps",
            style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
        )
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
