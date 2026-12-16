package uk.jon.launcher

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime

/**
 * Start-up splash 2B "Horizon" (design canvas "TV Launcher – Splash animations", splash-design.md):
 *
 * 0.2s  the ring and mountain-line mark draw on black
 * 1.4s  the wallpaper fades in inside the ring (held here until the photo is ready, at most 1.2s)
 * 2.2s  the ring opens like an iris onto the full wallpaper, which settles from 112% to 100%
 * 3.2s  the time's digits drop in one by one, big and centred
 * 4.5s  the clock glides to its usual place top left
 * 5.6s  the real clock (with weather and date) takes over; 5.8s the rows and dock slide up
 *
 * Plays once per launcher start (TV start-up, or after an update), never on a Home press.
 * Any remote button skips to the end. Everything moves inside draw/layer callbacks that read
 * [SplashClock.t], so the home screen isn't recomposed on every frame.
 */
object SplashTimeline {
    const val END = 6.6f
    private const val HOLD_AT = 1.4f
    private const val MAX_WAIT = 1.2f

    // Played once per process: a Home press or the activity being recreated doesn't replay it.
    @Volatile private var played = false

    fun shouldPlay(): Boolean = !played

    /**
     * Waits (up to 20s) until Android's boot animation has stopped, read from the system property
     * init.svc.bootanim. If the property can't be read, returns straight away.
     */
    suspend fun awaitBootAnimationGone() {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 20_000) {
            val state = runCatching {
                val p = ProcessBuilder("/system/bin/getprop", "init.svc.bootanim").redirectErrorStream(true).start()
                p.inputStream.bufferedReader().use { it.readText() }.trim().also { p.waitFor() }
            }.getOrDefault("")
            android.util.Log.i("Splash", "bootanim: '$state'")
            if (state != "running") return
            kotlinx.coroutines.delay(250)
        }
    }

    /** Runs the clock in [t] from 0 to [END]; waits at 1.4s until [photoReady] (max 1.2s). */
    suspend fun run(t: MutableFloatState, photoReady: () -> Boolean) {
        played = true
        var last = withFrameNanos { it }
        var waited = 0f
        while (t.floatValue < END) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceAtMost(0.1f)
            last = now
            val cur = t.floatValue
            if (cur >= HOLD_AT && cur < HOLD_AT + 0.001f && !photoReady() && waited < MAX_WAIT) {
                waited += dt
                continue
            }
            t.floatValue = if (cur < HOLD_AT && cur + dt > HOLD_AT) HOLD_AT else (cur + dt).coerceAtMost(END)
        }
    }

    private val irisEase = CubicBezierEasing(0.6f, 0f, 0.25f, 1f)
    private val drawEase = CubicBezierEasing(0.6f, 0f, 0.3f, 1f)
    private val dropEase = CubicBezierEasing(0.2f, 0.7f, 0.2f, 1f)
    private val glideEase = CubicBezierEasing(0.65f, 0f, 0.25f, 1f)

    private fun p(t: Float, start: Float, length: Float) = ((t - start) / length).coerceIn(0f, 1f)
    private fun easeOut(x: Float) = 1f - (1f - x) * (1f - x)

    fun ring(t: Float) = drawEase.transform(p(t, 0.2f, 1.0f))
    fun line(t: Float) = easeOut(p(t, 0.7f, 0.8f))
    fun sun(t: Float) = p(t, 1.2f, 0.4f)
    fun markFade(t: Float) = 1f - p(t, 1.7f, 0.5f)
    fun photoIn(t: Float) = p(t, 1.4f, 0.6f)
    fun iris(t: Float) = irisEase.transform(p(t, 2.2f, 1.3f))
    fun wallpaperScale(t: Float) = 1.12f - 0.12f * easeOut(p(t, 1.4f, 3f))
    fun digit(t: Float, i: Int) = dropEase.transform(p(t, 3.2f + 0.13f * i, 0.55f))
    fun glide(t: Float) = glideEase.transform(p(t, 4.5f, 1.2f))
    fun handover(t: Float) = p(t, 5.6f, 0.4f)
    fun content(t: Float) = dropEase.transform(p(t, 5.8f, 0.7f))
}

/**
 * The splash layers that sit over the wallpaper: black with a growing round opening, the logo mark,
 * and the big digits that glide home. [t] is read only while drawing.
 */
