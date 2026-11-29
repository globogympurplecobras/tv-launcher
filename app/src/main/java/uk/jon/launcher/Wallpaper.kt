package uk.jon.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale

enum class Phase { DAWN, DAY, DUSK, NIGHT }

/** Simple fixed times for now; sunrise/sunset-based switching comes later. */
fun phaseFor(hour: Int): Phase = when (hour) {
    in 5..7 -> Phase.DAWN
    in 8..16 -> Phase.DAY
    in 17..19 -> Phase.DUSK
    else -> Phase.NIGHT
}

private data class Palette(
    val sky: Color,
    val sun: Color,
    val sunX: Float,
    val sunY: Float,
    val sunR: Float,
    val far: Color,
    val mid: Color,
    val near: Color,
    val topScrim: Float,
    val midScrim: Float,
    val bottomScrim: Float,
)

// Same colours as mockup D3 on the design canvas (positions are in a 1280×720 frame).
private val palettes = mapOf(
    Phase.DAWN to Palette(Color(0xFFF2C4A2), Color(0xFFFFE9CF), 940f, 395f, 54f, Color(0xFFC79AA0), Color(0xFF8C6D86), Color(0xFF463A52), 0.38f, 0.5f, 0.82f),
    Phase.DAY to Palette(Color(0xFF9CC8E6), Color(0xFFFFF6DA), 960f, 130f, 46f, Color(0xFF9CB6C7), Color(0xFF5E8883), Color(0xFF2C5043), 0.42f, 0.5f, 0.82f),
    Phase.DUSK to Palette(Color(0xFFE39B70), Color(0xFFFFD28E), 900f, 360f, 62f, Color(0xFFB3667A), Color(0xFF6C3F62), Color(0xFF2C213D), 0.3f, 0.42f, 0.75f),
    Phase.NIGHT to Palette(Color(0xFF131A2C), Color(0xFFE6E9F0), 300f, 130f, 30f, Color(0xFF252F48), Color(0xFF1A2136), Color(0xFF0F131E), 0f, 0.2f, 0.5f),
)

private val ScrimColour = Color(0xFF05070C)

private val farRidge = listOf(0f to 430f, 160f to 350f, 300f to 410f, 470f to 300f, 640f to 390f, 820f to 320f, 1000f to 400f, 1150f to 340f, 1280f to 380f)
private val midRidge = listOf(0f to 500f, 200f to 430f, 380f to 490f, 560f to 420f, 760f to 500f, 940f to 440f, 1120f to 500f, 1280f to 450f)

@Composable
fun LandscapeWallpaper(phase: Phase, modifier: Modifier = Modifier) {
    val p = palettes.getValue(phase)
    Canvas(modifier.fillMaxSize()) {
        val sx = size.width / 1280f
        val sy = size.height / 720f

        fun ridge(points: List<Pair<Float, Float>>): Path = Path().apply {
            moveTo(points.first().first * sx, points.first().second * sy)
            for ((x, y) in points.drop(1)) lineTo(x * sx, y * sy)
            lineTo(1280f * sx, 720f * sy)
            lineTo(0f, 720f * sy)
            close()
        }

        drawRect(p.sky)
        drawCircle(p.sun, radius = p.sunR * sx, center = Offset(p.sunX * sx, p.sunY * sy))
        drawPath(ridge(farRidge), p.far)
        drawPath(ridge(midRidge), p.mid)
        val near = Path().apply {
            moveTo(0f, 580f * sy)
            cubicTo(200f * sx, 540f * sy, 420f * sx, 600f * sy, 640f * sx, 560f * sy)
            cubicTo(860f * sx, 520f * sy, 1060f * sx, 590f * sy, 1280f * sx, 550f * sy)
            lineTo(1280f * sx, 720f * sy)
            lineTo(0f, 720f * sy)
            close()
        }
        drawPath(near, p.near)

        drawScrims(p.topScrim, p.midScrim, p.bottomScrim)
    }
}

/** A real photo filling the screen, darkened top and bottom so the clock and dock stay readable. */
@Composable
fun PhotoWallpaper(photo: ImageBitmap, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        Image(
            bitmap = photo,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(Modifier.fillMaxSize()) {
            drawScrims(top = 0.5f, mid = 0.45f, bottom = 0.82f)
        }
    }
}

// Darken only the top (behind the clock) and bottom (behind the rows), so the middle of the picture stays bright.
private fun DrawScope.drawScrims(top: Float, mid: Float, bottom: Float) {
    drawRect(
        Brush.verticalGradient(
            0f to ScrimColour.copy(alpha = top),
            0.32f to Color.Transparent,
        )
    )
    drawRect(
        Brush.verticalGradient(
            0.3f to Color.Transparent,
            0.62f to ScrimColour.copy(alpha = mid),
            1f to ScrimColour.copy(alpha = bottom),
        )
    )
}
