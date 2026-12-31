package uk.jon.launcher

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val KEY_COLUMNS = 6
private val KeySize = 42.dp
private val KeyGap = 6.dp
private val KeyboardWidth = KeySize * KEY_COLUMNS + KeyGap * (KEY_COLUMNS - 1)
private const val MAX_QUERY = 40
private const val RESULT_COLUMNS = 3

/** What the results side is showing. */
enum class SearchState { IDLE, SEARCHING, DONE, FAILED, NO_KEY }

/**
 * Search, opened from the app shelf: an on-screen A–Z keyboard (made for the remote) on the left,
 * results on the right. With nothing typed, the right shows Trending as suggestions. Selecting a
 * title opens its details page; Back from there returns here with the same results.
 * A keyboard plugged in (or `adb shell input text`) types too.
 */
@Composable
fun SearchScreen(
    query: String,
    state: SearchState,
    results: List<TrendingItem>,
    suggestions: List<TrendingItem>,
    returnTo: String?,
    onQuery: (String) -> Unit,
    onOpen: (TrendingItem) -> Unit,
    onFocused: (TrendingItem) -> Unit,
) {
    val firstKey = remember { FocusRequester() }
    val backTile = remember { FocusRequester() }
    val latestQuery by rememberUpdatedState(query)
    fun type(text: String) {
        val next = (latestQuery + text).trimStart().replace("  ", " ")
        if (next.length <= MAX_QUERY) onQuery(next)
    }
    fun delete() = onQuery(latestQuery.dropLast(1))

    val showing = if (query.isBlank()) suggestions else results

    Row(
        Modifier
            .fillMaxSize()
            .background(Color(0xD905070C))
            .onPreviewKeyEvent { event ->
                // A real keyboard: letters, digits and space type; Delete removes the last letter.
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val ch = event.utf16CodePoint.toChar()
                when {
                    event.key == Key.Backspace -> { delete(); true }
                    ch.isLetterOrDigit() || ch == ' ' || ch == '\'' || ch == '-' -> { type(ch.toString()); true }
                    else -> false
                }
            }
            .padding(horizontal = 48.dp, vertical = 33.dp),
    ) {
        // Left: the query and the keyboard.
        Column(Modifier.width(KeyboardWidth), verticalArrangement = Arrangement.spacedBy(KeyGap)) {
            BasicText("Search", style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold))
            Spacer(Modifier.height(4.dp))
            QueryBox(query)
            Spacer(Modifier.height(6.dp))
            val keys = ('A'..'Z').map { it.toString() } + ('1'..'9').map { it.toString() } + "0"
            keys.chunked(KEY_COLUMNS).forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
                    row.forEachIndexed { colIndex, k ->
                        KeyButton(
                            label = k,
                            onClick = { type(k.lowercase()) },
                            modifier = Modifier.size(KeySize)
                                .then(if (rowIndex == 0 && colIndex == 0) Modifier.focusRequester(firstKey) else Modifier),
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
                KeyButton("Space", onClick = { if (latestQuery.isNotEmpty()) type(" ") }, modifier = Modifier.size(KeySize * 2 + KeyGap, KeySize), small = true)
                KeyButton("⌫ Delete", onClick = { delete() }, modifier = Modifier.size(KeySize * 2 + KeyGap, KeySize), small = true)
                KeyButton("Clear", onClick = { onQuery("") }, modifier = Modifier.size(KeySize * 2 + KeyGap, KeySize), small = true)
            }
            Spacer(Modifier.height(4.dp))
            BasicText("BACK to close", style = TextStyle(color = CardText, fontSize = 12.sp))
        }

        Spacer(Modifier.width(32.dp))

        // Right: results (or Trending while nothing is typed).
        Column(Modifier.weight(1f).fillMaxHeight()) {
            val heading = when {
                query.isBlank() -> if (suggestions.isEmpty()) "Type the name of a film or series" else "Trending this week"
                state == SearchState.NO_KEY -> "Search needs the TMDB key (scripts/set-keys.sh on the Mac)"
                state == SearchState.FAILED -> "Couldn't search right now – check the internet connection"
                state == SearchState.SEARCHING && results.isEmpty() -> "Searching…"
                query.trim().length < 2 -> "Keep typing…"
                results.isEmpty() && state == SearchState.DONE -> "Nothing found for “${query.trim()}”"
                else -> "Films and series matching “${query.trim()}”"
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                BasicText(heading, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    style = TextStyle(color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
                if (showing.isNotEmpty()) BasicText("Data from TMDB", style = TextStyle(color = CardText, fontSize = 12.sp))
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                showing.chunked(RESULT_COLUMNS).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEach { item ->
                            CompactTile(
                                item.title, item.meta, item.image, null,
                                onClick = { onOpen(item) },
                                onFocused = { onFocused(item) },
                                modifier = Modifier.weight(1f)
                                    .then(if (searchKey(item) == returnTo) Modifier.focusRequester(backTile) else Modifier),
                                fill = true,
                                pick = searchRequest(item),
                            )
                        }
                        repeat(RESULT_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }

    // Opening Search starts on the keyboard; back from a details page, on the tile it came from.
    // Only checked when the screen opens, so typing later never pulls focus back to the keyboard.
    val backShown = remember { returnTo != null && showing.any { searchKey(it) == returnTo } }
    LaunchedEffect(Unit) {
        runCatching { if (backShown) backTile.requestFocus() else firstKey.requestFocus() }
    }
}

/** The typed text with a blinking cursor (or a hint while empty). */
@Composable
private fun QueryBox(query: String) {
    val blink = rememberInfiniteTransition(label = "cursor")
    val cursor by blink.animateFloat(1f, 0f, infiniteRepeatable(tween(530), RepeatMode.Reverse), label = "cursorAlpha")
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(Color(0x26FFFFFF), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchGlyph(Modifier.padding(end = 10.dp))
        if (query.isEmpty()) {
            Box(Modifier.width(2.dp).height(22.dp).graphicsLayer { alpha = cursor }.background(Color.White))
            BasicText(" Film or series", style = TextStyle(color = Color(0x99FFFFFF), fontSize = 17.sp))
        } else {
            BasicText(
                query, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                style = TextStyle(color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium),
            )
            Box(Modifier.padding(start = 1.dp).width(2.dp).height(22.dp).graphicsLayer { alpha = cursor }.background(Color.White))
        }
    }
}

@Composable
private fun KeyButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, small: Boolean = false) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(9.dp), background = Color(0x1FFFFFFF), modifier = modifier) {
        BasicText(
            label,
            style = TextStyle(color = Color.White, fontSize = if (small) 13.sp else 17.sp, fontWeight = FontWeight.Medium),
        )
    }
}

/** A drawn magnifying glass (also used on the shelf's Search tile). */
@Composable
fun SearchGlyph(modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 18.dp) {
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val w = this.size.width
        drawCircle(Color.White, radius = w * 0.3f, center = androidx.compose.ui.geometry.Offset(w * 0.42f, w * 0.42f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.12f))
        drawLine(Color.White, androidx.compose.ui.geometry.Offset(w * 0.64f, w * 0.64f), androidx.compose.ui.geometry.Offset(w * 0.92f, w * 0.92f),
            strokeWidth = w * 0.13f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}
