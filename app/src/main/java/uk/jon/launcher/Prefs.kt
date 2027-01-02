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

    /** Wallpaper theme (Settings → Wallpaper). */
    fun wallpaperTheme(context: Context): WallpaperTheme =
        runCatching { WallpaperTheme.valueOf(prefs(context).getString("wallpaper_theme", null) ?: "LANDSCAPES") }.getOrDefault(WallpaperTheme.LANDSCAPES)

    fun setWallpaperTheme(context: Context, theme: WallpaperTheme) {
        prefs(context).edit().putString("wallpaper_theme", theme.name).apply()
    }

    /** Night mode: automatic (from dusk until dawn), always on, or off. */
    fun nightMode(context: Context): NightMode =
        runCatching { NightMode.valueOf(prefs(context).getString("night_mode", null) ?: "AUTO") }.getOrDefault(NightMode.AUTO)

    fun setNightMode(context: Context, mode: NightMode) {
        prefs(context).edit().putString("night_mode", mode.name).apply()
    }

    /**
     * The home screen rows in the order chosen in Settings. Fixed rows missing from the saved order go in
     * their default place; Letterboxd lists ([listIds], from Stremboxd) not placed yet go after the last
     * list row, or after "Popular on Letterboxd". Saved lists that aren't switched on any more are skipped.
     */
    fun rowOrder(context: Context, listIds: List<String>): List<HomeRow> {
        val saved = prefs(context).getString("row_order", null)?.split(",")
            ?.mapNotNull { HomeRow.parse(it) }?.distinct() ?: emptyList()
        val order = saved.filter { it.kind != RowKind.LIST || it.listId in listIds }.toMutableList()
        FixedRows.forEachIndexed { i, kind ->
            val row = HomeRow(kind)
            if (row !in order) order.add(minOf(i, order.size), row)
        }
        for (id in listIds) {
            val row = HomeRow(RowKind.LIST, id)
            if (row in order) continue
            val lastList = order.indexOfLast { it.kind == RowKind.LIST }
            val after = if (lastList >= 0) lastList else order.indexOfFirst { it.kind == RowKind.POPULAR }
            order.add(if (after >= 0) after + 1 else order.size, row)
        }
        return order
    }

    /** Saves the order. Lists not shown right now (switched off in Stremboxd) keep their saved place at the end. */
    fun setRowOrder(context: Context, order: List<HomeRow>) {
        val keys = order.map { it.key }
        val kept = prefs(context).getString("row_order", null)?.split(",")
            ?.filter { it.startsWith("LIST:") && it !in keys } ?: emptyList()
        prefs(context).edit().putString("row_order", (keys + kept).joinToString(",")).apply()
    }

    /** Rows switched off in Settings (row keys, see [HomeRow.key]). New episodes starts off (Jon, 9 Dec). */
    fun rowsOff(context: Context): Set<String> {
        val saved = prefs(context).getString("rows_off", null) ?: return setOf(RowKind.NEW_EPISODES.name)
        return saved.split(",").filter { it.isNotBlank() }.toSet()
    }

    fun setRowsOff(context: Context, off: Set<String>) {
        prefs(context).edit().putString("rows_off", off.joinToString(",")).apply()
    }

    /** Tonight's shortlist, as JSON (see [Shortlist]). */
    fun tonight(context: Context): String? = prefs(context).getString("tonight", null)

    fun setTonight(context: Context, json: String) {
        prefs(context).edit().putString("tonight", json).apply()
    }

    /** This TV's code for Multi-Story, whether it's linked, and when the last list taken was sent (see [TvLink]). */
    fun tvCode(context: Context): String? = prefs(context).getString("tv_code", null)

    fun setTvCode(context: Context, code: String) {
        prefs(context).edit().putString("tv_code", code).commit()
    }

    fun tvLinked(context: Context): Boolean = prefs(context).getBoolean("tv_linked", false)

    fun setTvLinked(context: Context, linked: Boolean) {
        prefs(context).edit().putBoolean("tv_linked", linked).apply()
    }

    fun tvSentAt(context: Context): Long = prefs(context).getLong("tv_sent_at", 0L)

    fun setTvSentAt(context: Context, at: Long) {
        prefs(context).edit().putLong("tv_sent_at", at).apply()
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
