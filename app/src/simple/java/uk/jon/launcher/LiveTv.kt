package uk.jon.launcher

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A TV found on the home network. */
data class FoundTv(val name: String, val host: String)

/** Where setting up the Live TV tile has got to. */
sealed interface LiveTvStep {
    data object Choose : LiveTvStep
    /** TV chosen, its code not asked for yet: time to get the phone page open, before the TV's code covers this screen. */
    data class Ready(val tv: FoundTv) : LiveTvStep
    data class Connecting(val tv: FoundTv) : LiveTvStep
    /** [over] when this attempt can't go on and needs a new code from the TV. */
    data class Code(val tv: FoundTv, val problem: String? = null, val checking: Boolean = false, val over: Boolean = false) : LiveTvStep
    /** Paired; finding out which command this TV understands. [sent] once it has been tried. */
    data class Try(val tv: FoundTv, val way: Int, val sent: Boolean = false, val problem: String? = null, val opened: String? = null) : LiveTvStep
    data class Done(val tv: FoundTv) : LiveTvStep
}

/**
 * The "Live TV" tile: tells the TV that this box is plugged into to show its own aerial channels, over the home
 * network (TvRemote.kt). Set up once in Settings → Live TV. The Home button brings the TV back to this box (HDMI-CEC).
 */
object LiveTv {
    /** Stands in for an app's package name in the list of tiles. */
    const val TILE = "live-tv"
    private const val TAG = "LiveTv"

    /** TVs differ in what they listen to, so setup goes through these until one works. */
    private val ways = listOf(
        TvCommand.Link("content://android.media.tv/channel"),   // "show the TV channels", Android's standard link
        // TCL 65C835K: without the aerial's own id, its TV app opens "Streaming Channels" instead.
        TvCommand.Link("content://android.media.tv/channel?input=com.tcl.tvinput%2F.TDTVInputService%2FHW1413742848"),
        TvCommand.Link("app://com.tcl.tv/epg"),                 // TCL's own guide, on the aerial (Back shows the channel)
        TvCommand.Key(170),                                     // TV button
        TvCommand.Key(236),                                     // digital aerial button
        TvCommand.Key(242),                                     // aerial / cable button
        TvCommand.Key(172),                                     // guide button
    )
    val wayCount get() = ways.size

    var step by mutableStateOf<LiveTvStep>(LiveTvStep.Choose)
        private set
    val found = mutableStateListOf<FoundTv>()

    private var pairing: TvPairing? = null

    private fun prefs(context: Context) = context.getSharedPreferences("live_tv", Context.MODE_PRIVATE)
    private fun identity(context: Context) = RemoteIdentity.loadOrCreate(context.filesDir)

    fun chosen(context: Context): FoundTv? {
        val p = prefs(context)
        return FoundTv(p.getString("name", null) ?: return null, p.getString("host", null) ?: return null)
    }

    /** Carries on where setup was left; at its last page if it's finished; otherwise at the start. */
    fun openSetup(context: Context) {
        if (step is LiveTvStep.Try) return
        val tv = chosen(context)
        step = when {
            tv == null -> LiveTvStep.Choose
            prefs(context).contains("way") -> LiveTvStep.Done(tv)
            else -> LiveTvStep.Try(tv, 0)   // paired, but nobody has said which way works yet
        }
    }

    fun startAgain() {
        stopPairing()
        step = LiveTvStep.Choose
    }

    fun stopPairing() {
        val old = pairing
        pairing = null
        thread { old?.close() }
    }

    fun choose(tv: FoundTv) {
        step = LiveTvStep.Ready(tv)
    }

