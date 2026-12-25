package com.dragony.gunluk.data

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import java.util.Locale
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/**
 * Look, language, reminder and lock settings. Stored in "gnl_prefs" (on the phone only).
 */
object GnlPrefs {

    const val MODE_SYSTEM = "system"
    const val MODE_LIGHT = "light"
    const val MODE_DARK = "dark"
    const val MODE_BLACK = "black"
    const val MODE_WHITE = "white"
    val modes = listOf(MODE_SYSTEM, MODE_LIGHT, MODE_DARK, MODE_BLACK, MODE_WHITE)

    const val ACCENT_OCEAN = "ocean"
    const val ACCENT_TEAL = "teal"
    const val ACCENT_LAVENDER = "lavender"
    const val ACCENT_ROSE = "rose"
    const val ACCENT_SUNSET = "sunset"
    val accents = listOf(ACCENT_OCEAN, ACCENT_TEAL, ACCENT_LAVENDER, ACCENT_ROSE, ACCENT_SUNSET)
    const val DEFAULT_ACCENT = ACCENT_LAVENDER

    /** "" = follow the phone, "tr", "en" */
    val languages = listOf("", "tr", "en")

    private const val PREFS = "gnl_prefs"
    private const val K_MODE = "theme_mode"
    private const val K_ACCENT = "accent"
    private const val K_LANG = "language"
    private const val K_REMIND_ON = "remind_on"
    private const val K_REMIND_MIN = "remind_minute_of_day"
    private const val K_ASKED_NOTIF = "asked_notifications"
    private const val K_HINT_DONE = "remind_hint_done"
    private const val K_LOCK_ON = "lock_on"
    private const val K_PIN_HASH = "pin_hash"
    private const val K_PIN_SALT = "pin_salt"
    private const val K_BIO = "lock_biometric"

    /** Reminder time presets the settings screen offers (minute of day). */
    val REMIND_PRESETS = listOf(9 * 60, 13 * 60, 19 * 60, 20 * 60, 21 * 60, 22 * 60)
    const val DEFAULT_REMIND_MINUTE = 21 * 60

    fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun p(ctx: Context) = prefs(ctx)

    fun themeMode(ctx: Context): String =
        p(ctx).getString(K_MODE, MODE_SYSTEM)?.takeIf { it in modes } ?: MODE_SYSTEM

    fun setThemeMode(ctx: Context, v: String) {
        p(ctx).edit().putString(K_MODE, v).apply()
        applyNightMode(ctx)
    }

    fun accent(ctx: Context): String =
        p(ctx).getString(K_ACCENT, DEFAULT_ACCENT)?.takeIf { it in accents } ?: DEFAULT_ACCENT

    fun setAccent(ctx: Context, v: String) = p(ctx).edit().putString(K_ACCENT, v).apply()

    fun language(ctx: Context): String =
        p(ctx).getString(K_LANG, "")?.takeIf { it in languages } ?: ""

    /** Saves and switches the app's language (the open screens are recreated by AppCompat). */
    fun setLanguage(ctx: Context, v: String) {
        p(ctx).edit().putString(K_LANG, v).apply()
        AppCompatDelegate.setApplicationLocales(
            if (v.isBlank()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(v)
        )
    }

    /** Daily "how was your day?" reminder; off until the user turns it on. */
    fun remindOn(ctx: Context): Boolean = p(ctx).getBoolean(K_REMIND_ON, false)
    fun setRemindOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean(K_REMIND_ON, v).apply()

    /** The today screen's one-time "remind me every evening?" card was answered or closed. */
    fun remindHintDone(ctx: Context): Boolean = p(ctx).getBoolean(K_HINT_DONE, false)
    fun setRemindHintDone(ctx: Context) = p(ctx).edit().putBoolean(K_HINT_DONE, true).apply()

    /* ---- App lock (the PIN itself is only kept as a salted hash; see GnlLock) ---- */
    fun lockOn(ctx: Context): Boolean = p(ctx).getBoolean(K_LOCK_ON, false) && pinHash(ctx).isNotEmpty()
    fun setLockOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean(K_LOCK_ON, v).apply()
    fun pinHash(ctx: Context): String = p(ctx).getString(K_PIN_HASH, "") ?: ""
    fun pinSalt(ctx: Context): String = p(ctx).getString(K_PIN_SALT, "") ?: ""
    fun setPin(ctx: Context, hash: String, salt: String) =
        p(ctx).edit().putString(K_PIN_HASH, hash).putString(K_PIN_SALT, salt).apply()
    fun clearPin(ctx: Context) =
        p(ctx).edit().remove(K_PIN_HASH).remove(K_PIN_SALT).putBoolean(K_LOCK_ON, false).putBoolean(K_BIO, false).apply()
    fun biometricOn(ctx: Context): Boolean = p(ctx).getBoolean(K_BIO, false)
    fun setBiometricOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean(K_BIO, v).apply()

    /** Time of day the reminders arrive, as minutes after midnight (default 09:00). */
    fun remindMinute(ctx: Context): Int =
        p(ctx).getInt(K_REMIND_MIN, DEFAULT_REMIND_MINUTE).coerceIn(0, 24 * 60 - 1)

    fun setRemindMinute(ctx: Context, v: Int) =
        p(ctx).edit().putInt(K_REMIND_MIN, v.coerceIn(0, 24 * 60 - 1)).apply()

    /** "09:00" for a minute of day. */
    fun formatMinute(v: Int): String = String.format(Locale.ROOT, "%02d:%02d", v / 60, v % 60)

    fun askedNotifications(ctx: Context): Boolean = p(ctx).getBoolean(K_ASKED_NOTIF, false)
    fun setAskedNotifications(ctx: Context) = p(ctx).edit().putBoolean(K_ASKED_NOTIF, true).apply()

    /** Changes whenever the look changes, so open screens know to recreate themselves. */
    fun stamp(ctx: Context): String = themeMode(ctx) + "/" + accent(ctx)

    /** Light / dark follows the mode: black counts as dark, white as light. */
    fun applyNightMode(ctx: Context) {
        AppCompatDelegate.setDefaultNightMode(
            when (themeMode(ctx)) {
                MODE_LIGHT, MODE_WHITE -> AppCompatDelegate.MODE_NIGHT_NO
                MODE_DARK, MODE_BLACK -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }

    /** Accent color as a plain int, for places without a theme (notifications). */
    fun accentColor(ctx: Context): Int = when (accent(ctx)) {
        ACCENT_TEAL -> 0xFF0D9488.toInt()
        ACCENT_OCEAN -> 0xFF2563EB.toInt()
        ACCENT_ROSE -> 0xFFE11D48.toInt()
        ACCENT_SUNSET -> 0xFFEA580C.toInt()
        else -> 0xFF7C3AED.toInt()
    }

    /** [ctx] with the app's chosen language, for text built outside a screen (notifications). */
    fun localized(ctx: Context): Context {
        val lang = language(ctx)
        if (lang.isBlank()) return ctx
        val config = Configuration(ctx.resources.configuration)
        config.setLocale(Locale.forLanguageTag(lang))
        return ctx.createConfigurationContext(config)
    }
}
