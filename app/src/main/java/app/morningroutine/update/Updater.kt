package app.morningroutine.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import app.morningroutine.data.ReleaseCheck
import app.morningroutine.data.ReleaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Updates the app from the tagged releases on GitHub (never from the rolling "latest" build).
 * Checks the release, downloads its APK, verifies it and hands it to Android's installer,
 * which asks for one tap. Android itself refuses an APK signed with another key.
 */
object Updater {
    private const val API = "https://api.github.com/repos/docdru/MorningRoutine/releases/latest"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    internal const val ACTION_STATUS = "app.morningroutine.UPDATE_STATUS"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: ReleaseInfo) : State
        data class Downloading(val release: ReleaseInfo, val percent: Int) : State
        data class Installing(val release: ReleaseInfo) : State
        /** Android needs "Install unknown apps" allowed for this app first. */
        data class NeedsPermission(val release: ReleaseInfo) : State
        data class Failed(val message: String, val release: ReleaseInfo? = null) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    @Volatile private var lastCheck = 0L

    fun installedVersionCode(ctx: Context): Long = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
    fun installedVersionName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** Checks unless it did so recently. Called when the settings open. */
    suspend fun checkIfDue(ctx: Context) {
        if (System.currentTimeMillis() - lastCheck < CHECK_EVERY_MS) return
        check(ctx)
    }

    suspend fun check(ctx: Context) {
        if (_state.value.busy()) return
        _state.value = State.Checking
        _state.value = try {
            val json = withContext(Dispatchers.IO) { fetchText(API) }
            lastCheck = System.currentTimeMillis()
            val release = json?.let { ReleaseCheck.parseLatest(it) }
            if (release != null && ReleaseCheck.isNewer(release, installedVersionCode(ctx))) State.Available(release)
            else State.UpToDate
        } catch (e: Exception) {
            State.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    suspend fun install(ctx: Context, release: ReleaseInfo) {
        if (_state.value.busy()) return
        val app = ctx.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = State.NeedsPermission(release)
            return
        }
        _state.value = State.Downloading(release, 0)
        try {
            val apk = withContext(Dispatchers.IO) { download(app, release) }
            withContext(Dispatchers.IO) { verify(app, release, apk) }
            _state.value = State.Installing(release)
            withContext(Dispatchers.IO) { startSession(app, apk) }
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: e.javaClass.simpleName, release)
        }
    }

    fun unknownAppsSettings(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))

    private fun State.busy() = this is State.Checking || this is State.Downloading || this is State.Installing

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true // GitHub redirects downloads to its file host, both https
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "MorningRoutine-updater")
        }

    /** The release JSON, or null when there is no tagged release yet (404). */
    private fun fetchText(url: String): String? {
        val c = open(url)
        try {
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) error("GitHub answered ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun download(ctx: Context, r: ReleaseInfo): File {
        val dir = File(ctx.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "update.apk")
        val c = open(r.apkUrl)
        try {
            if (c.responseCode != 200) error("Download failed (${c.responseCode})")
            if (!c.url.protocol.equals("https", true)) error("Download was not over https")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: r.apkSize
            val sha = MessageDigest.getInstance("SHA-256")
            var done = 0L
            c.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > MAX_APK_BYTES) error("Download too large")
                        output.write(buf, 0, n)
                        sha.update(buf, 0, n)
                        if (total > 0) _state.value = State.Downloading(r, (done * 100 / total).toInt().coerceIn(0, 100))
                    }
                }
            }
            if (r.apkSize > 0 && done != r.apkSize) error("Download incomplete")
            val hex = sha.digest().joinToString("") { "%02x".format(it) }
            if (r.sha256 != null && hex != r.sha256) error("Checksum mismatch")
            return out
        } finally {
            c.disconnect()
        }
    }

    /** Same app, and really newer; the signature is checked by Android when it installs. */
    private fun verify(ctx: Context, r: ReleaseInfo, apk: File) {
        val info = ctx.packageManager.getPackageArchiveInfo(apk.path, 0) ?: error("Not a valid APK")
        if (info.packageName != ctx.packageName) error("APK is for another app")
        if (info.longVersionCode <= installedVersionCode(ctx)) error("APK is not newer than the installed app")
        if (info.longVersionCode != r.versionCode) error("APK version does not match the release")
    }

    private fun startSession(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val status = Intent(ctx, UpdateStatusReceiver::class.java).setAction(ACTION_STATUS)
            // Explicit and mutable: the installer adds the result extras to this intent.
            val pi = PendingIntent.getBroadcast(ctx, id, status, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pi.intentSender)
        }
    }

    internal fun onStatus(ctx: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            // On success Android restarts the app; MY_PACKAGE_REPLACED reschedules the alarm.
            PackageInstaller.STATUS_SUCCESS -> _state.value = State.UpToDate
            else -> {
                val release = (_state.value as? State.Installing)?.release
                _state.value = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    if (release != null) State.Available(release) else State.Idle
                } else {
                    State.Failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Install failed ($status)", release)
                }
            }
        }
    }
}

/** Receives the installer's answers for [Updater]. */
class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Updater.ACTION_STATUS) Updater.onStatus(ctx, intent)
    }
}
