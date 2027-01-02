package uk.jon.launcher

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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

    private fun focusedText(): String = rule.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString { n ->
        n.boundsInRoot.toString() + (n.config.getOrNull(SemanticsProperties.Text) ?: n.children.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() })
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
        rule.setContent { key(list.arrivals) { TonightScreen(list, onClose = { closed = true }) } }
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

    private fun everything() = rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString(" / ") + " focus: " + focusedText()

    private fun shows(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun see(text: String) = assertTrue("should show: $text; shows ${everything()}", shows(text))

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

    @Test fun doorsNeverChangeHeight() {
        start(3)
        fun fullHeight(at: String) = assertTrue("$at: ${focusedText()}", focusedText().contains(", 0.0, ") && focusedText().contains(", 1080.0)"))
        fullHeight("at rest")
        rule.mainClock.autoAdvance = false
        rule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(150)
        fullHeight("opening")
        rule.mainClock.autoAdvance = true
        press(Key.DirectionUp)
        see("Back to the doors")
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        repeat(8) {   // about 130 ms, letting the screen react to each frame
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
        }
        fullHeight("closing")
        rule.mainClock.autoAdvance = true
    }

    private val answer = """{"sentAt":1798882104209,"age":3,"picks":[
        {"type":"movie","id":"603","title":"The Matrix","year":1999,"coverUrl":"https://image.tmdb.org/a.jpg"},
        {"type":"tv","id":"5","title":"Viaduct","year":null,"coverUrl":null},{"type":"book","id":"9","title":"No"}]}"""

    @Test fun aSentListReplacesTheOneHere() {
        val list = start(3)
        press(Key.DirectionDown, Key.DirectionCenter, Key.DirectionCenter)
        see("1 vote")
        val sent = TvLink.read(answer)!!
        assertEquals(listOf("The Matrix", "Viaduct"), sent.picks.map { it.title })
        assertEquals(listOf(603, 5), sent.picks.map { it.tmdbId })
        assertEquals(null, sent.picks[1].image)
        rule.runOnUiThread { list.receive(sent) }
        rule.waitForIdle()
        see("The Matrix")
        see("OK opens a title")   // back to the doors, with the old votes gone
        assertEquals(2, Shortlist(context).picks.size)
        assertEquals(1798882104209, Prefs.tvSentAt(context))
        assertEquals(null, TvLink.read("<html>"))
    }

    @Test fun theCodeIsShownAndStaysTheSame() {
        start(0)
        val code = TvLink.shownCode(context)
        assertTrue(code, Regex("[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){2}").matches(code))
        see(code)
        assertEquals(code, TvLink.shownCode(context))
    }

    @Test fun movingAlongTheButtons() {
        start(3)
        press(Key.DirectionDown, Key.DirectionRight)
        assertTrue(focusedText(), focusedText().contains("Clear"))
        press(Key.DirectionRight, Key.DirectionLeft)
        assertTrue(focusedText(), focusedText().contains("Vote"))
        press(Key.DirectionUp, Key.DirectionRight)
        assertTrue(focusedText(), focusedText().contains("Film 2"))
    }

    @Test fun holdingOkRemovesADoor() {
        val list = start(3)
        assertTrue("starts on the first door", focusedText().contains("Film 1"))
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
