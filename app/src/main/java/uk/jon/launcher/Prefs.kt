package uk.jon.launcher

import android.content.Context

/** Settings stored on the device only. API keys are sent from Jon's Mac (scripts/set-keys.sh), never built into the app. */
object Prefs {
    private const val FILE = "launcher"
    private const val UNSPLASH_KEY = "unsplash_key"
    private const val TMDB_KEY = "tmdb_key"
    private const val STREMIO_KEY = "stremio_auth"
    private const val OMDB_KEY = "omdb_key"
    private const val MDBLIST_KEY = "mdblist_key"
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

    fun mdblistKey(context: Context): String? =
        prefs(context).getString(MDBLIST_KEY, null)?.takeIf { it.isNotBlank() }

    fun setMdblistKey(context: Context, key: String) {
        prefs(context).edit().putString(MDBLIST_KEY, key.trim()).apply()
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

    /** Night mode: automatic (from dusk until dawn), always on, or off. */
    fun nightMode(context: Context): NightMode =
        runCatching { NightMode.valueOf(prefs(context).getString("night_mode", null) ?: "AUTO") }.getOrDefault(NightMode.AUTO)

    fun setNightMode(context: Context, mode: NightMode) {
        prefs(context).edit().putString("night_mode", mode.name).apply()
    }

    /** The home screen rows in the order chosen in Settings (any new kinds go in their default place). */
    fun rowOrder(context: Context): List<RowKind> {
        val saved = prefs(context).getString("row_order", null)?.split(",")
            ?.mapNotNull { name -> RowKind.entries.firstOrNull { it.name == name } }?.distinct()
            ?: return RowKind.entries.toList()
        val order = saved.toMutableList()
        RowKind.entries.forEachIndexed { i, kind -> if (kind !in order) order.add(minOf(i, order.size), kind) }
        return order
    }

    fun setRowOrder(context: Context, order: List<RowKind>) {
        prefs(context).edit().putString("row_order", order.joinToString(",") { it.name }).apply()
    }

    /** Rows switched off in Settings. New episodes starts off (Jon, 9 Dec). */
    fun rowsOff(context: Context): Set<RowKind> {
        val saved = prefs(context).getString("rows_off", null) ?: return setOf(RowKind.NEW_EPISODES)
        return saved.split(",").mapNotNull { name -> RowKind.entries.firstOrNull { it.name == name } }.toSet()
    }

    fun setRowsOff(context: Context, off: Set<RowKind>) {
        prefs(context).edit().putString("rows_off", off.joinToString(",") { it.name }).apply()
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

enum class NightMode(val label: String) {
    AUTO("Automatic – from dusk until dawn"),
    ON("Always on"),
    OFF("Off"),
}
