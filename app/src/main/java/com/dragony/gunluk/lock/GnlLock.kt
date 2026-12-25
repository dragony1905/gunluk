package com.dragony.gunluk.lock

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import com.dragony.gunluk.data.GnlPrefs
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The optional app lock. The PIN is kept only as a salted SHA-256 hash. The app counts as
 * unlocked until it has been in the background for [GRACE_MS]; then the next screen that
 * opens shows LockActivity first. A fresh process always starts locked.
 */
object GnlLock {

    const val PIN_LENGTH = 4
    private const val GRACE_MS = 3_000L

    @Volatile private var unlocked = false
    @Volatile private var started = 0
    @Volatile private var backgroundSince = 0L
    @Volatile private var skipOnce = false

    /** Set while LockActivity is open, so screens behind it don't start a second one. */
    @Volatile var lockShowing = false

    fun isEnabled(ctx: Context): Boolean = GnlPrefs.lockOn(ctx)

    /** True when a screen that is opening should show the lock first. */
    fun needsUnlock(ctx: Context): Boolean = isEnabled(ctx) && !unlocked

    fun markUnlocked() { unlocked = true }

    /** Call right before opening a system picker (backup file) so returning does not lock. */
    fun suspendOnce() { skipOnce = true }

    private fun hash(pin: String, salt: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest((salt + ":" + pin).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { String.format("%02x", it) }
    }

    fun setPin(ctx: Context, pin: String) {
        val saltBytes = ByteArray(16)
        SecureRandom().nextBytes(saltBytes)
        val salt = saltBytes.joinToString("") { String.format("%02x", it) }
        GnlPrefs.setPin(ctx, hash(pin, salt), salt)
        GnlPrefs.setLockOn(ctx, true)
        unlocked = true
    }

    fun check(ctx: Context, pin: String): Boolean {
        val stored = GnlPrefs.pinHash(ctx)
        if (stored.isEmpty()) return false
        return MessageDigest.isEqual(
            stored.toByteArray(Charsets.UTF_8),
            hash(pin, GnlPrefs.pinSalt(ctx)).toByteArray(Charsets.UTF_8),
        )
    }

    /** Turns the lock off and forgets the PIN. */
    fun disable(ctx: Context) {
        GnlPrefs.clearPin(ctx)
        unlocked = true
    }

    /** Registered once from App: tracks when the whole app goes to the background. */
    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (started == 0 && backgroundSince > 0L) {
                    val away = SystemClock.elapsedRealtime() - backgroundSince
                    if (skipOnce) {
                        skipOnce = false
                    } else if (away >= GRACE_MS) {
                        unlocked = false
                    }
                }
                started++
            }

            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0) backgroundSince = SystemClock.elapsedRealtime()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
