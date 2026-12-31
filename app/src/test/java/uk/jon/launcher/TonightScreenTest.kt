package uk.jon.launcher

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.espresso.IdlingPolicies
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Presses the remote's buttons through Tonight on a pretend 960x540 TV, with made-up titles. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TonightScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = rule.activity

    @Before fun shortWait() = IdlingPolicies.setMasterPolicyTimeout(8, TimeUnit.SECONDS)

    @Test fun aPictureAlone() {
        rule.setContent { RemoteImage(null, null, 10, 10, Modifier.fillMaxSize()) }
        rule.waitForIdle()
    }

    @Test fun aPillAlone() {
        rule.setContent { Pill("Hello", onClick = {}) }
        rule.waitForIdle()
        press(Key.Tab)
    }

    private fun focusedText(): String = rule.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString { n ->
        n.boundsInRoot.toString() + (n.config.getOrNull(SemanticsProperties.Text) ?: n.children.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() })
    }

    @Test fun diagTwoPills() {
        val r = FocusRequester()
        rule.setContent {
            Row(Modifier.fillMaxSize()) { Pill("One", {}, Modifier.focusRequester(r)); Pill("Two", {}) }
            LaunchedEffect(Unit) { r.requestFocus() }
        }
        val a = focusedText(); press(Key.DirectionRight); val b = focusedText(); press(Key.Tab)
        throw AssertionError("diag start[$a] right[$b] tab[${focusedText()}] touch=${rule.activity.window.decorView.isInTouchMode} size=${rule.onRoot().fetchSemanticsNode().size}")
    }

    @Test fun diagDoors() {
        start(3)
        val a = focusedText(); press(Key.DirectionRight); val b = focusedText(); press(Key.DirectionDown); val c = focusedText(); press(Key.Tab)
        throw AssertionError("diag start[$a] right[$b] down[$c] tab[${focusedText()}]")
    }

    private fun title(n: Int) = DetailRequest("movie", n, "tt000$n", "Film $n", null, "Search", "search:movie:$n")

    private fun info(n: Int) = TonightInfo(
        TitleDetails(
            tmdbId = n, title = "Film $n", meta = "2026  ·  1h 50m", overview = "About film $n.", creditLabel = "Director", creditNames = "Someone",
            cast = listOf(CastMember("Actor $n", "Role", null)), backdrop = null, imdbId = "tt000$n", trailerKey = "abc", rottenTomatoes = "9$n%",
            imdbRating = "7.$n", ratingsVia = "OMDb",
        ),
        styles = listOf("Whodunnit"), stills = listOf("http://localhost:1/a.jpg", "http://localhost:1/b.jpg"),
        letterboxd = LetterboxdScore("3.$n", "1K"), friends = listOf(FriendRating("Asha", 3.5)),
    )

    private fun start(count: Int): Shortlist {
        val list = Shortlist(context)
        (1..count).forEach { list.toggle(title(it)); list.loaded(title(it), info(it)) }
        rule.setContent { TonightScreen(list, onClose = { closed = true }) }
        rule.waitForIdle()
        return list
    }

    private var closed = false

    private fun press(k1: Key, k2: Key? = null, k3: Key? = null, k4: Key? = null, k5: Key? = null, k6: Key? = null) = listOfNotNull(k1, k2, k3, k4, k5, k6).forEach {
        rule.onRoot().performKeyInput { pressKey(it) }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    private fun hold(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key); advanceEventTime(560); keyUp(key) }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    private fun shows(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun see(text: String) = assertTrue("should show: $text", shows(text))

    @Test fun doorsOpenAndClose() {
        start(5)
        see("OK opens a title")
        press(Key.DirectionRight, Key.DirectionRight, Key.DirectionCenter)
        see("About film 3.")
        see("Whodunnit")
        see("Asha")
        back()
        see("OK opens a title")
        press(Key.DirectionCenter)
        see("About film 3.")   // Back returned to the same door
        press(Key.DirectionRight, Key.DirectionCenter)
        see("2 of 2")          // stills
        back()
        see("Back to the doors")
        back()
        back()
        assertTrue(closed)
    }

    @Test fun holdingOkRemovesADoor() {
        val list = start(3)
        press(Key.DirectionRight)
        hold(Key.DirectionCenter)
        assertEquals(listOf("Film 1", "Film 3"), list.picks.map { it.title })
        see("OK opens a title")
        hold(Key.DirectionCenter)
        hold(Key.DirectionCenter)
        see("What are we watching tonight?")
    }

    @Test fun voteAndWatch() {
        start(3)
        press(Key.DirectionDown, Key.DirectionCenter)
        see("Vote 1")
        press(Key.DirectionRight, Key.DirectionCenter, Key.DirectionCenter)
        see("2 votes")
        press(Key.DirectionDown, Key.DirectionCenter)
        see("Tonight we're watching")
        see("Film 2")
        press(Key.DirectionCenter)
        assertEquals("stremio:///detail/movie/tt0002", shadowOf(rule.activity.application).nextStartedActivity?.dataString)
    }

    @Test fun tieCanBeLeftToTheTv() {
        start(3)
        press(Key.DirectionDown, Key.DirectionCenter, Key.DirectionCenter, Key.DirectionRight, Key.DirectionCenter, Key.DirectionDown)
        press(Key.DirectionLeft, Key.DirectionCenter)
        see("It's a tie")
        assertTrue("the loser is gone", !shows("Film 3"))
        press(Key.DirectionDown, Key.DirectionCenter)
        see("Tonight we're watching")
    }

    @Test fun oneTitleSkipsTheVote() {
        start(1)
        press(Key.DirectionDown, Key.DirectionCenter)
        see("Tonight we're watching")
    }

    @Test fun shortlistIsKeptAndStopsAtFive() {
        val list = Shortlist(context)
        (1..6).forEach { list.toggle(title(it)) }
        assertEquals(5, list.picks.size)
        val again = Shortlist(context)
        again.dropIfOld()
        assertEquals(5, again.picks.size)
        again.toggle(title(2))
        assertEquals(4, Shortlist(context).picks.size)
    }

    @Test fun holdingOkOnATilePicksIt() {
        val list = Shortlist(context)
        var clicked = false
        rule.setContent {
            CompositionLocalProvider(LocalShortlist provides list) {
                Box(Modifier.fillMaxSize()) { CompactTile("Film 1", "Film", null, null, onClick = { clicked = true }, pick = title(1)) }
            }
        }
        press(Key.Tab)
        hold(Key.DirectionCenter)
        assertEquals(1, list.picks.size)
        assertTrue("holding doesn't also open it", !clicked)
        press(Key.DirectionCenter)
        assertTrue(clicked)
    }

    @Test fun theWholeLauncherStarts() {
        rule.setContent { LauncherApp(resumeTick = 0, homeTick = 0, homeAgain = false, keyTick = 0, isHome = true, onExit = {}) }
        rule.mainClock.advanceTimeBy(1000)
        press(Key.DirectionLeft)   // any button skips the start-up animation
        see("Tonight")
    }
}
