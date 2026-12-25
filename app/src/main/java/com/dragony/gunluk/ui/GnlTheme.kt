package com.dragony.gunluk.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.dragony.gunluk.data.GnlPrefs
import com.dragony.gunluk.R
import com.dragony.gunluk.lock.GnlLock
import com.dragony.gunluk.lock.LockActivity

/** Maps the shared [GnlPrefs] choices (look and accent) to Gun's theme overlays. */
internal object GnlTheme {

    private fun accentOverlay(id: String): Int = when (id) {
        "teal" -> R.style.ThemeOverlay_Gnl_Teal
        "lavender" -> R.style.ThemeOverlay_Gnl_Lavender
        "rose" -> R.style.ThemeOverlay_Gnl_Rose
        "sunset" -> R.style.ThemeOverlay_Gnl_Sunset
        else -> R.style.ThemeOverlay_Gnl_Ocean
    }

    /** Call before super.onCreate so the views are inflated with the right colors. */
    fun apply(activity: Activity) {
        val theme = activity.theme
        theme.applyStyle(accentOverlay(GnlPrefs.accent(activity)), true)
        when (GnlPrefs.themeMode(activity)) {
            "black" -> theme.applyStyle(R.style.ThemeOverlay_Gnl_Black, true)
            "white" -> theme.applyStyle(R.style.ThemeOverlay_Gnl_White, true)
        }
    }
}

/**
 * Base for Günlük's screens: applies the accent / plain overlays, draws edge-to-edge,
 * recreates itself when the look was changed in Settings, and shows the lock screen first
 * when the app lock is on and the app was away. With the lock on, the screen is also kept
 * out of screenshots and the recent-apps preview (FLAG_SECURE).
 */
abstract class GnlBaseActivity : AppCompatActivity() {

    private var themeStamp: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        GnlTheme.apply(this)
        themeStamp = GnlPrefs.stamp(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val light = !gnlIsNight()
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    /** LockActivity says true so it does not lock itself. */
    protected open val isLockScreen: Boolean = false

    override fun onResume() {
        super.onResume()
        applySecureFlag()
        val now = GnlPrefs.stamp(this)
        if (themeStamp != null && themeStamp != now) {
            themeStamp = now
            recreate()
            return
        }
        if (!isLockScreen && !GnlLock.lockShowing && GnlLock.needsUnlock(this)) {
            GnlLock.lockShowing = true
            startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
    }

    protected fun applySecureFlag() {
        if (GnlLock.isEnabled(this)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
