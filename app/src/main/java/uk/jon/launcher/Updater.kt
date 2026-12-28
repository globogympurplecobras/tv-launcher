package uk.jon.launcher

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A newer build published on the update site. */
data class UpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String,
)

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val info: UpdateInfo) : UpdateStatus
    data class Downloading(val info: UpdateInfo, val percent: Int) : UpdateStatus
    data class Installing(val info: UpdateInfo) : UpdateStatus
    data class Failed(val message: String, val info: UpdateInfo?) : UpdateStatus
}

/**
 * Self-update (0.1.19). Every GitHub build publishes the APK and `latest.json` to tv.buildlog.fyi
 * (a Cloudflare Worker serving static files). The launcher looks there at most every 6 hours; if the
 * build is newer it shows "Update ready" and Settings → Updates downloads it, checks its SHA-256, that
 * it's this app and signed with the same key, then hands it to Android, which asks for one press of
 * Install. Android itself also refuses an update signed with a different key.
 */
object Updater {
    /** Where updates come from. Simple TV points this at its own site (SimpleUpdates.kt). */
    var site = "https://tv.buildlog.fyi/"
    private const val CHECK_EVERY_MS = 6L * 60 * 60 * 1000

    var status by mutableStateOf<UpdateStatus>(UpdateStatus.Idle)
        private set

    private var started = false

    /** The install under way was started by the app itself, so nothing may pop up on screen. */
    private var quietInstall = false

    /** Once per launch: show a saved "update ready" straight away, and tidy up an installed download. */
    fun start(context: Context) {
        if (started) return
        started = true
        val saved = savedInfo(context)
        status = if (saved != null && saved.versionCode > installedCode(context)) {
            UpdateStatus.Available(saved)
        } else {
            File(context.filesDir, "update").deleteRecursively()
            UpdateStatus.Idle
        }
    }

    /** Asks the update site for the latest build. Without [force], at most every 6 hours. Blocking. */
    fun check(context: Context, force: Boolean) {
        if (status is UpdateStatus.Downloading || status is UpdateStatus.Installing) return
        val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        val last = prefs.getLong("update_checked_at", 0L)
        if (!force && System.currentTimeMillis() - last < CHECK_EVERY_MS) return
        if (force) status = UpdateStatus.Checking
        try {
            val text = Net.get(site + "latest.json", mapOf("Cache-Control" to "no-cache"))
            val info = parse(text)
            prefs.edit().putLong("update_checked_at", System.currentTimeMillis()).apply()
            File(context.filesDir, "update.json").writeText(text)
            status = if (info.versionCode > installedCode(context)) UpdateStatus.Available(info) else UpdateStatus.UpToDate
        } catch (e: Exception) {
            // A failed background check keeps whatever was showing; a manual one says what went wrong.
            if (force) status = UpdateStatus.Failed("Update site not reachable", (status as? UpdateStatus.Available)?.info)
            else if (status == UpdateStatus.Checking) status = UpdateStatus.Idle
        }
    }

    /**
     * Settings → Updates pressed: install a waiting update, or check again. Blocking (download).
     * [quiet] (Simple TV on Android 12+): installs without asking, and never puts anything on screen.
     */
    fun press(context: Context, quiet: Boolean = false) {
        val info = when (val s = status) {
            is UpdateStatus.Available -> s.info
            is UpdateStatus.Failed -> s.info
            is UpdateStatus.Downloading, is UpdateStatus.Installing, UpdateStatus.Checking -> return
            else -> null
        }
        if (info == null) {
            if (quiet) return
            check(context, force = true)
            return
        }
        if (quiet && !context.packageManager.canRequestPackageInstalls()) return
        if (!context.packageManager.canRequestPackageInstalls() && openInstallPermission(context)) {
            // Android's "allow installs from this app" page is open; pressing again after allowing installs.
            status = UpdateStatus.Failed("Allow installs, then press again", info)
            return
        }
        try {
            val apk = download(context, info)
            verify(context, apk, info)
            status = UpdateStatus.Installing(info)
            quietInstall = quiet
            install(context, apk, quiet)
        } catch (e: Exception) {
            status = UpdateStatus.Failed(e.message?.take(70) ?: "Update failed", info)
        }
    }

