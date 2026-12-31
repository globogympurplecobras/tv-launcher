package uk.jon.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One tile on a "See more" page. [big] = the Continue watching / New episodes card style. */
data class GridItem(
    val key: String,
    val title: String,
    val meta: String,
    val image: String?,
    val fallbackImage: String?,
    val big: Boolean,
    val progress: Float? = null,
    val badge: String? = null,
    val onClick: () -> Unit,
    val onFocused: () -> Unit = {},
    val pick: DetailRequest? = null,   // set when holding OK can add it to Tonight
)

/**
 * "See more": everything in a home-screen row as a grid that scrolls down as focus moves.
 * Back returns to the home screen. Coming back from a details page, focus returns to the tile.
 */
@Composable
fun MoreScreen(title: String, note: String?, items: List<GridItem>, returnTo: String?) {
    val firstFocus = remember { FocusRequester() }
    val backTile = remember { FocusRequester() }
    val columns = if (items.firstOrNull()?.big == true) 4 else 5

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xB305070C))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 33.dp),
    ) {
        BasicText(
            text = title,
            style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(6.dp))
        BasicText(
            (if (note != null) "$note · " else "") + "${items.size} titles · Press Back to return",
            style = TextStyle(color = CardText, fontSize = 14.sp),
        )
        Spacer(Modifier.height(18.dp))
        items.chunked(columns).forEachIndexed { rowIndex, row ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                row.forEachIndexed { colIndex, item ->
                    val mod = Modifier
                        .weight(1f)
                        .then(if (rowIndex == 0 && colIndex == 0) Modifier.focusRequester(firstFocus) else Modifier)
                        .then(if (item.key == returnTo) Modifier.focusRequester(backTile) else Modifier)
                    if (item.big) {
                        BigCard(
                            title = item.title, meta = item.meta, image = item.image, fallbackImage = item.fallbackImage,
                            progress = item.progress, badge = item.badge, onClick = item.onClick,
                            onFocused = item.onFocused, modifier = mod, fill = true,
                        )
                    } else {
                        CompactTile(
                            item.title, item.meta, item.image, item.fallbackImage, onClick = item.onClick,
                            onFocused = item.onFocused, modifier = mod, fill = true, pick = item.pick,
                        )
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }

    val backShown = returnTo != null && items.any { it.key == returnTo }
    LaunchedEffect(backShown, items.isNotEmpty()) {
        runCatching { if (backShown) backTile.requestFocus() else firstFocus.requestFocus() }
    }
}
