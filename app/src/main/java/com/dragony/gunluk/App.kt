package com.dragony.gunluk

import android.app.Application
import com.dragony.gunluk.data.GnlPrefs
import com.dragony.gunluk.lock.GnlLock
import com.dragony.gunluk.remind.GnlNotifier
import com.dragony.gunluk.remind.GnlReminders

/** Startup: light/dark mode, the app lock, the reminder channel and the next reminder alarm. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        GnlPrefs.applyNightMode(this)
        GnlLock.install(this)
        GnlNotifier.createChannels(this)
        GnlReminders.schedule(this)
    }
}