    /** Result from Android's installer (see [UpdateReceiver]). On success Android restarts the launcher. */
    internal fun onInstallResult(context: Context, intent: Intent) {
        val info = (status as? UpdateStatus.Installing)?.info ?: savedInfo(context)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (quietInstall) {
                    // Android wants someone to press Install after all: leave it for Settings → Updates.
                    status = if (info != null) UpdateStatus.Available(info) else UpdateStatus.Idle
                    return
                }
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm == null) {
                    status = UpdateStatus.Failed("Android didn't show the Install screen", info)
                } else {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                        .onFailure { status = UpdateStatus.Failed("Couldn't open the Install screen", info) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> status = UpdateStatus.UpToDate
            PackageInstaller.STATUS_FAILURE_ABORTED -> status = UpdateStatus.Failed("Install cancelled – OK to try again", info)
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                status = UpdateStatus.Failed(("Install failed: " + (message ?: "unknown")).take(70), info)
            }
        }
    }

    fun installedCode(context: Context): Long = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    }.getOrDefault(0L)

    private fun savedInfo(context: Context): UpdateInfo? =
        runCatching { parse(File(context.filesDir, "update.json").readText()) }.getOrNull()

    private fun parse(text: String): UpdateInfo {
        val json = JSONObject(text)
        val apk = json.getString("apk")
        return UpdateInfo(
            versionCode = json.getLong("versionCode"),
            versionName = json.getString("versionName"),
            apkUrl = URL(URL(site), apk).toString(),
            sha256 = json.getString("sha256").lowercase(),
            notes = json.optString("notes", ""),
        )
    }

    private fun download(context: Context, info: UpdateInfo): File {
        val dir = File(context.filesDir, "update").apply { deleteRecursively(); mkdirs() }
        val target = File(dir, "launcher-${info.versionCode}.apk")
        status = UpdateStatus.Downloading(info, 0)
        val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "TVLauncher/0.1 (Android TV)")
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("Download failed (HTTP ${conn.responseCode})")
            val total = conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        val percent = if (total > 0) (done * 100 / total).toInt() else 0
                        if (percent != shown) {
                            shown = percent
                            status = UpdateStatus.Downloading(info, percent)
                        }
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (hash != info.sha256) {
                target.delete()
                throw IOException("Download damaged (checksum mismatch)")
            }
            return target
        } finally {
            conn.disconnect()
        }
    }

    /** Same app, newer version, same signing key (Android checks the key again when installing). */
    private fun verify(context: Context, apk: File, info: UpdateInfo) {
        val pm = context.packageManager
        val archive: PackageInfo = (if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
        }) ?: throw IOException("Downloaded file isn't an app")
        if (archive.packageName != context.packageName) throw IOException("Downloaded app is a different app")
        if (archive.longVersionCode <= installedCode(context)) throw IOException("Downloaded app isn't newer")
        val theirs = archive.signingInfo?.apkContentsSigners?.map { sha256(it.toByteArray()) }?.toSet()
        if (theirs != null) {
            @Suppress("DEPRECATION")
            val ours = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners?.map { sha256(it.toByteArray()) }?.toSet()
            if (ours != null && ours != theirs) throw IOException("Downloaded app has a different signing key")
        }
    }

    private fun install(context: Context, apk: File, quiet: Boolean) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // The launcher always asks for one press of Install (Jon's choice); only Simple TV installs quietly.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(
                if (quiet) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                else PackageInstaller.SessionParams.USER_ACTION_REQUIRED
            )
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("launcher.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val callback = Intent(context, UpdateReceiver::class.java).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(context, id, callback, flags).intentSender)
        }
    }

    /** Opens Android's "Install unknown apps" switch for the launcher. False if the TV hasn't got that page. */
    private fun openInstallPermission(context: Context): Boolean = try {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/** Receives the installer's answer: the Install confirmation to show, or how it went. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Updater.onInstallResult(context, intent)
    }
}
