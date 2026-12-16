package uk.jon.launcher

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Option B: Google TV's own home stays installed (so the remote's Settings button, notifications and
 * Android's fallback screens keep working), and this service makes TV Launcher the one you actually see:
 *
 * - **Home button** → TV Launcher (pressed again while it's open, it jumps between rows and dock as before).
 * - **Google TV's home appears anyway** (after start-up, or backing out of an app) → TV Launcher straight on top.
 * - **Start-up** → opens TV Launcher as soon as Android starts this service.
 *
 * It only filters key presses and sees which screen came up in Google TV's two home apps; it never reads
 * what's on screen ([R.xml.home_key_service]: canRetrieveWindowContent is off). It does nothing until it's
 * switched on from the Mac (scripts/home-override.sh), so devices on option A (the Thomson) are unaffected.
 */
class HomeKeyService : AccessibilityService() {

    // Google TV's home screen activities (read from the device, plus the known name in case that fails).
    private var googleHomes = setOf(GOOGLE_HOME_ACTIVITY)
    private var lastLaunch = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        googleHomes = findGoogleHomes()
        Log.i(TAG, "Home override on; Google home screens: $googleHomes")
        // Just after the TV starts: open ours at once (the splash covers Google's home). Not later, because
        // Android can restart this service at any time and that mustn't pull you out of a film.
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) openLauncher("start-up")
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        // Take the whole press (so Google TV never sees it) and act when the button comes up.
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) openLauncher("home button", debounce = false)
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        if (pkg in GOOGLE_HOME_PACKAGES && cls in googleHomes) openLauncher("Google home appeared")
    }

    override fun onInterrupt() {}

    private fun openLauncher(why: String, debounce: Boolean = true) {
        val now = SystemClock.elapsedRealtime()
        if (debounce && now - lastLaunch < 800) return
        lastLaunch = now
        Log.i(TAG, "Opening TV Launcher ($why)")
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setClass(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        // No slide animation, so it looks like the Home button simply goes to our screen.
        val options = ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()
        runCatching { startActivity(intent, options) }.onFailure { Log.w(TAG, "Could not open TV Launcher", it) }
    }

    private fun findGoogleHomes(): Set<String> = runCatching {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo }
            .filter { it.packageName in GOOGLE_HOME_PACKAGES }
            .map { it.name }
            .toSet() + GOOGLE_HOME_ACTIVITY
    }.getOrDefault(setOf(GOOGLE_HOME_ACTIVITY))

    companion object {
        private const val TAG = "HomeOverride"
        private const val BOOT_WINDOW_MS = 3L * 60 * 1000
        private const val GOOGLE_HOME_ACTIVITY = "com.google.android.apps.tv.launcherx.home.HomeActivity"
        private val GOOGLE_HOME_PACKAGES = setOf(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tungsten.setupwraith",
        )

        /** Whether the override is switched on for this device (Settings shows a note when it is). */
        fun isEnabled(context: Context): Boolean {
            val mine = ComponentName(context, HomeKeyService::class.java).flattenToString()
            val short = ComponentName(context, HomeKeyService::class.java).flattenToShortString()
            val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return list.split(':').any { it.equals(mine, true) || it.equals(short, true) }
        }
    }
}
