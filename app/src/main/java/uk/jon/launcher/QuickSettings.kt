package uk.jon.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

enum class QuickIcon { PICTURE, SOUND, HEADPHONES, BLUETOOTH, SLEEP, WIFI, SETTINGS }

/** One shortcut in the app shelf's "Settings" row: opens one of the TV's own settings screens. */
data class QuickSetting(val label: String, val icon: QuickIcon, val action: String)

/**
 * Stands in for the remote's Settings button (dead on option A, where Google TV's home is off).
 * Screens found on the TCL with scripts/settings-screens.sh (16 Dec): Picture = TCL's own picture
 * menu, Headphones = TCL's T-Solo "listen alone", Bluetooth = TCL's accessories list, Sleep timer =
 * TCL's sleep timer. Only the ones this device can open are shown.
 */
object QuickSettings {
    private const val TAG = "QuickSettings"
    const val ANDROID_SETTINGS = "uk.jon.launcher.ANDROID_SETTINGS"

    private val all = listOf(
        QuickSetting("Picture", QuickIcon.PICTURE, Settings.ACTION_DISPLAY_SETTINGS),
        QuickSetting("Sound", QuickIcon.SOUND, Settings.ACTION_SOUND_SETTINGS),
        QuickSetting("Headphones", QuickIcon.HEADPHONES, "tcl.intent.action.LISTEN_ALONE"),
        QuickSetting("Bluetooth", QuickIcon.BLUETOOTH, "com.android.tv.settings.ACCESSORIES_CONNECTED_DEVICES"),
        QuickSetting("Sleep timer", QuickIcon.SLEEP, "com.android.tv.settings.SLEEP_TIMER"),
        QuickSetting("Wi-Fi", QuickIcon.WIFI, Settings.ACTION_WIFI_SETTINGS),
    )

    fun load(context: Context): List<QuickSetting> {
        val pm = context.packageManager
        val found = all.filter { pm.resolveActivity(Intent(it.action), PackageManager.MATCH_DEFAULT_ONLY) != null }
        return found + QuickSetting("All settings", QuickIcon.SETTINGS, ANDROID_SETTINGS)
    }

    fun open(context: Context, setting: QuickSetting) {
        if (setting.action == ANDROID_SETTINGS) {
            AppRepository.openSettings(context)
            return
        }
        runCatching { context.startActivity(Intent(setting.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure {
                Log.w(TAG, "Could not open ${setting.action}", it)
                AppRepository.openSettings(context)
            }
    }
}

/** Small line icons for the Settings row, drawn to match the shelf's other glyphs (white, ~3dp lines). */
@Composable
fun QuickGlyph(icon: QuickIcon) {
    Canvas(Modifier.size(26.dp)) {
        val w = size.width
        val s = w / 26f
        val line = Stroke(width = 2.5f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val white = Color.White
        when (icon) {
            // A screen with half its face filled (contrast).
            QuickIcon.PICTURE -> {
                drawRoundRect(white, Offset(2 * s, 4 * s), Size(22 * s, 15 * s), CornerRadius(3 * s), style = line)
                drawRect(white, Offset(13 * s, 6.5f * s), Size(8.5f * s, 10 * s))
                drawLine(white, Offset(9 * s, 23 * s), Offset(17 * s, 23 * s), 2.5f * s, StrokeCap.Round)
            }
            // A speaker with two sound waves.
            QuickIcon.SOUND -> {
                val p = Path().apply {
                    moveTo(3 * s, 10 * s); lineTo(8 * s, 10 * s); lineTo(13 * s, 5 * s)
                    lineTo(13 * s, 21 * s); lineTo(8 * s, 16 * s); lineTo(3 * s, 16 * s); close()
                }
                drawPath(p, white, style = line)
                drawArc(white, -45f, 90f, false, Offset(10 * s, 8 * s), Size(10 * s, 10 * s), style = line)
                drawArc(white, -50f, 100f, false, Offset(8 * s, 4 * s), Size(17 * s, 18 * s), style = line)
            }
            // Over-ear headphones.
            QuickIcon.HEADPHONES -> {
                drawArc(white, 180f, 180f, false, Offset(3 * s, 4 * s), Size(20 * s, 20 * s), style = line)
                drawRoundRect(white, Offset(3 * s, 14 * s), Size(5 * s, 9 * s), CornerRadius(2 * s))
                drawRoundRect(white, Offset(18 * s, 14 * s), Size(5 * s, 9 * s), CornerRadius(2 * s))
            }
            // The Bluetooth rune.
            QuickIcon.BLUETOOTH -> {
                val p = Path().apply {
                    moveTo(7 * s, 8 * s); lineTo(19 * s, 18 * s); lineTo(13 * s, 23 * s); lineTo(13 * s, 3 * s)
                    lineTo(19 * s, 8 * s); lineTo(7 * s, 18 * s)
                }
                drawPath(p, white, style = line)
            }
            // A crescent moon with a small "z".
            QuickIcon.SLEEP -> {
                val moon = Path().apply {
                    moveTo(15 * s, 4 * s)
                    cubicTo(6 * s, 4 * s, 3 * s, 15 * s, 9 * s, 20 * s)
                    cubicTo(14 * s, 24 * s, 21 * s, 22 * s, 23 * s, 17 * s)
                    cubicTo(15 * s, 19 * s, 10 * s, 11 * s, 15 * s, 4 * s)
                    close()
                }
                drawPath(moon, white, style = line)
            }
            // Three Wi-Fi arcs and a dot.
            QuickIcon.WIFI -> {
                drawArc(white, 225f, 90f, false, Offset(1 * s, 5 * s), Size(24 * s, 24 * s), style = line)
                drawArc(white, 225f, 90f, false, Offset(6 * s, 10 * s), Size(14 * s, 14 * s), style = line)
                drawCircle(white, 2 * s, Offset(13 * s, 21 * s))
            }
            // The shelf's existing settings ring.
            QuickIcon.SETTINGS -> {
                drawCircle(white, 9.5f * s, Offset(13 * s, 13 * s), style = Stroke(3 * s))
                drawCircle(white, 3 * s, Offset(13 * s, 13 * s))
            }
        }
    }
}
