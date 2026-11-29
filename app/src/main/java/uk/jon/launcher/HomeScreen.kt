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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
private val TrendingTop = 312.dp   // 460px from top, minus the 33dp top margin

@Composable
fun HomeScreen(
    now: LocalDateTime,
    apps: List<AppEntry>,
    dockApps: List<String>,
    continueItems: List<ContinueItem>,
    trending: List<TrendingItem>,
    stremioLinked: Boolean,
    tmdbLinked: Boolean,
    version: String,
    credit: String?,
    focusKey: Int,
    onLaunch: (String) -> Unit,
    onContinue: (ContinueItem) -> Unit,
    onTrending: (TrendingItem) -> Unit,
    onAllApps: () -> Unit,
    onSettings: () -> Unit,
    onSwapDockSlot: (Int) -> Unit,
) {
    // Slot number goes with each app so a swap replaces the right one (apps not installed are skipped).
    val favourites = dockApps.mapIndexedNotNull { slot, pkg -> apps.firstOrNull { it.packageName == pkg }?.let { slot to it } }
    val firstContinue = remember { FocusRequester() }
    val firstDock = remember { FocusRequester() }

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

        // Continue watching (Stremio)
        Column(Modifier.padding(top = ContinueTop).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                continueItems.isNotEmpty() -> {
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
                !stremioLinked -> {
                    RowTitle("Continue watching")
                    Hint("Link Stremio from your Mac (scripts/stremio-login.sh) to see what you're part-way through.")
                }
                // Linked but nothing in progress: leave the space for the wallpaper.
            }
        }

        // Trending this week (TMDB)
        Column(Modifier.padding(top = TrendingTop).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                trending.isNotEmpty() -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        RowTitle("Trending this week")
                        BasicText(
                            "Data from TMDB",
                            style = TextStyle(color = CardText, fontSize = 12.sp, shadow = SoftShadow),
                        )
                    }
                    ScrollingRow {
                        trending.forEach { item ->
                            TrendingTile(item = item, onClick = { onTrending(item) })
                        }
                    }
                }
                !tmdbLinked -> {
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
                    text = app.label,
                    onClick = { onLaunch(app.packageName) },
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
    // Also re-applied whenever Home is pressed.
    val startOnContinue = continueItems.isNotEmpty()
    LaunchedEffect(focusKey, startOnContinue, favourites.isNotEmpty()) {
        runCatching { if (startOnContinue) firstContinue.requestFocus() else firstDock.requestFocus() }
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
private fun TrendingTile(item: TrendingItem, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(9.dp), modifier = Modifier.size(136.dp, 76.dp)) {
        RemoteImage(item.image, null, width = 300, height = 169, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(CardScrim))
        Column(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 9.dp, bottom = 8.dp),
        ) {
            BasicText(
                text = item.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            )
            BasicText(
                text = item.meta,
                maxLines = 1,
                style = TextStyle(color = CardText, fontSize = 11.sp),
            )
        }
    }
}
