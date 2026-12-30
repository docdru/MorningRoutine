package app.morningroutine

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import app.morningroutine.alarm.Alarms
import app.morningroutine.data.FinishedMorning
import app.morningroutine.data.Known
import app.morningroutine.data.Planner
import app.morningroutine.data.ServerClient
import app.morningroutine.data.ServerException
import app.morningroutine.data.ServerException.Reason
import app.morningroutine.data.ServerState
import app.morningroutine.data.Store
import app.morningroutine.data.withRoutine
import app.morningroutine.data.withStars
import app.morningroutine.web.WebServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/** This tablet's connection to the server. In a file of its own: the token is not a setting. */
@Serializable
data class ServerLink(
    val address: String,
    val token: String,
    val child: String,
    /** Milliseconds since 1970. */
    val lastContact: Long = 0,
    val problem: Reason? = null,
    /** Not yet known to the server. */
    val mornings: List<FinishedMorning> = emptyList(),
) {
    override fun toString() = "ServerLink" // never in a log
}

/** What the server knows about the morning of [day], from the tablet and the watch. */
data class Morning(
    val day: LocalDate,
    val finished: Boolean,
    /** Steps and questions, named as in the [RoutineEngine]. */
    val done: Set<String>,
    /** What the watch asks about. Empty as soon as the watch or the server is out of reach. */
    val watchAsks: Set<String>,
)

/**
 * Keeps the routine and the stars the same as on the server. The tablet always has its own copy in
 * [Store], and the alarm only uses that: without the server, the last known routine goes on.
 */
