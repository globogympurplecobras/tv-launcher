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
import androidx.compose.ui.unit.dp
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
    rowOrder: List<RowKind>,
    rowsOff: Set<RowKind>,
    version: String,
    onAndroidSettings: () -> Unit,
    onNightMode: (NightMode) -> Unit,
    onRowOrder: (List<RowKind>) -> Unit,
    onRowsOff: (Set<RowKind>) -> Unit,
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
        SettingItem(
            title = "Night mode",
            value = nightMode.label,
            hint = "OK to change",
            onClick = {
                val all = NightMode.entries
                onNightMode(all[(all.indexOf(nightMode) + 1) % all.size])
            },
        )

        Spacer(Modifier.height(10.dp))
        SectionTitle("Home screen rows")
        BasicText(
            "OK switches a row on or off. ▲ ▼ move it up or down.",
            style = TextStyle(color = CardText, fontSize = 13.sp),
        )
        rowOrder.forEachIndexed { index, kind ->
            key(kind) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val on = kind !in rowsOff
                    SettingItem(
                        title = kind.title,
                        value = if (on) "On" else "Off",
                        valueColour = if (on) Color.White else Color(0x80FFFFFF),
                        onClick = { onRowsOff(if (on) rowsOff + kind else rowsOff - kind) },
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
        Spacer(Modifier.height(6.dp))
        BasicText(
            "API keys are sent from the Mac with scripts/set-keys.sh.",
            style = TextStyle(color = Color(0x99FFFFFF), fontSize = 12.sp),
        )
    }

    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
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
                BasicText(value, style = TextStyle(color = valueColour, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                if (hint != null) BasicText(hint, style = TextStyle(color = Color(0x80FFFFFF), fontSize = 11.sp))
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
