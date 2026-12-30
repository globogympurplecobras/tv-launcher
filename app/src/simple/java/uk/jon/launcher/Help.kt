package uk.jon.launcher

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.Inet4Address

/** A button on a help page that does the thing it's about. */
enum class HelpAction(val label: String) { LIVE_TV("Try Live TV now"), WIFI("Open Wi-Fi settings") }

/** One question and its answer: at most four short steps, so a page never needs scrolling. */
class HelpTopic(val question: String, val steps: List<String>, val action: HelpAction? = null)

val HelpTopics = listOf(
    HelpTopic("The subtitles are wrong, or I want them on or off", listOf(
        "While the programme is playing, press the middle button on the remote.",
        "Move to the speech bubble, or the word Subtitles, and press OK.",
        "Choose English, or Off if you don't want any.",
        "Press Back to return to the programme.",
    )),
    HelpTopic("A voice is describing what's happening", listOf(
        "This is called Audio Description. It's easy to turn on by accident.",
        "While the programme is playing, press the middle button on the remote.",
        "Look for Audio, Language or AD. Turn Audio Description off, or choose English without it.",
        "If it happens on live TV, the setting is on the TV's own remote instead.",
    )),
    HelpTopic("An app is stuck or won't play", listOf(
        "Press Home, then open the app again.",
        "Try a different app. If that one works, the problem is with the first app, so try it again later.",
        "If nothing works, unplug the small streaming box for 10 seconds, then plug it back in.",
        "Wait a minute for the tiles to come back. Don't press the button on the back of the box.",
    )),
    HelpTopic("An app is asking me to sign in", listOf(
        "Nothing is broken. Apps sometimes ask you to sign in again.",
        "If it shows a code, follow what it says on your phone, using your usual account.",
        "If you don't know the password, press Home and ring Jon.",
        "Don't type in bank card details.",
    )),
    HelpTopic("It's asking who's watching", listOf(
        "Move to your name and press OK.",
        "Don't choose Kids. It hides most programmes.",
        "If you chose the wrong one, close the app with Back and open it again.",
    )),
    HelpTopic("Live TV won't come on", listOf(
        "Press the Live TV tile again and wait 10 seconds.",
        "If it still doesn't work, unplug the TV at the wall for 30 seconds, then turn it back on.",
        "Wait two minutes, then try the tile again.",
        "You can always use the TV's own remote to watch live TV.",
    ), HelpAction.LIVE_TV),
    HelpTopic("How do I change channel, or get back here?", listOf(
        "On live TV, use the TV's own remote to change channel.",
        "To come back to the tiles, press Home on this remote.",
        "If nothing happens, press Home again. It sometimes needs two presses.",
    )),
    HelpTopic("There's no sound, or it's too quiet", listOf(
        "Check that the sound isn't muted. Press Volume Up a few times.",
        "Try the volume on the TV's remote and the soundbar's remote as well.",
        "Check that the soundbar is switched on.",
        "Try a different app or live TV, to see if they have sound.",
    )),
    HelpTopic("It says there's no internet", listOf(
        "Check that the internet works on your phone at home. If it doesn't, restart the internet router and wait five minutes.",
        "If only the TV is affected, unplug the small streaming box for 10 seconds, then plug it back in.",
        "If it says the Wi-Fi password is wrong, unplug the box before typing it again.",
        "Live TV still works from the TV's own remote.",
    ), HelpAction.WIFI),
    HelpTopic("A tile has changed or disappeared", listOf(
        "Holding OK on a tile for 3 seconds lets you change it, so it's easy to do by accident.",
        "To put it back, move to that tile and hold OK for 3 seconds.",
        "Choose the app you want from the list and press OK.",
        "If Live TV has disappeared, ring Jon.",
    )),
    HelpTopic("Is this message a scam?", listOf(
        "Never ring a phone number that appears on the TV.",
        "Never pay, or type in bank card details, because a message tells you to.",
        "Never let anyone who rings you connect to your TV, phone or computer.",
        "Press Home to get rid of the message, then ring Jon.",
    )),
)

