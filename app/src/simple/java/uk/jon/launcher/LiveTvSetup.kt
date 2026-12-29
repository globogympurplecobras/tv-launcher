package uk.jon.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Settings → Live TV: choose the TV, type its code, then find the command it listens to. */
@Composable
fun LiveTvSetup(tileOn: Boolean, onTile: (Boolean) -> Unit) {
    val context = LocalContext.current
    // The phone page is there for as long as this screen is.
    val phone = remember { LiveTv.openPhonePage(context) }
    DisposableEffect(Unit) { onDispose { phone?.first?.close() } }
    Column(
        Modifier.fillMaxSize().background(Color(0xF205070C)).padding(horizontal = 48.dp, vertical = 33.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BasicText("Live TV", style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold))
        when (val step = LiveTv.step) {
            LiveTvStep.Choose -> ChooseTv()
            is LiveTvStep.Ready -> GetReady(step, phone?.second)
            is LiveTvStep.Connecting -> Say("Asking ${step.tv.name} for a code…")
            is LiveTvStep.Code -> EnterCode(step)
            is LiveTvStep.Try -> TryIt(step, onKept = { onTile(true) })
            is LiveTvStep.Done -> {
                Say("${step.tv.name} is set up. The Live TV tile switches it to its own channels. Press Home to come back here.")
                val first = remember { FocusRequester() }
                SettingItem(
                    title = "Live TV tile",
                    value = if (tileOn) "On" else "Off",
                    hint = "OK to turn ${if (tileOn) "off" else "on"}",
                    onClick = { onTile(!tileOn) },
                    modifier = Modifier.focusRequester(first),
                )
                SettingItem(title = "It opens the wrong thing", value = "Change", hint = "Try the other ways of switching", onClick = { LiveTv.nextWay(step.tv, -1) })
                SettingItem(title = "Set up again", value = "Start", hint = "For a different TV, or if it stops working", onClick = { LiveTv.startAgain() })
                LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { if (LiveTv.step is LiveTvStep.Code) LiveTv.stopPairing() } }
}

@Composable
private fun Say(text: String, colour: Color = CardText) {
    BasicText(text, modifier = Modifier.width(620.dp), style = TextStyle(color = colour, fontSize = 18.sp, lineHeight = 25.sp))
}

@Composable
private fun ChooseTv() {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    Say(if (LiveTv.found.isEmpty()) "Looking for the TV… It has to be switched on and on the same Wi-Fi." else "Choose the TV this box is plugged into.")
    LiveTv.found.forEachIndexed { i, tv ->
        SettingItem(
            title = tv.name,
            value = tv.host,
            hint = "OK to choose",
            onClick = { LiveTv.choose(tv) },
            modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
        )
    }
    LaunchedEffect(LiveTv.found.isEmpty()) { if (LiveTv.found.isNotEmpty()) runCatching { first.requestFocus() } }
    DisposableEffect(Unit) {
        val search = LiveTv.search(context)
        onDispose { search.stop() }
    }
}

/** Before the TV shows its code, which usually covers this screen. */
@Composable
private fun GetReady(step: LiveTvStep.Ready, address: String?) {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    if (address != null) {
        Say("${step.tv.name} will show a code that covers this screen, so you type it on a phone. On a phone that's on the same Wi-Fi, open:")
        BasicText(address, style = TextStyle(color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.SemiBold))
        Say("Then press \"Show the code\" on the phone. You don't need to press anything here.")
    } else {
        Say("${step.tv.name} will show a 6-character code.")
    }
    SettingItem(
        title = "No phone: use this remote instead",
        value = "Show code",
        hint = "Only if the code doesn't cover this screen",
        onClick = { LiveTv.pair(context, step.tv) },
        modifier = Modifier.focusRequester(first),
    )
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun EnterCode(step: LiveTvStep.Code) {
    val context = LocalContext.current
    var typed by remember(step) { mutableStateOf("") }
    val first = remember { FocusRequester() }
    if (step.checking) {
        Say("Checking the code…")
        return
    }
    if (step.over) {
        Say(step.problem.orEmpty(), Color(0xFFFFC35C))
        SettingItem(title = "Start again", value = "New code", hint = "OK to go back a step", onClick = { LiveTv.choose(step.tv) }, modifier = Modifier.focusRequester(first))
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        return
    }
    Say("Type the 6-character code that ${step.tv.name} is showing.")
    BasicText(
        typed.padEnd(6, '–').toList().joinToString("  "),
        style = TextStyle(color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.SemiBold),
    )
    "0123456789ABCDEF".chunked(8).forEachIndexed { r, row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEachIndexed { c, key ->
                FocusSurface(
                    onClick = {
                        if (typed.length < 6) typed += key
                        if (typed.length == 6) LiveTv.enterCode(context, typed)
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(56.dp).then(if (r == 0 && c == 0) Modifier.focusRequester(first) else Modifier),
                ) {
                    BasicText("$key", modifier = Modifier.align(Alignment.Center), style = TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium))
                }
            }
        }
    }
    Pill("Delete", onClick = { typed = typed.dropLast(1) })
    if (step.problem != null) Say(step.problem, Color(0xFFFFC35C))
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun TryIt(step: LiveTvStep.Try, onKept: () -> Unit) {
    val context = LocalContext.current
    val first = remember(step) { FocusRequester() }
    if (!step.sent) {
        Say(
            (if (step.way == 0) "Paired with ${step.tv.name}. " else "Let's try another way (${step.way + 1} of ${LiveTv.wayCount}). ") +
                "Press OK, and the TV should switch to its own channels. Give it a few seconds, then press Home to come back here."
        )
        SettingItem(title = "Switch to live TV", value = "Try it", hint = "Then press Home", onClick = { LiveTv.tryWay(context, step.tv, step.way) }, modifier = Modifier.focusRequester(first))
        if (step.problem != null) {
            SettingItem(title = "Skip this way", value = "Next", hint = "Try another way", onClick = { LiveTv.nextWay(step.tv, step.way) })
            Say(step.problem, Color(0xFFFFC35C))
        }
    } else {
        Say("Did the TV switch to live TV? (Way ${step.way + 1} of ${LiveTv.wayCount})" + if (step.opened != null) "\nThe TV says it's showing: ${step.opened}" else "")
        SettingItem(
            title = "Yes, it worked",
            value = "Finish",
            hint = "Puts Live TV first on the tiles",
            onClick = {
                LiveTv.keep(context, step.tv, step.way)
                onKept()
            },
            modifier = Modifier.focusRequester(first),
        )
        SettingItem(title = "No, nothing or something else happened", value = "Next", hint = "Try another way", onClick = { LiveTv.nextWay(step.tv, step.way) })
    }
    LaunchedEffect(step) { runCatching { first.requestFocus() } }
}

/** A plain TV set with an aerial, for the Live TV tile. */
@Composable
fun LiveTvPicture(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = size.height / 10f
        val left = size.width / 2 - 6 * u
        val line = Stroke(width = 0.7f * u, cap = StrokeCap.Round)
        drawLine(Color.White, Offset(size.width / 2, 3 * u), Offset(size.width / 2 - 2.6f * u, 0.5f * u), line.width, StrokeCap.Round)
        drawLine(Color.White, Offset(size.width / 2, 3 * u), Offset(size.width / 2 + 2.6f * u, 0.5f * u), line.width, StrokeCap.Round)
        drawRoundRect(Color.White, Offset(left, 3 * u), Size(12 * u, 6.6f * u), CornerRadius(1.2f * u), line)
    }
}
