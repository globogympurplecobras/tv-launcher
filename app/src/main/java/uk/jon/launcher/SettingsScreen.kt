package uk.jon.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp

private val SettingWidth = 520.dp

/**
 * The launcher's own settings (Settings in the app shelf): Android settings (the escape hatch, always
 * first), night mode, and which home screen rows show and in what order. Changes apply straight away.
 * API keys still come from the Mac. Back returns to the home screen.
 */
@Composable
fun SettingsScreen(
    nightMode: NightMode,
    wallpaperTheme: WallpaperTheme,
    onWallpaperTheme: (WallpaperTheme) -> Unit,
    // TCL only (null elsewhere): screen mirroring on/off; OK opens Android's page to switch it.
    mirroring: Boolean?,
    onMirroring: () -> Unit,
    // Whether the Home button override (option B) is switched on for this device.
    homeOverride: Boolean,
    rowOrder: List<HomeRow>,
    rowsOff: Set<String>,
    rowTitle: (HomeRow) -> String,
    listsStatus: String,
    version: String,
    updateStatus: UpdateStatus,
    onAndroidSettings: () -> Unit,
    onUpdate: () -> Unit,
    onNightMode: (NightMode) -> Unit,
    onRowOrder: (List<HomeRow>) -> Unit,
    onRowsOff: (Set<String>) -> Unit,
    onRefreshLists: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xD905070C))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 33.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText("Settings", style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold))
        BasicText("TV Launcher $version · Press Back to return", style = TextStyle(color = CardText, fontSize = 14.sp))
        Spacer(Modifier.height(8.dp))

        SettingItem(
            title = "Android settings",
            value = "Wi-Fi, display, Wireless debugging…",
            onClick = onAndroidSettings,
            modifier = Modifier.focusRequester(firstFocus),
        )
        val (updateValue, updateHint) = updateText(updateStatus)
        SettingItem(
            title = "Updates",
            value = updateValue,
            hint = updateHint,
            valueColour = if (updateStatus is UpdateStatus.Available) UpdateAmber else CardText,
            onClick = onUpdate,
        )
        val notes = when (updateStatus) {
            is UpdateStatus.Available -> updateStatus.info.notes
            is UpdateStatus.Downloading -> updateStatus.info.notes
            else -> ""
        }
        if (notes.isNotBlank()) {
            BasicText(
                "What's new: $notes",
                modifier = Modifier.width(SettingWidth).padding(horizontal = 18.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color(0xB3FFFFFF), fontSize = 12.sp),
            )
        }
        SettingItem(
            title = "Night mode",
            value = nightMode.label,
            hint = "OK to change",
            onClick = {
                val all = NightMode.entries
                onNightMode(all[(all.indexOf(nightMode) + 1) % all.size])
            },
        )
        SettingItem(
            title = "Wallpaper",
            value = wallpaperTheme.label,
            hint = "OK to change · screensaver follows",
            onClick = {
                val all = WallpaperTheme.entries
                onWallpaperTheme(all[(all.indexOf(wallpaperTheme) + 1) % all.size])
            },
        )
        val context = LocalContext.current
        val linked = TvLink.linked == true
        SettingItem(
            title = "Multi-Story",
            value = if (linked) "Linked for Send to TV" else "Code: ${remember { TvLink.shownCode(context) }}",
            hint = if (linked) null else "Type it on Multi-Story's Tonight page",
            onClick = {},
        )
        if (mirroring != null) {
            SettingItem(
                title = "Screen mirroring",
                value = if (mirroring) "On" else "Off",
                hint = "OK, then Enable or Disable",
                onClick = onMirroring,
            )
        }
        if (homeOverride) {
            BasicText(
                "Home button: opens TV Launcher (Google TV's home stays installed for its Settings panel).",
                modifier = Modifier.width(SettingWidth).padding(horizontal = 18.dp),
                style = TextStyle(color = Color(0x99FFFFFF), fontSize = 12.sp),
            )
        }

        Spacer(Modifier.height(10.dp))
        SectionTitle("Home screen rows")
        BasicText(
            "OK switches a row on or off. ▲ ▼ move it up or down.",
            style = TextStyle(color = CardText, fontSize = 13.sp),
        )
        rowOrder.forEachIndexed { index, row ->
            key(row.key) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val on = row.key !in rowsOff
                    SettingItem(
                        title = rowTitle(row),
                        value = if (on) "On" else "Off",
                        valueColour = if (on) Color.White else Color(0x80FFFFFF),
                        onClick = { onRowsOff(if (on) rowsOff + row.key else rowsOff - row.key) },
                    )
                    MoveButton("▲", enabled = index > 0) {
                        onRowOrder(rowOrder.toMutableList().apply { add(index - 1, removeAt(index)) })
                    }
                    MoveButton("▼", enabled = index < rowOrder.size - 1) {
                        onRowOrder(rowOrder.toMutableList().apply { add(index + 1, removeAt(index)) })
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("Letterboxd lists")
        BasicText(
            "Add or remove lists at stremboxd.com/configure, reinstall the add-on in Stremio, then refresh here.",
            style = TextStyle(color = CardText, fontSize = 13.sp),
        )
        SettingItem(
            title = "Refresh lists",
            value = listsStatus,
            hint = "OK to refresh now",
            onClick = onRefreshLists,
        )
        Spacer(Modifier.height(6.dp))
        BasicText(
            "API keys are sent from the Mac with scripts/set-keys.sh.",
            style = TextStyle(color = Color(0x99FFFFFF), fontSize = 12.sp),
        )
    }

    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
}

/** Gold, for "update ready". */
val UpdateAmber = Color(0xFFFFD27A)

/** The Updates item's value and small hint for each update state. */
private fun updateText(status: UpdateStatus): Pair<String, String?> = when (status) {
    UpdateStatus.Idle -> "Not checked yet" to "OK to check now"
    UpdateStatus.Checking -> "Checking…" to null
    UpdateStatus.UpToDate -> "Up to date" to "OK to check again"
    is UpdateStatus.Available -> "${status.info.versionName} ready" to "OK to install"
    is UpdateStatus.Downloading -> "Downloading ${status.percent}%" to null
    is UpdateStatus.Installing -> "Installing ${status.info.versionName}" to "Press Install when asked"
    is UpdateStatus.Failed -> status.message to "OK to try again"
}

@Composable
private fun SectionTitle(text: String) {
    BasicText(text, style = TextStyle(color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
}

/** One setting: title on the left, its current value on the right. */
@Composable
private fun SettingItem(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    valueColour: Color = CardText,
) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(12.dp), modifier = modifier.width(SettingWidth).height(52.dp)) {
        Row(
            Modifier.width(SettingWidth).padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(title, style = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium))
            Column(horizontalAlignment = Alignment.End) {
                BasicText(value, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = valueColour, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                if (hint != null) BasicText(hint, maxLines = 1, style = TextStyle(color = Color(0x80FFFFFF), fontSize = 11.sp))
            }
        }
    }
}

@Composable
private fun MoveButton(symbol: String, enabled: Boolean, onClick: () -> Unit) {
    FocusSurface(
        onClick = { if (enabled) onClick() },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.size(52.dp),
    ) {
        BasicText(
            symbol,
            style = TextStyle(color = if (enabled) Color.White else Color(0x40FFFFFF), fontSize = 16.sp),
        )
    }
}
