package uk.jon.launcher

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import kotlin.concurrent.thread

/**
 * TCL's own brightness bar, shown over whatever is playing; Left/Right change it, Back closes it.
 *
 * TCL's settings app takes voice-style commands. "Item = picture_brightness" with a value that isn't a
 * number opens the bar without changing anything (tested up/down on the 65C835K, 28 Dec 2026).
 * The TV keeps two levels: one for its menus (used while the launcher is on screen) and one for apps and
 * live TV, so opening the bar inside an app is what changes the picture you're watching.
 */
object TvBrightness {
    private val service = ComponentName("com.tcl.settings", "com.tcl.settings.ShowWindowService")

    /** Only on TCL TVs whose settings app offers this to other apps. */
    fun available(context: Context): Boolean =
        runCatching { context.packageManager.getServiceInfo(service, 0).exported }.getOrDefault(false)

    fun show(context: Context): Boolean = runCatching {
        context.startForegroundService(
            Intent("com.tcl.settings.SHOW_WINDOW")
                .setComponent(service)
                .putExtra("Type", "Settings")
                .putExtra("ITEM", "picture_brightness")
                .putExtra("MOTION", "SHOW")
                .putExtra("MOTION_VALUE", "bar")
        ) != null
    }.onFailure { Log.w("TvBrightness", "Couldn't open the brightness bar", it) }.getOrDefault(false)
}

/**
 * Gives two buttons on the TCL remote a job, in any app: the gear opens the brightness bar and the little TV
 * button opens Freeview. (With Google TV's home switched off, neither does anything by itself.) An accessibility service because only those see remote
 * buttons while another app is open. It looks at key presses only, never at what's on screen, and does
 * nothing until it's switched on from the Mac (scripts/remote-buttons.sh).
 */
class RemoteButtonService : AccessibilityService() {

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val pressed = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        return when {
            event.keyCode == GEAR_KEY || event.scanCode == GEAR_SCAN -> {
                if (pressed) Log.i(TAG, "gear button: brightness bar, shown=${TvBrightness.show(this)}")
                true
            }
            event.keyCode == TV_KEY -> {
                // Off the main thread: Android wants a quick answer about each key press.
                if (pressed) thread(name = "tv-button") { Log.i(TAG, "TV button: Freeview, opened=${TvInputs.openFreeview(this)}") }
                true
            }
            else -> {
                // Still TCL's channel list, until the now-and-next tray is built. Noted so we know it can be caught.
                if (pressed && event.keyCode == BOOKMARK_KEY) Log.i(TAG, "bookmark button: seen, left to the TV")
                false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "on")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private companion object {
        const val TAG = "RemoteButtons"
        // From the remote's own report (scripts/tv-probe.sh, 28 Dec 2026).
        const val GEAR_KEY = 4077
        const val GEAR_SCAN = 561
        const val TV_KEY = 4001
        const val BOOKMARK_KEY = 4090
    }
}
