package app.morningroutine

import android.content.Context
import android.os.Build
import java.io.File
import java.time.LocalDateTime

/**
 * Keeps the stack trace of the last crash in the app's private files, so a parent can see
 * and share it from Settings without a computer or adb. Nothing is sent anywhere by itself.
 */
object CrashLog {
    private const val FILE = "last-crash.txt"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { File(app.filesDir, FILE).writeText(report(app, thread, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(ctx: Context): String? =
        runCatching { File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull()?.takeIf { it.isNotBlank() }

    fun clear(ctx: Context) {
        File(ctx.filesDir, FILE).delete()
    }

    private fun report(ctx: Context, thread: Thread, error: Throwable): String = buildString {
        val version = runCatching {
            val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${p.versionName} (${p.longVersionCode})"
        }.getOrDefault("?")
        appendLine("Time: ${LocalDateTime.now()}")
        appendLine("App: $version")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.DISPLAY}")
        appendLine("Thread: ${thread.name}")
        appendLine()
        append(error.stackTraceToString().take(20_000))
    }
}