class ServerSync private constructor(private val ctx: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val file = AtomicFile(File(ctx.filesDir, "server.json"))
    private val _link = MutableStateFlow(load())
    val link: StateFlow<ServerLink?> = _link.asStateFlow()

    private val _morning = MutableStateFlow<Morning?>(null)
    val morning: StateFlow<Morning?> = _morning.asStateFlow()

    /** What was tapped here, and when. Sent each time, so nothing gets lost. */
    @Volatile private var tapped: Pair<LocalDate, Set<String>>? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val oneAtATime = Mutex()

    // ---- Connecting --------------------------------------------------------------------------

    /**
     * Connects this tablet. A child that is new on the server gets this tablet's routine and stars;
     * otherwise the server's replace the ones here.
     * @throws ServerException and changes nothing here then
     */
    suspend fun connect(typedAddress: String, code: String) = background<Unit> {
        val address = ServerClient.normalized(typedAddress)
        val version = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        val paired = ServerClient(address).pair(code, Build.MODEL, version)
        val client = ServerClient(address, paired.token)
        try {
            val store = Store.get(ctx)
            if (paired.untouched) client.handOver(store.settings.value, store.rewards.value)
            oneAtATime.withLock {
                val state = client.state()
                store.settings.value.withRoutine(state.routine) // usable? otherwise don't connect
                save(ServerLink(address, paired.token, paired.child))
                apply(state)
            }
        } catch (e: Exception) {
            runCatching { client.unpair() }
            save(null)
            throw e as? ServerException ?: ServerException(Reason.FAILED)
        }
        WebServer.apply(ctx, Store.get(ctx).settings.value)
        scheduleTick(ctx)
    }

    /** The routine stays on this tablet and can be changed here again. */
    suspend fun disconnect() = background<Unit> {
        val old = link.value ?: return@background
        oneAtATime.withLock {
            save(null)
            tapped = null
            _morning.value = null
        }
        WebServer.apply(ctx, Store.get(ctx).settings.value)
        runCatching { ServerClient(old.address, old.token).unpair() }
    }

    // ---- Staying in step ---------------------------------------------------------------------

    /** A real morning ended on this tablet. Kept until the server has it. */
    fun report(morning: FinishedMorning) {
        change { it.copy(mornings = it.mornings.filter { m -> m.date != morning.date }.takeLast(59) + morning) }
        syncSoon()
    }

    /** A step or question was tapped here in a real morning: the watch doesn't have to ask. */
    fun tapped(day: LocalDate, name: String) {
        if (_link.value == null) return
        synchronized(this) { tapped = day to tapped?.takeIf { it.first == day }?.second.orEmpty() + name }
        syncSoon()
    }

    fun syncSoon(): Job = scope.launch { sync() }

    /** One round. Returns what the server knows now, or null if it didn't work; the reason is in [link]. */
    suspend fun sync(): Known? = oneAtATime.withLock {
        val link = _link.value ?: return null
        val client = ServerClient(link.address, link.token)
        try {
            if (link.mornings.isNotEmpty()) {
                client.report(link.mornings)
                change { it.copy(mornings = it.mornings - link.mornings.toSet()) }
            }
            val mine = tapped?.takeIf { it.first == LocalDate.now() }
            val state = if (mine == null) client.state() else client.taps(mine.first.toString(), mine.second)
            apply(state)
            state.known
        } catch (e: ServerException) {
            failed(e.reason)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "This version can't use the server's routine")
            failed(Reason.FAILED)
            null
        }
    }

    /** While a screen of the app is open: changes on the server arrive within seconds. */
    suspend fun follow() {
        var pause = FIRST_PAUSE_MS
        while (true) {
            val link = _link.value
            val known = if (link == null) null else background { sync() }
            if (link == null || known == null) {
                delay(pause)
                pause = minOf(pause * 2, MAX_PAUSE_MS)
                continue
            }
            pause = FIRST_PAUSE_MS
            try {
                val client = ServerClient(link.address, link.token)
                do {
                    val now = background { client.wait(known) }
                } while (now == known && _link.value?.token == link.token)
            } catch (e: ServerException) {
                failed(e.reason)
                delay(FIRST_PAUSE_MS)
            }
        }
    }

    private fun apply(state: ServerState) {
        val store = Store.get(ctx)
        val old = store.settings.value
        // Only on a change: it plans the alarm anew.
        if (old.withRoutine(state.routine) != old) {
            store.update { it.withRoutine(state.routine) }
            // Heard of an earlier wake time only after it: better late than no alarm at all today.
            if (Planner.wakeMissedByChange(LocalDateTime.now(), old, store.settings.value) &&
                old.setupDone && !state.finishedToday && !RoutineControl.stoppedToday(ctx) && !RoutineControl.isRunning
            ) Alarms.fire(ctx, test = false)
        }
        synchronized(this) {
            // A morning that ended during the request is not in the server's count yet.
            if (_link.value?.mornings.isNullOrEmpty()) store.updateRewards { it.withStars(state.stars) }
        }
        _morning.value = Morning(LocalDate.now(), state.finishedToday, state.doneToday, state.watchAsks)
        change { it.copy(child = state.child, lastContact = System.currentTimeMillis(), problem = null) }
    }

    private fun failed(reason: Reason) {
        Log.w(TAG, "Server: $reason")
        _morning.update { it?.copy(watchAsks = emptySet()) } // unknown, so the tablet asks
        change { it.copy(problem = reason) }
    }

    /** Requests can't be interrupted. An abandoned one ends by itself, without holding up a screen. */
    private suspend fun <T> background(work: suspend () -> T): T = scope.async { work() }.await()

    // ---- File --------------------------------------------------------------------------------

    @Synchronized
    private fun change(change: (ServerLink) -> ServerLink) {
        val old = _link.value ?: return
        val new = change(old)
        if (new != old) save(new)
    }

    @Synchronized
    private fun save(new: ServerLink?) {
        _link.value = new
        if (new == null) {
            file.delete()
            return
        }
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(ServerLink.serializer(), new).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: java.io.IOException) {
            file.failWrite(out)
            Log.e(TAG, "Can't save", e)
        }
    }

    private fun load(): ServerLink? = try {
        if (file.baseFile.exists()) json.decodeFromString(ServerLink.serializer(), file.readFully().decodeToString()) else null
    } catch (e: Exception) {
        Log.e(TAG, "Can't read the server connection: ${e.javaClass.simpleName}")
        null
    }

    companion object {
        private const val TAG = "ServerSync"
        private const val FIRST_PAUSE_MS = 5_000L
        private const val MAX_PAUSE_MS = 5 * 60_000L
        private const val TICK_MS = 30 * 60_000L

        /** After this long without the server, the home screen shows the parents' warning sign. */
        private const val STALE_MS = 48 * 60 * 60_000L

        @SuppressLint("StaticFieldLeak") // the application context
        @Volatile private var instance: ServerSync? = null
        fun get(ctx: Context): ServerSync = instance ?: synchronized(this) {
            instance ?: ServerSync(ctx.applicationContext).also { instance = it }
        }

        /** Changes don't arrive here, so the alarm may ring at an old time. */
        fun isStale(link: ServerLink?): Boolean = link != null &&
            (link.problem == Reason.REMOVED || System.currentTimeMillis() - link.lastContact > STALE_MS)

        /**
         * The next look at the server while the app is closed. An exact alarm, because a wake time that
         * was changed in the evening has to arrive during the night, when Android defers everything else.
         */
        fun scheduleTick(ctx: Context) {
            if (get(ctx).link.value == null) return
            val am = ctx.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(
                ctx, 5, Intent(ctx, SyncReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val at = System.currentTimeMillis() + TICK_MS
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
}

class SyncReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        ServerSync.scheduleTick(ctx)
        val pending = goAsync()
        val sync = ServerSync.get(ctx).syncSoon()
        CoroutineScope(Dispatchers.Default).launch {
            withTimeoutOrNull(9_000) { sync.join() } // Android's limit for receivers is 10 seconds
            pending.finish()
        }
    }
}
