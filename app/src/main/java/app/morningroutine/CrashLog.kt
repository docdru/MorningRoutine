package app.morningroutine

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Bundle
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Keeps what is needed to understand a crash, in the app's private files, so a parent can see
 * and share it from Settings without a computer or adb. Nothing is sent anywhere by itself.
 *
 * - the stack trace of the last uncaught exception,
 * - Android's own record of why the app's process ended (also for native crashes, ANRs and
 *   kills by the system, which no exception handler sees),
 * - the last few activity lifecycle events, to see what happened just before.
 */
object CrashLog {
    private const val FILE = "last-crash.txt"
    private const val DISMISSED = "crash-dismissed-at.txt"
    private const val EVENTS = "recent-events.txt"
    private const val MAX_EVENTS = 40

    private val events = ArrayDeque<String>()

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                event(app, "uncaught ${error.javaClass.simpleName} on ${thread.name}")
                File(app.filesDir, FILE).writeText(report(app, thread, error))
            }
            previous?.uncaughtException(thread, error)
        }
        runCatching { File(app.filesDir, EVENTS).readLines().takeLast(MAX_EVENTS).forEach { events.addLast(it) } }
        event(app, "process start (pid ${android.os.Process.myPid()})")
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private fun log(a: Activity, what: String) = event(app, "${a.javaClass.simpleName} $what")
            override fun onActivityCreated(a: Activity, b: Bundle?) = log(a, if (b == null) "created" else "re-created")
            override fun onActivityStarted(a: Activity) = log(a, "started")
            override fun onActivityResumed(a: Activity) = log(a, "resumed")
            override fun onActivityPaused(a: Activity) = log(a, "paused")
            override fun onActivityStopped(a: Activity) = log(a, "stopped")
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = log(a, "saving state")
            override fun onActivityDestroyed(a: Activity) =
                log(a, "destroyed" + if (a.isFinishing) " (finishing)" else if (a.isChangingConfigurations) " (config change)" else "")
        })
    }

    /** Adds one line to the recent events, e.g. "holiday import: file picker launched". */
    @Synchronized
    fun event(ctx: Context, text: String) {
        events.addLast("${LocalDateTime.now().withNano(0)} $text")
        while (events.size > MAX_EVENTS) events.removeFirst()
        runCatching { File(ctx.filesDir, EVENTS).writeText(events.joinToString("\n")) }
    }

    /** Everything worth showing since the last Dismiss, or null when nothing went wrong. */
    fun read(ctx: Context): String? {
        val crash = runCatching { File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
        val exits = exitReasons(ctx)
        if (crash == null && exits == null) return null
        return buildString {
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.DISPLAY}")
            appendLine("App: ${version(ctx)}")
            if (exits != null) {
                appendLine()
                appendLine("== Why Android ended the app ==")
                append(exits)
            }
            if (crash != null) {
                appendLine()
                appendLine("== Last crash ==")
                appendLine(crash)
            }
            appendLine()
            appendLine("== Recent events ==")
            synchronized(this@CrashLog) { events.toList() }.forEach { appendLine(it) }
        }
    }

    fun clear(ctx: Context) {
        File(ctx.filesDir, FILE).delete()
        runCatching { File(ctx.filesDir, DISMISSED).writeText(System.currentTimeMillis().toString()) }
    }

    private fun dismissedAt(ctx: Context): Long =
        runCatching { File(ctx.filesDir, DISMISSED).readText().trim().toLong() }.getOrDefault(0L)

    private val IGNORED = setOf(ApplicationExitInfo.REASON_PACKAGE_UPDATED)

    private fun exitReasons(ctx: Context): String? {
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return null
        val since = dismissedAt(ctx)
        val list = runCatching { am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5) }.getOrNull().orEmpty()
            .filter { it.timestamp > since && it.reason !in IGNORED }
        if (list.isEmpty()) return null
        return buildString {
            for (e in list.take(3)) {
                val time = LocalDateTime.ofInstant(Instant.ofEpochMilli(e.timestamp), ZoneId.systemDefault()).withNano(0)
                appendLine("$time ${reasonName(e.reason)} status=${e.status} importance=${e.importance} pid=${e.pid}")
                e.description?.takeIf { it.isNotBlank() }?.let { appendLine("  $it") }
                if (e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || e.reason == ApplicationExitInfo.REASON_ANR) {
                    runCatching {
                        e.traceInputStream?.bufferedReader()?.use { r -> r.lineSequence().take(60).forEach { appendLine("  $it") } }
                    }
                }
            }
        }
    }

    private fun reasonName(r: Int) = when (r) {
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        else -> "reason $r"
    }

    private fun version(ctx: Context) = runCatching {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "${p.versionName} (${p.longVersionCode})"
    }.getOrDefault("?")

    private fun report(ctx: Context, thread: Thread, error: Throwable): String = buildString {
        appendLine("Time: ${LocalDateTime.now().withNano(0)}")
        appendLine("App: ${version(ctx)}")
        appendLine("Thread: ${thread.name}")
        appendLine()
        append(error.stackTraceToString().take(20_000))
    }
}
