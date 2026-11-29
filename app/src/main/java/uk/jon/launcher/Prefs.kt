package uk.jon.launcher

import android.content.Context

/** Settings stored on the device only. API keys are sent from Jon's Mac (scripts/set-keys.sh), never built into the app. */
object Prefs {
    private const val FILE = "launcher"
    private const val UNSPLASH_KEY = "unsplash_key"
    private const val TMDB_KEY = "tmdb_key"
    private const val STREMIO_KEY = "stremio_auth"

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
}