@Composable
fun SplashOverlay(t: () -> Float, now: LocalDateTime) {
    val density = LocalDensity.current
    val ringR = with(density) { 66.7.dp.toPx() }
    val irisEnd = with(density) { 640.dp.toPx() }
    val stroke = with(density) { 4.dp.toPx() }
    val markScale = with(density) { (160.0 / 120.0).dp.toPx() }   // logo drawn in a 120-unit box, 160dp across

    // The mountain line of the Horizon mark, in its 120-unit box.
    val linePath = remember {
        Path().apply {
            moveTo(16f, 78f); lineTo(40f, 54f); lineTo(54f, 66f); lineTo(74f, 44f); lineTo(104f, 76f)
        }
    }
    val lineLength = remember { PathMeasure().apply { setPath(linePath, false) }.length }
    val partial = remember { Path() }
    val measure = remember { PathMeasure().apply { setPath(linePath, false) } }

    Canvas(Modifier.fillMaxSize()) {
        val time = t()
        if (time >= SplashTimeline.END) return@Canvas
        val centre = Offset(size.width / 2f, size.height / 2f)
        val q = SplashTimeline.iris(time)

        // Black everywhere except a round opening onto the wallpaper.
        if (q < 1f) {
            val r = ringR + (irisEnd - ringR) * q
            val hole = Path().apply { addOval(androidx.compose.ui.geometry.Rect(centre, r)) }
            clipPath(hole, ClipOp.Difference) { drawRect(Color.Black) }
            // Inside the opening: black until the wallpaper fades in at 1.4s.
            val inside = 1f - SplashTimeline.photoIn(time)
            if (inside > 0f) drawCircle(Color.Black.copy(alpha = inside), r, centre)
        }

        // The logo mark: draws on, then grows with the opening and fades, so the ring is its edge.
        val markAlpha = 1f - q
        if (markAlpha > 0f) withTransform({
            scale(1f + 8.7f * q, 1f + 8.7f * q, centre)
            translate(centre.x - 60f * markScale, centre.y - 60f * markScale)
            scale(markScale, markScale, Offset.Zero)
        }) {
            val unitStroke = stroke / markScale
            drawArc(
                color = Color.White.copy(alpha = markAlpha),
                startAngle = -90f,
                sweepAngle = 360f * SplashTimeline.ring(time),
                useCenter = false,
                topLeft = Offset(10f, 10f),
                size = Size(100f, 100f),
                style = Stroke(width = unitStroke, cap = StrokeCap.Butt),
            )
            val groupAlpha = markAlpha * SplashTimeline.markFade(time)
            if (groupAlpha > 0f) {
                partial.reset()
                measure.getSegment(0f, lineLength * SplashTimeline.line(time), partial, true)
                drawPath(partial, Color.White.copy(alpha = groupAlpha),
                    style = Stroke(width = unitStroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(Color.White.copy(alpha = groupAlpha * SplashTimeline.sun(time)), 5f, Offset(42f, 36f))
            }
        }
    }

    // The digits: same size and place as the home screen clock (48dp, 33dp, 72sp), shown centred at
    // 155% while they drop in, then gliding home where the real clock takes over.
    var clockSize by remember { mutableStateOf(IntSize.Zero) }
    var screenSize by remember { mutableStateOf(IntSize.Zero) }
    val left = with(density) { 48.dp.toPx() }
    val top = with(density) { 33.dp.toPx() }
    val drop = with(density) { 18.dp.toPx() }
    val text = now.format(TimeFormat)
    Box(Modifier.fillMaxSize().onSizeChanged { screenSize = it }) {
        Row(
            Modifier
                .offset(48.dp, 33.dp)
                .onSizeChanged { clockSize = it }
                .graphicsLayer {
                    val time = t()
                    val g = SplashTimeline.glide(time)
                    val dx = screenSize.width / 2f - (left + clockSize.width / 2f)
                    val dy = screenSize.height / 2f - (top + clockSize.height / 2f)
                    translationX = dx * (1f - g)
                    translationY = dy * (1f - g)
                    val s = 1.55f + (1f - 1.55f) * g
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin.Center
                    alpha = if (time >= SplashTimeline.END) 0f else 1f - SplashTimeline.handover(time)
                },
        ) {
            text.forEachIndexed { i, c ->
                BasicText(
                    c.toString(),
                    modifier = Modifier.graphicsLayer {
                        val d = SplashTimeline.digit(t(), i)
                        alpha = d
                        translationY = -drop * (1f - d)
                    },
                    style = TextStyle(color = Color.White, fontSize = 72.sp, fontWeight = FontWeight.Normal, shadow = SoftShadow),
                )
            }
        }
    }
}