    /** The phone page for this setup; its address, or null if there isn't one (no network). */
    fun openPhonePage(context: Context): Pair<PhonePage, String>? {
        val app = context.applicationContext
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val ip = connectivity.getLinkProperties(connectivity.activeNetwork)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address } ?: return null
        val page = PhonePage(
            page = ::phoneContent,
            start = {
                when (val s = step) {
                    is LiveTvStep.Ready -> pair(app, s.tv)
                    is LiveTvStep.Code -> pair(app, s.tv)
                    else -> Unit
                }
            },
            code = { enterCode(app, it) },
        )
        val port = page.open() ?: return null
        return page to PhonePage.address(ip, port)
    }

    private fun phoneContent(): PhonePage.Content = when (val s = step) {
        LiveTvStep.Choose -> PhonePage.Content("Live TV", "Choose the TV on the TV screen first.", waiting = true)
        is LiveTvStep.Ready -> PhonePage.Content("Live TV", "${s.tv.name} will show a 6-character code. You'll type it here.", button = "Show the code")
        is LiveTvStep.Connecting -> PhonePage.Content("One moment…", "Asking ${s.tv.name} for its code.", waiting = true)
        is LiveTvStep.Code -> when {
            s.checking -> PhonePage.Content("One moment…", "Checking the code.", waiting = true)
            s.over -> PhonePage.Content("That didn't work", s.problem.orEmpty(), button = "Show a new code")
            else -> PhonePage.Content("Type the code on the TV", s.problem ?: "Leave the code showing on the TV until it's done.", askCode = true)
        }
        is LiveTvStep.Try, is LiveTvStep.Done -> PhonePage.Content("Paired", "You've finished with the phone. Press Home on the box's remote and carry on there.")
    }

    /** Asks [tv] to show its code. */
    fun pair(context: Context, tv: FoundTv) {
        step = LiveTvStep.Connecting(tv)
        thread(name = "live-tv-pair") {
            pairing?.close()
            try {
                val p = TvPairing(identity(context), tv.host, "Simple TV")
                pairing = p
                p.start()
                step = LiveTvStep.Code(tv)
            } catch (e: Exception) {
                Log.w(TAG, "Pairing with ${tv.name} didn't start", e)
                step = LiveTvStep.Code(tv, "The TV didn't answer. Is it switched on?", over = true)
            }
        }
    }

    /** From the keypad, or from the Mac if the TV's own code window covers it (scripts/live-tv-code.sh). */
    fun enterCode(context: Context, code: String) {
        val tv = (step as? LiveTvStep.Code)?.tv ?: return
        val p = pairing ?: return
        step = LiveTvStep.Code(tv, checking = true)
        thread(name = "live-tv-code") {
            try {
                p.finish(code.trim().uppercase())
                p.close()
                pairing = null
                prefs(context).edit().putString("name", tv.name).putString("host", tv.host).remove("way").apply()
                step = LiveTvStep.Try(tv, 0)
            } catch (e: WrongCodeException) {
                step = LiveTvStep.Code(tv, "That's not the code on the TV. Try again.")
            } catch (e: Exception) {
                Log.w(TAG, "Pairing with ${tv.name} failed", e)
                step = LiveTvStep.Code(tv, "The TV stopped waiting for this code.", over = true)
            }
        }
    }

    /** Sends way [way] to the TV; whether it worked is for the person looking at it to say. */
    fun tryWay(context: Context, tv: FoundTv, way: Int) {
        step = LiveTvStep.Try(tv, way, sent = true)
        thread(name = "live-tv-try") {
            runCatching { TvRemote.send(identity(context), tv.host, ways[way], watchMs = 4_000) }
                .recoverCatching {
                    if (it is TvRefusedException) throw it
                    Log.w(TAG, "way $way failed, trying once more", it)
                    // More plainly: without asking which app is on screen, which some TVs may not like.
                    Thread.sleep(1_000)
                    TvRemote.send(identity(context), tv.host, ways[way])
                }
                .onSuccess { app ->
                    Log.i(TAG, "way $way (${ways[way]}) sent; on the TV's screen now: $app")
                    // Unless the question has been answered already.
                    if (step == LiveTvStep.Try(tv, way, sent = true)) step = LiveTvStep.Try(tv, way, sent = true, opened = app)
                }
                .onFailure {
                    Log.w(TAG, "way $way failed", it)
                    // Not if the person has moved on (answered, or started again with another TV) while it was trying.
                    if (step == LiveTvStep.Try(tv, way, sent = true)) step = LiveTvStep.Try(tv, way, sent = false, problem =
                        if (it is TvRefusedException) "This TV doesn't understand way ${way + 1}. Try the next one."
                        else "Couldn't reach the TV. Is it switched on, and on the same Wi-Fi?\nDetails: ${tv.host}, ${it.message ?: it.javaClass.simpleName}")
                }
        }
    }

    fun nextWay(tv: FoundTv, way: Int) {
        step = LiveTvStep.Try(tv, (way + 1) % ways.size)
    }

    fun keep(context: Context, tv: FoundTv, way: Int) {
        Log.i(TAG, "way $way works on ${tv.name}")
        prefs(context).edit().putInt("way", way).apply()
        step = LiveTvStep.Done(tv)
    }

    /** The tile was pressed. Blocking. Null if the TV took it, otherwise what to tell the person. */
    fun show(context: Context): String? {
        val tv = chosen(context) ?: return "Live TV isn't set up yet"
        val way = ways[prefs(context).getInt("way", 0).coerceIn(ways.indices)]
        val id = identity(context)
        fun attempt(host: String) = runCatching { TvRemote.send(id, host, way) }.onFailure { Log.w(TAG, "Couldn't send to $host", it) }.isSuccess
        if (attempt(tv.host)) return null
        // The router may have given the TV a new address: look for it by name.
        val now = find(context, tv.name, 5_000)
        if (now != null && attempt(now.host)) {
            prefs(context).edit().putString("host", now.host).apply()
            return null
        }
        return "Couldn't reach the TV. Use the TV's own remote"
    }

    private fun find(context: Context, name: String, waitMs: Long): FoundTv? {
        var hit: FoundTv? = null
        val done = CountDownLatch(1)
        val search = Search(context) { if (it.name == name) { hit = it; done.countDown() } }
        done.await(waitMs, TimeUnit.MILLISECONDS)
        search.stop()
        return hit
    }

    /** Lists TVs in [found] until the returned search is stopped. */
    fun search(context: Context): Search {
        found.clear()
        return Search(context) { tv ->
            found.removeAll { it.name == tv.name }
            found.add(tv)
        }
    }

    /** Android TVs announce their remote service on the home network; this box does too, and is left out. */
    class Search(context: Context, private val onFound: (FoundTv) -> Unit) : NsdManager.DiscoveryListener {
        private val nsd = context.getSystemService(NsdManager::class.java)
        private val waiting = ConcurrentLinkedQueue<NsdServiceInfo>()
        @Volatile private var resolving = false
        @Volatile private var stopped = false

        init {
            runCatching { nsd.discoverServices("_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, this) }
                .onFailure { Log.w(TAG, "Couldn't look for TVs", it) }
        }

        fun stop() {
            if (stopped) return
            stopped = true
            runCatching { nsd.stopServiceDiscovery(this) }
        }

        override fun onServiceFound(info: NsdServiceInfo) {
            waiting.add(info)
            resolveNext()
        }

        // Android looks up one address at a time.
        @Synchronized
        private fun resolveNext() {
            if (resolving || stopped) return
            val info = waiting.poll() ?: return
            resolving = true
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val address = addresses(info).firstOrNull { it is Inet4Address }
                    if (address != null && address !in ourAddresses()) onFound(FoundTv(info.serviceName, address.hostAddress.orEmpty()))
                    next()
                }

                override fun onResolveFailed(info: NsdServiceInfo, error: Int) = next()

                private fun next() {
                    resolving = false
                    resolveNext()
                }
            })
        }

        private fun addresses(info: NsdServiceInfo): List<InetAddress> =
            if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else @Suppress("DEPRECATION") listOfNotNull(info.host)

        private fun ourAddresses() = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
        }.getOrDefault(emptyList())

        override fun onServiceLost(info: NsdServiceInfo) = Unit
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
    }
}
