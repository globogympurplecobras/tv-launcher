package uk.jon.launcher

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.media.tv.TvContract
import android.os.Build
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/**
 * Simple TV's own updates, from simpletv.buildlog.fyi (separate from the main launcher's).
 * Every build goes to /test/ first (the TCL). The parents' Streamer only sees versions Jon has released.
 * Android 12+ installs them by itself, only while Simple TV isn't on screen; older devices (the TCL) need
 * one press of Install in Settings → Updates.
 */
object SimpleUpdates {
    private const val SITE = "https://simpletv.buildlog.fyi/"
    private const val DAILY_JOB = 71
    private const val SOON_JOB = 72

    /**
     * How many copies of the tiles are between onStart and onStop: never update while someone is looking at them.
     * A count, because the home screen and the one opened from the apps list can briefly overlap.
     */
    @Volatile var visible = 0
    val onScreen get() = visible > 0

    val automatic get() = Build.VERSION.SDK_INT >= 31

    private fun prefs(context: Context) = context.getSharedPreferences("simple", Context.MODE_PRIVATE)

    fun testDevice(context: Context) = prefs(context).getBoolean("test_updates", false)

    /** Set from the Mac: whether this device gets every build, or only released ones. */
    fun setTestDevice(context: Context, on: Boolean) {
        if (on == testDevice(context)) return
        prefs(context).edit().putBoolean("test_updates", on).apply()
        File(context.filesDir, "update.json").delete()
        context.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().remove("update_checked_at").apply()
    }

    fun prepare(context: Context) {
        Updater.site = if (testDevice(context)) SITE + "test/" else SITE
        Updater.start(context)
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(DAILY_JOB) == null) {
            jobs.schedule(job(context, DAILY_JOB).setPeriodic(12L * 60 * 60 * 1000).setPersisted(true).build())
        }
    }

    /** Someone has just opened an app or gone Home: a good moment, if they stay away for a bit. */
    fun soon(context: Context) {
        if (!automatic) return
        context.getSystemService(JobScheduler::class.java)
            .schedule(job(context, SOON_JOB).setMinimumLatency(20_000).build())
    }

    private fun job(context: Context, id: Int) =
        JobInfo.Builder(id, ComponentName(context, SimpleUpdateJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
}

class SimpleUpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread(name = "simple-update") {
            runCatching {
                SimpleUpdates.prepare(this)
                Updater.check(this, force = false)
                if (SimpleUpdates.automatic && !SimpleUpdates.onScreen && Updater.status is UpdateStatus.Available) {
                    Log.i("SimpleUpdates", "Installing ${Updater.status}")
                    Updater.press(this, quiet = true)
                }
                Log.i("SimpleUpdates", "Done: ${Updater.status}")
            }.onFailure { Log.w("SimpleUpdates", "Update check failed", it) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}

/**
 * Which apps add to Android TV's shared "continue watching" list (scripts/continue-watching-check.sh).
 * Logs counts only, never titles.
 */
object WatchNextCheck {
    fun run(context: Context) = thread(name = "watch-next") {
        runCatching {
            val columns = arrayOf("package_name", "watch_next_type", "last_playback_position_millis", "intent_uri", "poster_art_uri")
            val rows = mutableListOf<List<String?>>()
            context.contentResolver.query(TvContract.WatchNextPrograms.CONTENT_URI, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) rows += List(columns.size) { c.getString(it) }
            }
            Log.i("WatchNext", "items: ${rows.size}")
            rows.groupBy { it[0] }.forEach { (app, items) ->
                Log.i(
                    "WatchNext",
                    "$app: ${items.size} (part-watched ${items.count { it[1] == "0" }}, with position ${items.count { it[2] != null }}, " +
                        "can open ${items.count { !it[3].isNullOrBlank() }}, with picture ${items.count { !it[4].isNullOrBlank() }})",
                )
            }
        }.onFailure { Log.w("WatchNext", "couldn't read the list: ${it.message}") }
        Log.i("WatchNext", "DONE")
    }
}
