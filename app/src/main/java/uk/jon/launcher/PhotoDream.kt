package uk.jon.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.service.dreams.DreamService
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime

/**
 * Screensaver: a slow slideshow of the Unsplash photos the launcher has saved, with a small clock.
 *
 * Uses the photos for the current time of day (topping up from the other times of day if there are
 * only a few), changes photo every minute with a 3-second crossfade and a gentle zoom. Works offline.
 * Made with plain Android views, as Compose needs lifecycle plumbing a DreamService doesn't have.
 *
 * Turned on from the Mac with scripts/set-screensaver.sh.
 */
class PhotoDream : DreamService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var slideshow: Job? = null
    private lateinit var layers: Array<ImageView>
    private lateinit var credit: TextView
    private var front = 0
    private var running: List<Animator> = emptyList()
    // Set when a background top-up brings new photos, so the slideshow picks them up.
    @Volatile private var freshPhotos = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false   // any button press wakes it
        isFullscreen = true
        isScreenBright = true

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        layers = Array(2) {
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = 0f
                root.addView(this, FrameLayout.LayoutParams(-1, -1))
            }
        }
        // Soft scrim at the bottom so the clock and credit stay readable on bright photos.
        root.addView(
            View(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(0x8C000000.toInt(), Color.TRANSPARENT),
                )
            },
            FrameLayout.LayoutParams(-1, dp(200), Gravity.BOTTOM),
        )

        val clockColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        clockColumn.addView(TextClock(this).apply {
            format24Hour = "HH:mm"
            format12Hour = "HH:mm"
            styleText(this, 56f, Color.WHITE)
        })
        clockColumn.addView(TextClock(this).apply {
            val pattern = DateFormat.getBestDateTimePattern(java.util.Locale.UK, "EEEEdMMMM")
            format24Hour = pattern
            format12Hour = pattern
            styleText(this, 18f, 0xFFF1F3F7.toInt())
        })
        root.addView(
            clockColumn,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(48); bottomMargin = dp(40)
            },
        )

        credit = TextView(this).apply { styleText(this, 12f, 0xCCFFFFFF.toInt()) }
        root.addView(
            credit,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(48); bottomMargin = dp(40)
            },
        )
        setContentView(root)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        slideshow = scope.launch { runSlideshow() }
    }

    override fun onDreamingStopped() {
        slideshow?.cancel()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        scope.cancel()
        running.forEach { it.cancel() }
        layers.forEach { it.setImageDrawable(null) }
        super.onDetachedFromWindow()
    }

    private suspend fun runSlideshow() {
        var lastId: String? = null
        var queue = ArrayDeque<Pair<File, CachedPhoto>>()
        var queuePhase: Phase? = null
        while (scope.isActive) {
            val phase = phaseFor(java.time.LocalDateTime.now())
            if (queue.isEmpty() || phase != queuePhase || freshPhotos) {
                freshPhotos = false
                if (phase != queuePhase) {
                    // The launcher isn't redrawn while the screensaver is up, so the screensaver tops up
                    // the photos for the new time of day itself (in the background; the slideshow carries on).
                    val wanted = Prefs.wallpaperTheme(this).setFor(java.time.LocalDate.now())
                    scope.launch(Dispatchers.IO) {
                        if (UnsplashWallpapers.topUp(this@PhotoDream, wanted, phase)) freshPhotos = true
                    }
                }
                queue = ArrayDeque(withContext(Dispatchers.IO) { playlist(phase) }.filter { it.second.id != lastId })
                queuePhase = phase
            }
            val next = queue.removeFirstOrNull()
            if (next == null) {
                // No photos saved yet (e.g. no Unsplash key): leave the clock on black and check again later.
                credit.text = ""
                delay(SLIDE_MS)
                continue
            }
            val bitmap = withContext(Dispatchers.IO) { decode(next.first) }
            if (bitmap != null) {
                show(bitmap, "Photo by ${next.second.author} on Unsplash")
                lastId = next.second.id
                delay(SLIDE_MS)
            }
        }
    }

    /**
     * Shuffled photos for this time of day from the wallpaper theme's set (Landscapes while festive photos
     * are still downloading); if there are fewer than 6, the rest of that set is mixed in too.
     */
    private fun playlist(phase: Phase): List<Pair<File, CachedPhoto>> {
        val wanted = Prefs.wallpaperTheme(this).setFor(java.time.LocalDate.now())
        val set = UnsplashWallpapers.shownSet(this, wanted, phase)
        fun forPhase(p: Phase) = UnsplashWallpapers.cached(this, set, p).map { UnsplashWallpapers.photoFile(this, set, p, it) to it }
        val main = forPhase(phase).shuffled()
        if (main.size >= 6) return main
        return main + Phase.entries.filter { it != phase }.flatMap { forPhase(it) }.shuffled()
    }

    private fun show(bitmap: Bitmap, text: String) {
        val incoming = layers[1 - front]
        val outgoing = layers[front]
        running.forEach { it.cancel() }
        incoming.setImageBitmap(bitmap)
        incoming.alpha = 0f
        incoming.scaleX = 1f
        incoming.scaleY = 1f
        // Crossfade in, then drift slowly closer for the rest of the minute.
        val zoom = ObjectAnimator.ofPropertyValuesHolder(
            incoming,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.08f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.08f),
        ).setDuration(SLIDE_MS + FADE_MS)
        val fadeIn = ObjectAnimator.ofFloat(incoming, View.ALPHA, 0f, 1f).setDuration(FADE_MS)
        val fadeOut = ObjectAnimator.ofFloat(outgoing, View.ALPHA, outgoing.alpha, 0f).setDuration(FADE_MS)
        fadeOut.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (outgoing.alpha == 0f) outgoing.setImageDrawable(null)
            }
        })
        running = listOf(zoom, fadeIn, fadeOut)
        running.forEach { it.start() }
        credit.text = text
        front = 1 - front
    }

    private fun decode(file: File): Bitmap? = runCatching {
        val metrics = resources.displayMetrics
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= metrics.widthPixels && bounds.outHeight / (sample * 2) >= metrics.heightPixels) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun styleText(view: TextView, sizeSp: Float, color: Int) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        view.setTextColor(color)
        view.setShadowLayer(12f, 0f, 2f, 0x59000000)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val SLIDE_MS = 60_000L
        const val FADE_MS = 3_000L
    }
}
