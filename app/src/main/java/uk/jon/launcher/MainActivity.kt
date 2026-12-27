package uk.jon.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf

class MainActivity : ComponentActivity() {

    // Bumped every time the launcher comes back to the front, so the app list refreshes.
    private val resumeTick = mutableIntStateOf(0)

    // Bumped when the Home button is pressed while the launcher is already open.
    private val homeTick = mutableIntStateOf(0)

    // Bumped when an API key arrives from the Mac, so wallpapers/rows reload.
    private val keyTick = mutableIntStateOf(0)

    // True when Android opened us as the home screen; false when opened from the apps list for testing.
    private val isHome = mutableStateOf(false)

    // True when the last Home press came while the launcher was already on screen ("Home again"),
    // false when it brought the launcher back from another app.
    private val homeAgain = mutableStateOf(false)

    // On screen (resumed, or only briefly paused), as opposed to hidden behind another app.
    private var inFront = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isHome.value = intent?.hasCategory(Intent.CATEGORY_HOME) == true
        intent?.let { saveKeys(it) }
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_TV_PROBE, false) == true) TvProbe.run(this)
        setContent {
            LauncherApp(
                resumeTick = resumeTick.intValue,
                homeTick = homeTick.intValue,
                homeAgain = homeAgain.value,
                keyTick = keyTick.intValue,
                isHome = isHome.value,
                onExit = { finish() },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        resumeTick.intValue += 1
    }

    override fun onStop() {
        super.onStop()
        inFront = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveKeys(intent)
        if (intent.getBooleanExtra(EXTRA_TV_PROBE, false)) TvProbe.run(this)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            isHome.value = true
            homeAgain.value = inFront
            homeTick.intValue += 1
        }
    }

    /** scripts/set-keys.sh on the Mac sends keys as extras, so nobody has to type them with the remote. */
    private fun saveKeys(intent: Intent) {
        var changed = false
        intent.getStringExtra(EXTRA_UNSPLASH_KEY)?.takeIf { it.isNotBlank() }?.let {
            Prefs.setUnsplashKey(this, it)
            changed = true
        }
        intent.getStringExtra(EXTRA_TMDB_KEY)?.takeIf { it.isNotBlank() }?.let {
            if (it != Prefs.tmdbKey(this)) {
                Tmdb.invalidate(this)
                BecauseYouWatched.invalidate(this)
            }
            Prefs.setTmdbKey(this, it)
            changed = true
        }
        intent.getStringExtra(EXTRA_STREMIO_KEY)?.takeIf { it.isNotBlank() }?.let {
            if (it != Prefs.stremioKey(this)) {
                // A different account (or a fresh sign-in): read its add-ons and watchlist again.
                StremioAddons.invalidate(this)
                Watchlist.invalidate(this)
                LetterboxdPopular.invalidate(this)
                LetterboxdLists.invalidate(this)
                BecauseYouWatched.invalidate(this)
                Streams.clear(this)
            }
            Prefs.setStremioKey(this, it)
            changed = true
        }
        intent.getStringExtra(EXTRA_OMDB_KEY)?.takeIf { it.isNotBlank() }?.let {
            Prefs.setOmdbKey(this, it)
            changed = true
        }
        intent.getStringExtra(EXTRA_MDBLIST_KEY)?.takeIf { it.isNotBlank() }?.let {
            Prefs.setMdblistKey(this, it)
            changed = true
        }
        if (changed) {
            Details.clearMemory()
            keyTick.intValue += 1
        }
    }

    companion object {
        const val EXTRA_TV_PROBE = "tv_probe"
        const val EXTRA_UNSPLASH_KEY = "unsplash_key"
        const val EXTRA_TMDB_KEY = "tmdb_key"
        const val EXTRA_STREMIO_KEY = "stremio_auth"
        const val EXTRA_OMDB_KEY = "omdb_key"
        const val EXTRA_MDBLIST_KEY = "mdblist_key"
    }
}
