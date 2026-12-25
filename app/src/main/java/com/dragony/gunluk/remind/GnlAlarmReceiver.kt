package com.dragony.gunluk.remind

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dragony.gunluk.data.GnlPrefs
import com.dragony.gunluk.data.GnlStore
import java.time.LocalDate

/**
 * The reminder alarm, plus restart / app update / clock and time-zone changes. On the alarm the
 * evening note is shown only when nothing was written today; every time the next alarm is set.
 * The store is read on a worker thread (goAsync) so the main thread is never blocked.
 */
class GnlAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val action = intent.action
        val result = goAsync()
        Thread {
            try {
                if (action == GnlReminders.ACTION_FIRE && GnlPrefs.remindOn(app)) {
                    if (GnlStore.onDate(app, LocalDate.now()).isEmpty()) {
                        GnlNotifier.showReminder(app)
                    }
                }
            } catch (e: Exception) {
                // never crash from the background
            } finally {
                try {
                    GnlReminders.schedule(app)
                } catch (e: Exception) {
                    // ignore
                }
                result.finish()
            }
        }.start()
    }
}
