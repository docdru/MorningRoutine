package app.morningroutine.sound

import android.content.Context
import android.media.AudioManager
import androidx.core.content.edit

/**
 * Keeps the volumes from before a routine on disk, so they can be put back even if the app
 * was killed in the middle of a routine (see [restoreLeftovers], called when the app starts).
 */
object VolumeMemory {
    private const val PREFS = "saved-volumes"

    fun save(ctx: Context, volumes: Map<Int, Int>) =
        prefs(ctx).edit(commit = true) { clear(); volumes.forEach { (s, v) -> putInt(s.toString(), v) } }

    fun clear(ctx: Context) = prefs(ctx).edit(commit = true) { clear() }

    /** Restores volumes left over from a routine that never finished, then forgets them. */
    fun restoreLeftovers(ctx: Context) {
        val p = prefs(ctx)
        if (p.all.isEmpty()) return
        val audio = ctx.getSystemService(AudioManager::class.java)
        p.all.forEach { (k, v) ->
            val stream = k.toIntOrNull() ?: return@forEach
            if (v is Int) runCatching { audio.setStreamVolume(stream, v, 0) }
        }
        clear(ctx)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
