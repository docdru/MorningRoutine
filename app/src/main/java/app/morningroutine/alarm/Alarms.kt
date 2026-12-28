package app.morningroutine.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.morningroutine.MainActivity
import app.morningroutine.R
import app.morningroutine.RoutineActivity
import app.morningroutine.ServerSync
import app.morningroutine.data.Planner
import app.morningroutine.data.Store
import java.time.LocalDateTime
import java.time.ZoneId

object Alarms {
    const val CHANNEL = "routine-alarm"
    private const val NOTIF_ID = 7
    const val ACTION_WAKE = "app.morningroutine.WAKE"

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val ch = NotificationChannel(CHANNEL, ctx.getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
            description = ctx.getString(R.string.channel_desc)
            setSound(null, null) // the routine plays its own gentle sounds
            enableVibration(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
        }
        nm.createNotificationChannel(ch)
    }

    private fun wakeIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 1, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_WAKE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Schedules the next wake-up. Returns the time, or null if nothing is planned. */
    fun scheduleNext(ctx: Context): LocalDateTime? {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = wakeIntent(ctx)
        am.cancel(pi)
        val s = Store.get(ctx).settings.value
        val plan = Planner.nextWake(LocalDateTime.now(), s) ?: return null
        val at = plan.wake.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val show = PendingIntent.getActivity(
            ctx, 2, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // setAlarmClock is exact, works in Doze, and shows the alarm icon in the status bar.
        if (am.canScheduleExactAlarms()) {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
        return plan.wake
    }

    /** Test alarm in [seconds] seconds (from the setup screen). */
    fun scheduleTest(ctx: Context, seconds: Int) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val at = System.currentTimeMillis() + seconds * 1000L
        val pi = PendingIntent.getBroadcast(
            ctx, 3, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_WAKE).putExtra("test", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (am.canScheduleExactAlarms()) am.setAlarmClock(AlarmManager.AlarmClockInfo(at, pi), pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Shows the routine full screen over the lock screen via a full-screen-intent notification. */
    fun fire(ctx: Context, test: Boolean) {
        ensureChannel(ctx)
        val open = Intent(ctx, RoutineActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("test", test)
        val full = PendingIntent.getActivity(ctx, 4, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_sun)
            .setContentTitle(ctx.getString(R.string.notif_title))
            .setContentText(ctx.getString(R.string.notif_text))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setAutoCancel(true)
            .setOngoing(false)
            .build()
        val canNotify = ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (canNotify) ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
        // Also try to start the activity directly. This is allowed when "Appear on top" is granted,
        // and harmless otherwise (the full-screen notification takes over).
        runCatching { ctx.startActivity(open) }
    }

    fun clearNotification(ctx: Context) =
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)

    /** True when everything the morning wake-up depends on is allowed. */
    fun ready(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() &&
            canUseFullScreen(ctx)

    fun canUseFullScreen(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 34) ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() else true
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val test = intent.getBooleanExtra("test", false)
        Alarms.fire(ctx, test)
        if (!test) Alarms.scheduleNext(ctx)
    }
}

/** Re-plans the alarm after reboot, app update, clock/time zone changes or permission changes. */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Alarms.scheduleNext(ctx)
        ServerSync.scheduleTick(ctx)
    }
}
