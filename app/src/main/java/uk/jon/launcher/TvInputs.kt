package uk.jon.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.provider.Settings
import android.util.Log

/** One of the TV's picture sources: an HDMI socket, the aerial (Freeview), AV… */
data class TvSource(val id: String, val label: String, val type: Int) {
    val isTuner get() = type == TvInputInfo.TYPE_TUNER
}

/**
 * The TV's own inputs, for the "TV inputs" row in the app shelf. Only TVs have these (the TCL; the
 * Nebula projector would show its HDMI); streaming boxes like the Thomson have none, so the row
 * doesn't appear there. Uses Android's standard TV input framework, so no TCL-specific code.
 */
object TvInputs {
    private const val TAG = "TvInputs"

    /** TCL's Live TV app, which plays the inputs (fallback if the standard way doesn't open one). */
    private const val TCL_LIVE_TV = "com.tcl.tv"

    /** TCL's screen mirroring (Miracast) receiver, switched off by default in the TCL debloat. */
    const val TCL_MIRRORING = "com.tcl.miracast"

    private val wanted = setOf(
        TvInputInfo.TYPE_HDMI, TvInputInfo.TYPE_TUNER, TvInputInfo.TYPE_COMPOSITE,
        TvInputInfo.TYPE_COMPONENT, TvInputInfo.TYPE_SCART, TvInputInfo.TYPE_VGA,
    )

    fun load(context: Context): List<TvSource> = runCatching {
        val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
        manager.tvInputList
            // Devices plugged into an HDMI socket (via HDMI-CEC) show as children of that socket: keep the sockets.
            .filter { it.parentId == null && it.type in wanted && !it.isHidden(context) }
            .map { info ->
                val custom = info.loadCustomLabel(context)?.toString()?.takeIf { it.isNotBlank() }
                val label = custom ?: if (info.type == TvInputInfo.TYPE_TUNER) "Freeview"
                else info.loadLabel(context)?.toString()?.takeIf { it.isNotBlank() } ?: "Input"
                TvSource(info.id, label, info.type)
            }
            // Freeview first, then HDMI 1, 2, 3…, then the rest.
            .sortedWith(compareBy<TvSource>({ if (it.isTuner) 0 else if (it.type == TvInputInfo.TYPE_HDMI) 1 else 2 }, { it.label }))
    }.onFailure { Log.w(TAG, "Could not list TV inputs", it) }.getOrDefault(emptyList())

    /** Switches the TV to [source]: the standard "watch this input" request, then TCL's Live TV app as a fallback. */
    fun open(context: Context, source: TvSource): Boolean {
        val uri = if (source.isTuner) TvContract.buildChannelsUriForInput(source.id)
        else TvContract.buildChannelUriForPassthroughInput(source.id)
        val attempts = listOf(
            Intent(Intent.ACTION_VIEW, uri).setPackage(TCL_LIVE_TV),
            Intent(Intent.ACTION_VIEW, uri),
        )
        for (intent in attempts) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (e: ActivityNotFoundException) {
                Log.i(TAG, "No app took $intent")
            } catch (e: SecurityException) {
                Log.w(TAG, "Not allowed: $intent", e)
            }
        }
        return AppRepository.launch(context, TCL_LIVE_TV)
    }

    /** Whether TCL's screen mirroring app is on this TV, and whether it's switched on. Null if it isn't installed. */
    fun mirroringEnabled(context: Context): Boolean? = runCatching {
        when (context.packageManager.getApplicationEnabledSetting(TCL_MIRRORING)) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
            else -> true
        }
    }.getOrNull()

    /**
     * Opens Android's app info page for screen mirroring, where Enable / Disable is one press (a normal
     * app can't switch another app on or off itself).
     */
    fun openMirroringSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$TCL_MIRRORING"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { AppRepository.openSettings(context) }
    }
}
