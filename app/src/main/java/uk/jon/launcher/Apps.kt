package uk.jon.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.util.DisplayMetrics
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

const val PLAY_STORE = "com.android.vending"

/** What the four dock slots start as, before anything is swapped. */
val DefaultDockApps = listOf(
    "com.stremio.one",
    "com.google.android.youtube.tv",
    "com.dazn",
    "bbc.iplayer.android",
)

object AppRepository {

    /**
     * Every app that can be opened from a TV home screen, sorted by name. Slow: call off the main thread.
     * [largeBanners] reads the sharpest banner each app has, for tiles filled by the logo (Simple TV).
     */
    fun load(context: Context, largeBanners: Boolean = false): List<AppEntry> {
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
                    if (largeBanners) sharpestBanner(pm, info.activityInfo)?.toImage(640, 360)
                    else (info.activityInfo.loadBanner(pm)
                        ?: pm.getApplicationBanner(info.activityInfo.applicationInfo))
                        ?.toImage(320, 180)
                }.getOrNull()
                val icon = runCatching { info.loadIcon(pm).toImage(96, 96) }.getOrNull()
                found[pkg] = AppEntry(pkg, label, banner, icon)
            }
        }
        // Google TV hides the Play Store from app lists (it's normally reached through the stock
        // home screen's Apps tab), so add it by hand if it's installed.
        if (!found.containsKey(PLAY_STORE)) {
            runCatching {
                val info = pm.getApplicationInfo(PLAY_STORE, 0)
                val icon = runCatching { pm.getApplicationIcon(info).toImage(96, 96) }.getOrNull()
                val banner = runCatching { pm.getApplicationBanner(info)?.toImage(320, 180) }.getOrNull()
                found[PLAY_STORE] = AppEntry(PLAY_STORE, "Google Play Store", banner, icon)
            }
        }
        return found.values.sortedBy { it.label.lowercase() }
    }

    private fun sharpestBanner(pm: PackageManager, activity: ActivityInfo): Drawable? {
        val res = activity.bannerResource
        val sharp = if (res == 0) null else runCatching {
            pm.getResourcesForApplication(activity.applicationInfo)
                .getDrawableForDensity(res, DisplayMetrics.DENSITY_XXXHIGH, null)
        }.getOrNull()
        return sharp ?: activity.loadBanner(pm) ?: pm.getApplicationBanner(activity.applicationInfo)
    }

    fun launch(context: Context, packageName: String): Boolean {
        if (packageName == PLAY_STORE) return openPlayStore(context)
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(packageName)
            ?: pm.getLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    /**
     * Opens the app store: Android's standard "app market" intent first, then the Play Store's own
     * launch entry, then a Play Store search page.
     */
    private fun openPlayStore(context: Context): Boolean {
        val pm = context.packageManager
        val attempts = listOfNotNull(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MARKET),
            pm.getLeanbackLaunchIntentForPackage(PLAY_STORE),
            pm.getLaunchIntentForPackage(PLAY_STORE),
            Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=&c=apps")).setPackage(PLAY_STORE),
        )
        for (intent in attempts) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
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