/** Where the help pages are: [topic] null for the list, [HelpTopics].size for the page with the details. */
@Composable
fun HelpScreen(topic: Int?, startAt: Int, onTopic: (Int?) -> Unit, onAction: (HelpAction) -> Unit, liveTvReady: Boolean) {
    when {
        topic == null -> HelpList(startAt, onTopic)
        topic >= HelpTopics.size -> HelpDetails(onDone = { onTopic(null) })
        else -> HelpAnswer(
            HelpTopics[topic],
            onDone = { onTopic(null) },
            onAction = onAction,
            liveTvReady = liveTvReady,
        )
    }
}

private val Panel = Color(0xF205070C)

@Composable
private fun HelpList(startAt: Int, onTopic: (Int) -> Unit) {
    val focus = remember { List(HelpTopics.size + 1) { FocusRequester() } }
    Column(
        Modifier.fillMaxSize().background(Panel).verticalScroll(rememberScrollState()).padding(horizontal = 48.dp, vertical = 33.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText("Help", style = TextStyle(color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.SemiBold))
        BasicText("What's the matter? Choose one and press OK. Press Back to return.", style = TextStyle(color = CardText, fontSize = 20.sp))
        (HelpTopics.map { it.question } + "Show this to Jon").forEachIndexed { i, question ->
            HelpButton(question, onClick = { onTopic(i) }, modifier = Modifier.fillMaxWidth().focusRequester(focus[i]))
        }
    }
    LaunchedEffect(Unit) { runCatching { focus[startAt.coerceIn(focus.indices)].requestFocus() } }
}

@Composable
private fun HelpAnswer(topic: HelpTopic, onDone: () -> Unit, onAction: (HelpAction) -> Unit, liveTvReady: Boolean) {
    val first = remember { FocusRequester() }
    HelpPage(topic.question) {
        topic.steps.forEachIndexed { i, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                BasicText("${i + 1}", modifier = Modifier.width(24.dp), style = TextStyle(color = Color(0xFFFFC35C), fontSize = 23.sp, fontWeight = FontWeight.SemiBold))
                BasicText(step, modifier = Modifier.weight(1f), style = TextStyle(color = Color.White, fontSize = 23.sp, lineHeight = 30.sp))
            }
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            HelpButton("Back to Help", onClick = onDone, modifier = Modifier.focusRequester(first))
            topic.action?.takeIf { it != HelpAction.LIVE_TV || liveTvReady }?.let { HelpButton(it.label, onClick = { onAction(it) }) }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** To hold up to the camera on a video call. */
@Composable
private fun HelpDetails(onDone: () -> Unit) {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    val lines = remember { details(context) }
    HelpPage("Show this to Jon") {
        lines.forEach { (name, value) ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                BasicText(name, modifier = Modifier.width(190.dp), style = TextStyle(color = CardText, fontSize = 22.sp))
                BasicText(value, modifier = Modifier.weight(1f), style = TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium))
            }
        }
        HelpButton("Back to Help", onClick = onDone, modifier = Modifier.padding(top = 10.dp).focusRequester(first))
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

private fun details(context: Context): List<Pair<String, String>> {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val network = connectivity.activeNetwork
    val address = connectivity.getLinkProperties(network)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address }?.hostAddress
    val up = SystemClock.elapsedRealtime() / 60_000
    val tv = LiveTv.chosen(context)
    return listOf(
        "Simple TV" to AppRepository.versionName(context),
        "Box" to "${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        "Internet" to if (network == null) "Not connected" else "Connected",
        "Box's address" to (address ?: "None"),
        "Live TV" to if (tv == null) "Not set up" else "${tv.name}, ${tv.host}",
        "Switched on for" to if (up < 60) "$up minutes" else if (up < 2 * 1440) "${up / 60} hours" else "${up / 1440} days",
    )
}

@Composable
private fun HelpPage(title: String, content: @Composable () -> Unit) {
    // Scrolls only if a page ever turns out too long, so the button can always be reached.
    Column(
        Modifier.fillMaxSize().background(Panel).verticalScroll(rememberScrollState()).padding(horizontal = 48.dp, vertical = 33.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BasicText(title, style = TextStyle(color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.SemiBold))
        content()
    }
}

@Composable
private fun HelpButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(14.dp), modifier = modifier) {
        BasicText(text, modifier = Modifier.padding(horizontal = 22.dp, vertical = 13.dp), style = TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium))
    }
}
