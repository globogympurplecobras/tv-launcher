package uk.jon.launcher

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Glass = Color(0x940A0C12)
val Ink = Color(0xFFF1F3F7)

private val SelectKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

/**
 * The one focus style used everywhere (from design revision 3):
 * white ring + soft dark glow + slight zoom when selected with the remote.
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    background: Color = Glass,
    onLongClick: (() -> Unit)? = null,
    focusScale: Float = 1.06f,
    content: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    // Set when a long press fired, so letting go of OK doesn't also count as a click.
    var longPressed by remember { mutableStateOf(false) }
    // Only a press that started here counts, so a key released after focus moved (e.g. when a
    // long press opens the app picker) doesn't select whatever is now focused.
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) focusScale else 1f, label = "focusScale")
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(if (focused) 14.dp else 0.dp, shape, clip = false)
            .clip(shape)
            .background(background)
            .then(if (focused) Modifier.border(2.dp, Color.White, shape) else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) pressed = false
            }
            .onKeyEvent { event ->
                when {
                    event.key in SelectKeys -> {
                        if (event.type == KeyEventType.KeyDown) {
                            if (event.nativeKeyEvent.repeatCount == 0) pressed = true
                            // Holding OK makes the remote repeat the key; the first repeat (~0.5s) is a long press.
                            if (onLongClick != null && event.nativeKeyEvent.repeatCount == 1 && !longPressed) {
                                longPressed = true
                                onLongClick()
                            }
                        } else if (event.type == KeyEventType.KeyUp) {
                            if (longPressed) longPressed = false else if (pressed) onClick()
                            pressed = false
                        }
                        true
                    }
                    event.key == Key.Menu && onLongClick != null -> {
                        if (event.type == KeyEventType.KeyUp) onLongClick()
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
fun Pill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(50), modifier = modifier, onLongClick = onLongClick) {
        BasicText(
            text = text,
            modifier = Modifier.padding(horizontal = 17.dp, vertical = 10.dp),
            style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium),
        )
    }
}
