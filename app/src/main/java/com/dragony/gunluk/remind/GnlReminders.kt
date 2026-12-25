package com.dragony.gunluk.remind

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.dragony.gunluk.data.GnlPrefs
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The daily "how was your day?" reminder. One inexact alarm is kept for the next reminder time
 * (today if it is still ahead, otherwise tomorrow). When it fires, GnlAlarmReceiver shows the
 * note only if nothing was written today, then sets the next one. No exact-alarm permission is
 * needed: setAndAllowWhileIdle may arrive a few minutes late, which is fine for a gentle note.
 */
object GnlReminders {

    const val ACTION_FIRE = "com.dragony.gunluk.action.REMIND"
    private const val REQUEST_CODE = 1

    private fun pending(app: Context): PendingIntent =
        PendingIntent.getBroadcast(
            app, REQUEST_CODE,
            Intent(app, GnlAlarmReceiver::class.java).setAction(ACTION_FIRE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** The next moment (epoch millis) the reminder time comes round after [now]. */
    fun nextMoment(ctx: Context, now: Long = System.currentTimeMillis()): Long {
        val minute = GnlPrefs.remindMinute(ctx)
        val time = LocalTime.of(minute / 60, minute % 60)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val todayAt = LocalDateTime.of(today, time).atZone(zone).toInstant().toEpochMilli()
        if (todayAt > now) return todayAt
        return LocalDateTime.of(today.plusDays(1), time).atZone(zone).toInstant().toEpochMilli()
    }

    /** Sets the alarm for the next reminder time when the reminder is on, otherwise clears it. */
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = pending(app)
        if (!GnlPrefs.remindOn(app)) {
            am.cancel(pi)
            return
        }
        val at = nextMoment(app)
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: Exception) {
            try {
                am.set(AlarmManager.RTC_WAKEUP, at, pi)
            } catch (e2: Exception) {
                // nothing more we can do
            }
        }
    }
}
