package app.morningroutine

import android.content.Context
import androidx.core.content.edit
import java.lang.ref.WeakReference
import java.time.LocalDate

/**
 * Lets a parent stop the routine that is on screen: the test routine from its ✕ button, a real
 * one from the settings (behind the PIN). A stopped real routine stays stopped for the rest of
 * the day, so the app doesn't bring it back when it is opened again.
 */
object RoutineControl {
    private const val PREFS = "routine-control"
    private const val KEY_STOPPED = "stopped-date"

    @Volatile private var running: WeakReference<RoutineActivity>? = null

    fun attach(a: RoutineActivity) { running = WeakReference(a) }
    fun detach(a: RoutineActivity) { if (running?.get() === a) running = null }

    val isRunning: Boolean get() = running?.get()?.let { !it.isFinishing && !it.isDestroyed } == true

    /** Stops the routine on screen, if any. */
    fun stop(ctx: Context) {
        val a = running?.get() ?: return
        if (!a.isTest) prefs(ctx).edit { putString(KEY_STOPPED, LocalDate.now().toString()) }
        a.stopRoutine()
    }

    fun stoppedToday(ctx: Context): Boolean = prefs(ctx).getString(KEY_STOPPED, null) == LocalDate.now().toString()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
