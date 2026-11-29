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

    // True when Android opened us as the home screen; false when opened from the apps list for testing.
    private val isHome = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isHome.value = intent?.hasCategory(Intent.CATEGORY_HOME) == true
        setContent {
            LauncherApp(
                resumeTick = resumeTick.intValue,
                homeTick = homeTick.intValue,
                isHome = isHome.value,
                onExit = { finish() },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue += 1
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            isHome.value = true
            homeTick.intValue += 1
        }
    }
}
