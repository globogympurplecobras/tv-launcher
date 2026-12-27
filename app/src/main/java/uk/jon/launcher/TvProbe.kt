package uk.jon.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.tv.TvContract
import android.net.Uri
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import dalvik.system.PathClassLoader
import java.io.File
import java.time.Instant
import kotlin.concurrent.thread

/**
 * A read-only check of what this TV lets the launcher do, run from the Mac (scripts/tv-probe.sh) and
 * written to the log under "TvProbe". It answers two questions before anything is built on them:
 * can we read the backlight level (for a brightness slider), and can we read the Freeview channels and
 * programmes (for our own guide)? It never changes a setting.
 */
object TvProbe {
    private const val TAG = "TvProbe"
    private const val DISPLAY_SERVICE = "tcl_tv_display"
    private const val DISPLAY_STUB = "com.tcl.tv.display.ITvDisplayManagerService\$Stub"
    private val displayJars = listOf("/system_ext", "/system", "/product", "/vendor")
        .map { "$it/framework/com.tcl.tv.display.jar" }

    fun run(context: Context) {
        val app = context.applicationContext
        thread(name = "tv-probe") {
            step("backlight") { backlight() }
            step("listings") { listings(app) }
            Log.i(TAG, "DONE")
        }
    }

    private fun step(name: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            Log.w(TAG, "$name failed: $e")
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun backlight() {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, DISPLAY_SERVICE) as? IBinder
        Log.i(TAG, "backlight: service ${if (binder == null) "not available to apps" else "found"}")
        val jar = displayJars.firstOrNull { File(it).canRead() }
        Log.i(TAG, "backlight: library ${jar ?: "not readable"}")
        if (jar == null) return
        // The call numbers differ between firmwares, so read this TV's own rather than guess.
        val stub = PathClassLoader(jar, javaClass.classLoader).loadClass(DISPLAY_STUB)
        stub.declaredFields.filter { it.name.contains("acklight") }.forEach {
            it.isAccessible = true
            Log.i(TAG, "backlight: ${it.name} = ${it.get(null)}")
        }
        stub.interfaces.flatMap { it.declaredMethods.toList() }.filter { it.name.contains("acklight") }
            .forEach { Log.i(TAG, "backlight: $it") }
        val getter = stub.declaredFields.firstOrNull { it.name == "TRANSACTION_getBacklight" }
        if (binder == null || getter == null) return
        getter.isAccessible = true
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(binder.interfaceDescriptor ?: return)
            val ok = binder.transact(getter.getInt(null), data, reply, 0)
            reply.readException()
            Log.i(TAG, "backlight: level ${reply.readInt()} (answered=$ok)")
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun listings(context: Context) {
        val granted = context.checkSelfPermission("android.permission.READ_TV_LISTINGS") == PackageManager.PERMISSION_GRANTED
        Log.i(TAG, "listings: permission granted=$granted")
        step("channels") {
            val columns = arrayOf(
                TvContract.Channels._ID, TvContract.Channels.COLUMN_DISPLAY_NUMBER,
                TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_TYPE,
                TvContract.Channels.COLUMN_INPUT_ID,
            )
            query(context, TvContract.Channels.CONTENT_URI, columns, "channels", limit = 200)
        }
        step("programmes") {
            val uri = TvContract.Programs.CONTENT_URI
            var count = 0
            var first = Long.MAX_VALUE
            var last = 0L
            val channels = HashSet<Long>()
            context.contentResolver.query(
                uri,
                arrayOf(
                    TvContract.Programs.COLUMN_CHANNEL_ID,
                    TvContract.Programs.COLUMN_START_TIME_UTC_MILLIS,
                    TvContract.Programs.COLUMN_END_TIME_UTC_MILLIS,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    count++
                    channels += c.getLong(0)
                    first = minOf(first, c.getLong(1))
                    last = maxOf(last, c.getLong(2))
                }
            }
            val span = if (count == 0) "" else ", ${Instant.ofEpochMilli(first)} to ${Instant.ofEpochMilli(last)}"
            Log.i(TAG, "programmes: $count on ${channels.size} channels$span")
        }
    }

    private fun query(context: Context, uri: Uri, columns: Array<String>, what: String, limit: Int) {
        val cursor = context.contentResolver.query(uri, columns, null, null, null)
        if (cursor == null) {
            Log.i(TAG, "$what: no answer")
            return
        }
        cursor.use { c ->
            Log.i(TAG, "$what: ${c.count}")
            var n = 0
            while (c.moveToNext() && n < limit) {
                Log.i(TAG, "$what: " + columns.indices.joinToString(" | ") { c.getString(it) ?: "-" })
                n++
            }
        }
    }
}
