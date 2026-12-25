package com.dragony.gunluk.remind

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlPrefs
import com.dragony.gunluk.ui.EditActivity
import java.time.LocalDate

/** The evening reminder notification ("How was your day?"). */
object GnlNotifier {

    const val CHANNEL = "gnl_reminders"
    private const val NOTIFICATION_ID = 2101
    private const val OPEN_REQUEST = 2102

    private val lines = intArrayOf(
        R.string.gnl_rem_text_1,
        R.string.gnl_rem_text_2,
        R.string.gnl_rem_text_3,
        R.string.gnl_rem_text_4,
    )

    /** Creates (or renames, after a language change) the reminder channel. */
    fun createChannels(base: Context) {
        val ctx = GnlPrefs.localized(base)
        val nm = base.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL, ctx.getString(R.string.gnl_channel), NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = ctx.getString(R.string.gnl_channel_desc) }
        try {
            nm.createNotificationChannel(ch)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun canPost(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }

    /** Shows the gentle "how was your day?" note; tapping it opens a new entry. */
    fun showReminder(base: Context) {
        if (!canPost(base)) return
        createChannels(base)
        val ctx = GnlPrefs.localized(base)
        val title = ctx.getString(R.string.gnl_rem_title)
        val text = ctx.getString(lines[LocalDate.now().dayOfYear % lines.size])

        val openIntent = EditActivity.intent(base).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val open = PendingIntent.getActivity(
            base, OPEN_REQUEST, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(base, CHANNEL)
            .setSmallIcon(R.drawable.gnl_ic_stat)
            .setColor(GnlPrefs.accentColor(base))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setShowWhen(true)
            .build()
        try {
            NotificationManagerCompat.from(base).notify(NOTIFICATION_ID, n)
        } catch (se: SecurityException) {
            // permission was taken away in the meantime
        }
    }

    /** "Send a test notification" in Settings: the same note now. False when it can't be shown. */
    fun showTest(base: Context): Boolean {
        if (!canPost(base)) return false
        showReminder(base)
        return true
    }
}
