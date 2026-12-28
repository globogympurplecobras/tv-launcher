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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

enum class Phase { DAWN, DAY, DUSK, NIGHT }

// Sun times and weather are for the place set in app/build.gradle.kts: close enough for the sun (within about half an hour) anywhere in the UK.
const val LATITUDE = BuildConfig.LATITUDE
const val LONGITUDE = BuildConfig.LONGITUDE

/**
 * Time of day from the real sunrise and sunset (worked out on the device, no internet needed):
 * dawn from an hour before sunrise to 1½ hours after, dusk from an hour before sunset to 45 minutes
 * after, day in between, night otherwise. So in winter dusk starts mid-afternoon.
 */
fun phaseFor(now: LocalDateTime): Phase {
    val sun = sunTimes(now.toLocalDate()) ?: return when (now.hour) {
        in 5..7 -> Phase.DAWN
        in 8..16 -> Phase.DAY
        in 17..19 -> Phase.DUSK
        else -> Phase.NIGHT
    }
    val (rise, set) = sun
    val m = now.hour * 60 + now.minute
    return when {
        m >= rise - 60 && m < rise + 90 -> Phase.DAWN
        m >= rise + 90 && m < set - 60 -> Phase.DAY
        m >= set - 60 && m < set + 45 -> Phase.DUSK
        else -> Phase.NIGHT
    }
}

/** Sunrise and sunset as minutes after local midnight (standard sunrise equation), or null if none that day. */
fun sunTimes(date: LocalDate): Pair<Int, Int>? {
    val n = (date.toEpochDay() - 10957).toDouble()            // days since 1 Jan 2000
    val jStar = n - LONGITUDE / 360.0
    val mDeg = (357.5291 + 0.98560028 * jStar).mod(360.0)
    val m = Math.toRadians(mDeg)
    val c = 1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m)
    val lambda = Math.toRadians((mDeg + c + 180.0 + 102.9372).mod(360.0))
    val transit = 2451545.0 + jStar + 0.0053 * sin(m) - 0.0069 * sin(2 * lambda)
    val sinDec = sin(lambda) * sin(Math.toRadians(23.4397))
    val cosDec = cos(asin(sinDec))
    val phi = Math.toRadians(LATITUDE)
    val cosW = (sin(Math.toRadians(-0.833)) - sin(phi) * sinDec) / (cos(phi) * cosDec)
    if (cosW < -1.0 || cosW > 1.0) return null
    val halfDay = Math.toDegrees(acos(cosW)) / 360.0
    fun minutes(julian: Double): Int {
        val t = Instant.ofEpochMilli(((julian - 2440587.5) * 86_400_000).toLong()).atZone(ZoneId.systemDefault()).toLocalTime()
        return t.hour * 60 + t.minute
    }
    return minutes(transit - halfDay) to minutes(transit + halfDay)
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
fun LandscapeWallpaper(phase: Phase, modifier: Modifier = Modifier, scrim: Float = 1f) {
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

        drawScrims(p.topScrim * scrim, p.midScrim * scrim, p.bottomScrim * scrim)
    }
}

/**
 * A real photo filling the screen, darkened top and bottom so the clock and dock stay readable.
 * [scrim] 0..1 fades the darkening (0 in the wallpaper-only view).
 */
@Composable
fun PhotoWallpaper(photo: ImageBitmap, modifier: Modifier = Modifier, scrim: Float = 1f) {
    Box(modifier.fillMaxSize()) {
        Image(
            bitmap = photo,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (scrim > 0f) Canvas(Modifier.fillMaxSize()) {
            drawScrims(top = 0.5f * scrim, mid = 0.45f * scrim, bottom = 0.82f * scrim)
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

/**
 * Night mode: a warm, dark wash over the wallpaper (launcher only; the TV's own backlight isn't touched).
 * [amount] 0..1 so it can fade in and out.
 */
@Composable
fun NightOverlay(amount: Float, modifier: Modifier = Modifier) {
    if (amount <= 0f) return
    Canvas(modifier.fillMaxSize()) {
        // Dark amber: darkens and warms at the same time (no blend modes, so it's cheap and predictable).
        drawRect(NightWash, alpha = 0.45f * amount)
    }
}

private val NightWash = Color(0xFF2B1503)

/** Whether night mode is on right now for [mode]: automatic follows the night phase (dusk + 45 min until dawn). */
fun nightActive(mode: NightMode, phase: Phase): Boolean = when (mode) {
    NightMode.ON -> true
    NightMode.OFF -> false
    NightMode.AUTO -> phase == Phase.NIGHT
}
