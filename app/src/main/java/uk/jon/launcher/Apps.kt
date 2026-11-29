package uk.jon.launcher

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

data class AppEntry(
    val packageName: String,
    val label: String,
    val banner: ImageBitmap?,
    val icon: ImageBitmap?,
)

/** The dock has four app slots. Hold OK (or press Menu) on one to swap it for another app. */
const val DOCK_SLOTS = 4

/** What the four dock slots start as, before anything is swapped. */
val DefaultDockApps = listOf(
    "com.stremio.one",
    "com.google.android.youtube.tv",
    "com.dazn",
    "bbc.iplayer.android",
)

object AppRepository {

    /** Every app that can be opened from a TV home screen, sorted by name. Slow: call off the main thread. */
    fun load(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val found = LinkedHashMap<String, AppEntry>()
        val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        for (category in categories) {
            val query = Intent(Intent.ACTION_MAIN).addCategory(category)
            @Suppress("DEPRECATION")
            val results = pm.queryIntentActivities(query, 0)
            for (info in results) {
                val pkg = info.activityInfo.packageName
                if (pkg == context.packageName || found.containsKey(pkg)) continue
                val label = info.loadLabel(pm).toString()
                val banner = runCatching {
                    (info.activityInfo.loadBanner(pm)
                        ?: pm.getApplicationBanner(info.activityInfo.applicationInfo))
                        ?.toImage(320, 180)
                }.getOrNull()
                val icon = runCatching { info.loadIcon(pm).toImage(96, 96) }.getOrNull()
                found[pkg] = AppEntry(pkg, label, banner, icon)
            }
        }
        return found.values.sortedBy { it.label.lowercase() }
    }

    fun launch(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(packageName)
            ?: pm.getLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    /** Always available from the launcher, so Android settings can be reached even with the stock home screen off. */
    fun openSettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun versionName(context: Context): String = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    }.getOrDefault("")
}

private fun Drawable.toImage(width: Int, height: Int): ImageBitmap =
    toBitmap(width, height).asImageBitmap()
