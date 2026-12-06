package uk.jon.launcher

import android.content.Context

/** Settings stored on the device only. API keys are sent from Jon's Mac (scripts/set-keys.sh), never built into the app. */
object Prefs {
    private const val FILE = "launcher"
    private const val UNSPLASH_KEY = "unsplash_key"
    private const val TMDB_KEY = "tmdb_key"
    private const val STREMIO_KEY = "stremio_auth"
    private const val OMDB_KEY = "omdb_key"
    private const val DOCK_APPS = "dock_apps"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun unsplashKey(context: Context): String? =
        prefs(context).getString(UNSPLASH_KEY, null)?.takeIf { it.isNotBlank() }

    fun setUnsplashKey(context: Context, key: String) {
        prefs(context).edit().putString(UNSPLASH_KEY, key.trim()).apply()
    }

    fun stremioKey(context: Context): String? =
        prefs(context).getString(STREMIO_KEY, null)?.takeIf { it.isNotBlank() }

    fun setStremioKey(context: Context, key: String) {
        prefs(context).edit().putString(STREMIO_KEY, key.trim()).apply()
    }

    fun tmdbKey(context: Context): String? =
        prefs(context).getString(TMDB_KEY, null)?.takeIf { it.isNotBlank() }

    fun setTmdbKey(context: Context, key: String) {
        prefs(context).edit().putString(TMDB_KEY, key.trim()).apply()
    }

    fun omdbKey(context: Context): String? =
        prefs(context).getString(OMDB_KEY, null)?.takeIf { it.isNotBlank() }

    fun setOmdbKey(context: Context, key: String) {
        prefs(context).edit().putString(OMDB_KEY, key.trim()).apply()
    }

    /** The wallpaper photo last shown for a time of day, and when (so a restart doesn't go back to the first photo). */
    fun lastWallpaper(context: Context, phase: String): Pair<String?, Long> =
        prefs(context).getString("wp_last_$phase", null) to prefs(context).getLong("wp_at_$phase", 0L)

    fun setLastWallpaper(context: Context, phase: String, id: String) {
        prefs(context).edit().putString("wp_last_$phase", id).putLong("wp_at_$phase", System.currentTimeMillis()).apply()
    }

    /** The shuffled order wallpaper photos are shown in for a time of day (photo ids). */
    fun wallpaperOrder(context: Context, phase: String): List<String> =
        prefs(context).getString("wp_order_$phase", null)?.split(",")?.filter { it.isNotBlank() } ?: emptyList()

    fun setWallpaperOrder(context: Context, phase: String, ids: List<String>) {
        prefs(context).edit().putString("wp_order_$phase", ids.joinToString(",")).apply()
    }

    /** The apps in the dock's four slots (package names), in order. Starts with [DefaultDockApps]. */
    fun dockApps(context: Context): List<String> {
        val saved = prefs(context).getString(DOCK_APPS, null)?.split(",")?.map { it.trim() }
        return List(DOCK_SLOTS) { i -> saved?.getOrNull(i)?.takeIf { it.isNotBlank() } ?: DefaultDockApps[i] }
    }

    /** Puts [packageName] in [slot]. If that app was already in another slot, the two swap places. */
    fun setDockApp(context: Context, slot: Int, packageName: String): List<String> {
        val current = dockApps(context).toMutableList()
        val existing = current.indexOf(packageName)
        if (existing >= 0 && existing != slot) current[existing] = current[slot]
        current[slot] = packageName
        prefs(context).edit().putString(DOCK_APPS, current.joinToString(",")).apply()
        return current
    }
}
