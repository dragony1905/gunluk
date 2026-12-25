package com.dragony.gunluk.ui

import android.Manifest
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.biometric.BiometricManager
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlPrefs
import com.dragony.gunluk.data.GnlStore
import com.dragony.gunluk.lock.GnlLock
import com.dragony.gunluk.lock.LockActivity
import com.dragony.gunluk.remind.GnlNotifier
import com.dragony.gunluk.remind.GnlReminders
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Settings, laid out like iOS Settings: grouped Liquid Glass cards for the look
 * (theme mode + accent), the daily reminder, privacy (app lock, PIN, fingerprint),
 * notifications, language, data (backup / restore / CSV / delete all) and about.
 */
class SettingsActivity : GnlBaseActivity() {

    private var glassDialog: Dialog? = null
    private var timeDialog: Dialog? = null
    private var notificationValue: TextView? = null
    private var remindValue: TextView? = null
    private var remindSwitch: GnlSwitch? = null
    private var remindTimeRow: View? = null
    private var lockSwitch: GnlSwitch? = null
    private var changePinRow: View? = null
    private var bioRow: View? = null
    private var bioSwitch: GnlSwitch? = null
    private val hairlines = HashMap<View, View>()
    private var recreatePending = false

    /** What the notification permission was asked for (PURPOSE_…). */
    private var permissionPurpose = PURPOSE_NONE

    /** The LockActivity mode that is open for a result, or -1. */
    private var pendingLockMode = -1

    /** Android 13+: the notification permission, asked from the reminder switch or the test row. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            onPermissionResult(granted)
        }

    private val lockLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            onLockResult(result.resultCode)
        }

    private val backupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                writeText(uri, { GnlStore.exportJson(this) }, R.string.gnl_set_backup_done, R.string.gnl_set_backup_failed)
            }
        }

    private val csvLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            if (uri != null) {
                writeText(uri, { GnlStore.exportCsv(this) }, R.string.gnl_set_csv_done, R.string.gnl_set_csv_failed)
            }
        }

    private val restoreLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) readBackup(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permissionPurpose = savedInstanceState?.getInt(KEY_PURPOSE, PURPOSE_NONE) ?: PURPOSE_NONE
        pendingLockMode = savedInstanceState?.getInt(KEY_LOCK_MODE, -1) ?: -1
        setContentView(R.layout.gnl_activity_settings)

        val content = findViewById<LinearLayout>(R.id.gnl_set_content)
        val side = gnlDp(20)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.gnl_set_root)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            content.setPadding(bars.left + side, bars.top, bars.right + side, bars.bottom + gnlDp(28))
            insets
        }

        val back = findViewById<ImageView>(R.id.gnl_set_back)
        back.background = GnlGlass.circle(this)
        back.gnlPressSpring()
        back.setOnClickListener { finish() }

        listOf(
            R.id.gnl_set_card_appearance,
            R.id.gnl_set_card_reminders,
            R.id.gnl_set_card_privacy,
            R.id.gnl_set_card_notifications,
            R.id.gnl_set_card_language,
            R.id.gnl_set_card_data,
            R.id.gnl_set_card_about,
        ).forEach { id ->
            findViewById<View>(id).apply {
                background = GnlGlass.card(this@SettingsActivity, CARD_RADIUS)
                clipToOutline = true
            }
        }
        findViewById<View>(R.id.gnl_set_appearance_divider).setBackgroundColor(hairlineColor())

        buildThemeTiles()
        buildSwatches()
        buildReminderRows()
        buildPrivacyRows()
        buildNotificationRows()
        buildLanguage()
        buildDataRows()
        buildAboutRows()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_PURPOSE, permissionPurpose)
        outState.putInt(KEY_LOCK_MODE, pendingLockMode)
    }

    override fun onResume() {
        super.onResume()
        refreshNotificationValue()
        refreshRemindRows()
        refreshPrivacyRows()
    }

    override fun onDestroy() {
        glassDialog?.setOnDismissListener(null)
        glassDialog?.dismiss()
        glassDialog = null
        timeDialog?.setOnDismissListener(null)
        timeDialog?.dismiss()
        timeDialog = null
        super.onDestroy()
    }

    private fun refreshNotificationValue() {
        notificationValue?.setText(if (GnlNotifier.canPost(this)) R.string.gnl_on else R.string.gnl_off)
    }

    /** Remembers that a recreate is on its way (AppCompat may start one for a light/dark switch). */
    override fun recreate() {
        recreatePending = true
        super.recreate()
    }

    /* ---------------- Appearance: theme mode ---------------- */

    private fun themeLabel(mode: String): Int = when (mode) {
        GnlPrefs.MODE_LIGHT -> R.string.gnl_set_theme_light
        GnlPrefs.MODE_DARK -> R.string.gnl_set_theme_dark
        GnlPrefs.MODE_BLACK -> R.string.gnl_set_theme_black
        GnlPrefs.MODE_WHITE -> R.string.gnl_set_theme_white
        else -> R.string.gnl_set_theme_system
    }

    private fun buildThemeTiles() {
        val row = findViewById<LinearLayout>(R.id.gnl_set_theme_tiles)
        row.removeAllViews()
        val current = GnlPrefs.themeMode(this)
        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        val accent2 = gnlColor(R.attr.gnl_accent2, accent)
        val muted = gnlColor(R.attr.gnl_textMuted, Color.GRAY)
        GnlPrefs.modes.forEach { mode ->
            val selected = mode == current
            val tile = layoutInflater.inflate(R.layout.gnl_item_theme_tile, row, false)
            tile.findViewById<View>(R.id.gnl_set_tile_ring).background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = gnlDpf(17f)
                setColor(Color.TRANSPARENT)
                setStroke(gnlDp(2), if (selected) accent else Color.TRANSPARENT)
            }
            tile.findViewById<View>(R.id.gnl_set_tile_preview).background =
                ThemePreviewDrawable(mode, accent, accent2, gnlDpf(14f), gnlDpf(1f))
            val name = getString(themeLabel(mode))
            tile.findViewById<TextView>(R.id.gnl_set_tile_label).apply {
                text = name
                setTextColor(if (selected) accent else muted)
                typeface = gnlFont(if (selected) R.font.inter_semibold else R.font.inter_medium)
            }
            tile.contentDescription = if (selected) getString(R.string.gnl_selected, name) else name
            tile.isSelected = selected
            tile.isClickable = true
            tile.isFocusable = true
            announceAsButton(tile)
            tile.gnlPressSpring(0.93f)
            tile.setOnClickListener { pickTheme(mode) }
            row.addView(tile)
        }
    }

    private fun pickTheme(mode: String) {
        if (mode == GnlPrefs.themeMode(this) || recreatePending) return
        val nightBefore = gnlIsNight()
        val nightAfter = when (mode) {
            GnlPrefs.MODE_LIGHT, GnlPrefs.MODE_WHITE -> false
            GnlPrefs.MODE_DARK, GnlPrefs.MODE_BLACK -> true
            else -> systemIsNight()
        }
        // Also switches AppCompat's light/dark mode. When that flips, AppCompat recreates the
        // open screens by itself (on Android 9+ through our recreate(), which sets the flag).
        GnlPrefs.setThemeMode(this, mode)
        if (recreatePending) return
        if (nightBefore == nightAfter || Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) recreate()
    }

    private fun systemIsNight(): Boolean =
        (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /* ---------------- Appearance: accent ---------------- */

    private class Swatch(val id: String, @StringRes val label: Int, @ColorInt val c1: Int, @ColorInt val c2: Int)

    private val swatches = listOf(
        Swatch(GnlPrefs.ACCENT_OCEAN, R.string.gnl_set_accent_ocean, 0xFF2563EB.toInt(), 0xFF06B6D4.toInt()),
        Swatch(GnlPrefs.ACCENT_TEAL, R.string.gnl_set_accent_teal, 0xFF0D9488.toInt(), 0xFF34D399.toInt()),
        Swatch(GnlPrefs.ACCENT_LAVENDER, R.string.gnl_set_accent_lavender, 0xFF7C3AED.toInt(), 0xFFEC4899.toInt()),
        Swatch(GnlPrefs.ACCENT_ROSE, R.string.gnl_set_accent_rose, 0xFFE11D48.toInt(), 0xFFF472B6.toInt()),
        Swatch(GnlPrefs.ACCENT_SUNSET, R.string.gnl_set_accent_sunset, 0xFFEA580C.toInt(), 0xFFF59E0B.toInt()),
    )

    private fun buildSwatches() {
        val row = findViewById<LinearLayout>(R.id.gnl_set_swatches)
        row.removeAllViews()
        val current = GnlPrefs.accent(this)
        swatches.firstOrNull { it.id == current }?.let {
            findViewById<TextView>(R.id.gnl_set_accent_name).setText(it.label)
        }
        val size = gnlDp(44)
        swatches.forEach { s ->
            val selected = s.id == current
            val cell = FrameLayout(this)
            cell.layoutParams = LinearLayout.LayoutParams(0, gnlDp(52), 1f)

            val dot = FrameLayout(this)
            dot.layoutParams = FrameLayout.LayoutParams(size, size, Gravity.CENTER)
            val fill = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(s.c1, s.c2)).apply {
                shape = GradientDrawable.OVAL
                setStroke(gnlDp(1), 0x33FFFFFF)
            }
            dot.background = if (selected) {
                val ring = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(gnlDp(2), s.c1)
                }
                LayerDrawable(arrayOf<Drawable>(ring, fill)).apply {
                    val i = gnlDp(5)
                    setLayerInset(1, i, i, i, i)
                }
            } else {
                LayerDrawable(arrayOf<Drawable>(fill)).apply {
                    val i = gnlDp(3)
                    setLayerInset(0, i, i, i, i)
                }
            }
            if (selected) {
                val tick = ImageView(this)
                tick.layoutParams = FrameLayout.LayoutParams(gnlDp(18), gnlDp(18), Gravity.CENTER)
                tick.setImageResource(R.drawable.gnl_ic_tick)
                tick.imageTintList = ColorStateList.valueOf(Color.WHITE)
                tick.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                dot.addView(tick)
            }
            val name = getString(s.label)
            dot.contentDescription = if (selected) getString(R.string.gnl_selected, name) else name
            dot.isSelected = selected
            dot.isClickable = true
            dot.isFocusable = true
            announceAsButton(dot)
            dot.gnlPressSpring(0.86f)
            dot.setOnClickListener {
                if (s.id == GnlPrefs.accent(this) || recreatePending) return@setOnClickListener
                GnlPrefs.setAccent(this, s.id)
                recreate()
            }
            cell.addView(dot)
            row.addView(cell)
        }
    }

    /* ---------------- Reminder ---------------- */

    private fun buildReminderRows() {
        val card = findViewById<LinearLayout>(R.id.gnl_set_card_reminders)
        val daily = addSwitchRow(
            card, R.drawable.gnl_ic_moon, R.string.gnl_set_remind_daily, R.string.gnl_set_remind_daily_sub,
            GnlPrefs.remindOn(this),
        ) { on -> onRemindToggled(on) }
        remindSwitch = daily.findViewById(R.id.gnl_set_row_switch)

        val time = addRow(card, R.drawable.gnl_ic_clock, R.string.gnl_set_remind_time, R.string.gnl_set_remind_time_sub)
        remindValue = time.findViewById<TextView>(R.id.gnl_set_row_value).apply {
            text = GnlPrefs.formatMinute(GnlPrefs.remindMinute(this@SettingsActivity))
            visibility = View.VISIBLE
        }
        showChevron(time)
        makeTappable(time) { if (GnlPrefs.remindOn(this)) showTimeDialog() }
        remindTimeRow = time

        val test = addRow(card, R.drawable.gnl_ic_bell, R.string.gnl_set_test, R.string.gnl_set_test_sub)
        showChevron(test)
        makeTappable(test) { onTestTapped() }

        refreshRemindRows()
    }

    /** The switch follows the stored choice; the time row is dimmed while the reminder is off. */
    private fun refreshRemindRows() {
        val on = GnlPrefs.remindOn(this)
        remindSwitch?.setChecked(on, true)
        remindTimeRow?.let { row ->
            row.isEnabled = on
            row.animate().alpha(if (on) 1f else 0.45f).setDuration(200L).start()
        }
        remindValue?.text = GnlPrefs.formatMinute(GnlPrefs.remindMinute(this))
    }

    private fun onRemindToggled(on: Boolean) {
        if (!on) {
            GnlPrefs.setRemindOn(this, false)
            GnlReminders.schedule(this)
            refreshRemindRows()
            return
        }
        if (GnlNotifier.canPost(this)) {
            enableReminder()
        } else {
            askNotifications(PURPOSE_REMIND)
        }
    }

    private fun enableReminder() {
        GnlPrefs.setRemindOn(this, true)
        GnlNotifier.createChannels(this)
        GnlReminders.schedule(this)
        refreshRemindRows()
        Toast.makeText(
            this,
            getString(R.string.gnl_set_remind_on_done, GnlPrefs.formatMinute(GnlPrefs.remindMinute(this))),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun onTestTapped() {
        if (GnlNotifier.canPost(this)) {
            sendTestNotification()
        } else {
            askNotifications(PURPOSE_TEST)
        }
    }

    /**
     * Android 13+: asks for the notification permission. When Android won't ask any more (denied
     * for good) or notifications are switched off for the app, offers the system settings instead.
     */
    private fun askNotifications(purpose: Int) {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (!needsPermission) {
            notificationsBlocked(purpose)
            return
        }
        val askedBefore = GnlPrefs.askedNotifications(this)
        if (askedBefore && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            notificationsBlocked(purpose)
            return
        }
        GnlPrefs.setAskedNotifications(this)
        permissionPurpose = purpose
        try {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (e: Exception) {
            permissionPurpose = PURPOSE_NONE
            notificationsBlocked(purpose)
        }
    }

    private fun onPermissionResult(granted: Boolean) {
        refreshNotificationValue()
        val purpose = permissionPurpose
        permissionPurpose = PURPOSE_NONE
        if (purpose == PURPOSE_NONE) {
            refreshRemindRows()
            return
        }
        if (granted && GnlNotifier.canPost(this)) {
            if (purpose == PURPOSE_REMIND) enableReminder() else sendTestNotification()
        } else {
            notificationsBlocked(purpose)
        }
    }

    /** The reminder switch goes back off and a glass sheet offers the notification settings. */
    private fun notificationsBlocked(purpose: Int) {
        if (purpose == PURPOSE_REMIND) {
            GnlPrefs.setRemindOn(this, false)
            GnlReminders.schedule(this)
            refreshRemindRows()
        }
        showGlassDialog(
            icon = R.drawable.gnl_ic_bell,
            color = gnlColor(R.attr.gnl_accent, Color.BLUE),
            title = getString(R.string.gnl_set_notif_off_title),
            message = getString(R.string.gnl_set_notif_off_message),
            confirmText = getString(R.string.gnl_set_open_settings),
            destructive = false,
        ) { openNotificationSettings() }
    }

    private fun sendTestNotification() {
        GnlNotifier.createChannels(this)
        if (GnlNotifier.showTest(this)) {
            Toast.makeText(this, R.string.gnl_set_test_sent, Toast.LENGTH_SHORT).show()
        } else {
            notificationsBlocked(PURPOSE_TEST)
        }
    }

    /** Glass sheet with preset pills and two boxes (hour, minute) to type any time. */
    private fun showTimeDialog() {
        if (timeDialog?.isShowing == true) return
        val root = layoutInflater.inflate(R.layout.gnl_set_dialog_time, FrameLayout(this), false)
        val card = root.findViewById<View>(R.id.gnl_set_time_card)
        val radius = 28f
        val solid = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = gnlDpf(radius)
            setColor(gnlColor(android.R.attr.colorBackground, Color.WHITE))
        }
        card.background = LayerDrawable(arrayOf(solid, GnlGlass.card(this, radius)))
        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        root.findViewById<View>(R.id.gnl_set_time_icon_tile).background = GnlGlass.iconTile(this, accent, 26f)
        root.findViewById<ImageView>(R.id.gnl_set_time_icon).imageTintList = ColorStateList.valueOf(accent)

        val hourBox = root.findViewById<EditText>(R.id.gnl_set_time_hour)
        val minuteBox = root.findViewById<EditText>(R.id.gnl_set_time_minute)
        listOf(hourBox, minuteBox).forEach { box ->
            box.background = GnlGlass.pill(this)
            box.typeface = gnlFont(R.font.inter_semibold)
        }
        val current = GnlPrefs.remindMinute(this)
        hourBox.setText(String.format(java.util.Locale.ROOT, "%02d", current / 60))
        minuteBox.setText(String.format(java.util.Locale.ROOT, "%02d", current % 60))

        // Preset pills: two rows of three.
        val presetsBox = root.findViewById<LinearLayout>(R.id.gnl_set_time_presets)
        val primary = gnlColor(R.attr.gnl_textPrimary, Color.BLACK)
        val pills = ArrayList<Pair<Int, TextView>>()
        fun typedMinute(): Int? {
            val h = hourBox.text?.toString()?.trim().orEmpty().toIntOrNull() ?: return null
            val mText = minuteBox.text?.toString()?.trim().orEmpty()
            val m = if (mText.isEmpty()) 0 else (mText.toIntOrNull() ?: return null)
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }
        fun highlight() {
            val typed = typedMinute()
            pills.forEach { (minute, pill) ->
                val on = minute == typed
                pill.background = if (on) GnlGlass.accentPill(this) else GnlGlass.pill(this)
                pill.setTextColor(if (on) Color.WHITE else primary)
                pill.isSelected = on
                val label = GnlPrefs.formatMinute(minute)
                pill.contentDescription = if (on) getString(R.string.gnl_selected, label) else label
            }
        }
        GnlPrefs.REMIND_PRESETS.chunked(3).forEachIndexed { rowIndex, chunk ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { if (rowIndex > 0) topMargin = gnlDp(8) }
            chunk.forEachIndexed { i, minute ->
                val pill = TextView(this)
                pill.layoutParams = LinearLayout.LayoutParams(0, gnlDp(42), 1f).apply {
                    if (i > 0) marginStart = gnlDp(8)
                }
                pill.gravity = Gravity.CENTER
                pill.includeFontPadding = false
                pill.maxLines = 1
                pill.textSize = 15f
                pill.typeface = gnlFont(R.font.inter_semibold)
                pill.text = GnlPrefs.formatMinute(minute)
                pill.isClickable = true
                pill.isFocusable = true
                announceAsButton(pill)
                pill.gnlPressSpring(0.93f)
                pill.setOnClickListener {
                    hourBox.setText(String.format(java.util.Locale.ROOT, "%02d", minute / 60))
                    minuteBox.setText(String.format(java.util.Locale.ROOT, "%02d", minute % 60))
                    highlight()
                }
                pills += minute to pill
                row.addView(pill)
            }
            presetsBox.addView(row)
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = highlight()
        }
        hourBox.addTextChangedListener(watcher)
        minuteBox.addTextChangedListener(watcher)
        highlight()

        val cancel = root.findViewById<TextView>(R.id.gnl_set_time_cancel)
        cancel.background = GnlGlass.pill(this)
        val save = root.findViewById<TextView>(R.id.gnl_set_time_save)
        save.background = GnlGlass.accentPill(this)
        listOf(cancel, save).forEach {
            announceAsButton(it)
            it.gnlPressSpring(0.95f)
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.setCanceledOnTouchOutside(true)
        cancel.setOnClickListener { dialog.dismiss() }
        save.setOnClickListener {
            val minute = typedMinute()
            if (minute == null) {
                Toast.makeText(this, R.string.gnl_set_time_invalid, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            GnlPrefs.setRemindMinute(this, minute)
            remindValue?.text = GnlPrefs.formatMinute(GnlPrefs.remindMinute(this))
            GnlReminders.schedule(this)
            dialog.dismiss()
        }
        dialog.setOnDismissListener { timeDialog = null }
        timeDialog = dialog
        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(if (gnlIsNight()) 0.55f else 0.32f)
            // Let the boxes take focus and bring up the keyboard when tapped.
            w.clearFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            )
            w.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
        }
        card.alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(320L)
            .setInterpolator(OvershootInterpolator(1.3f))
            .start()
    }

    /* ---------------- Privacy (app lock) ---------------- */

    private fun biometricAvailable(): Boolean =
        try {
            BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } catch (e: Exception) {
            false
        }

    private fun buildPrivacyRows() {
        val card = findViewById<LinearLayout>(R.id.gnl_set_card_privacy)
        val lock = addSwitchRow(
            card, R.drawable.gnl_ic_lock, R.string.gnl_set_lock, R.string.gnl_set_lock_sub,
            GnlLock.isEnabled(this),
        ) { on -> onLockToggled(on) }
        lockSwitch = lock.findViewById(R.id.gnl_set_row_switch)

        val change = addRow(card, R.drawable.gnl_ic_shield, R.string.gnl_set_change_pin)
        showChevron(change)
        makeTappable(change) { launchLock(LockActivity.MODE_CHANGE) }
        changePinRow = change

        val bio = addSwitchRow(
            card, R.drawable.gnl_ic_fingerprint, R.string.gnl_set_biometric, R.string.gnl_set_biometric_sub,
            GnlPrefs.biometricOn(this),
        ) { on -> GnlPrefs.setBiometricOn(this, on) }
        bioSwitch = bio.findViewById(R.id.gnl_set_row_switch)
        bioRow = bio

        refreshPrivacyRows()
    }

    /** "Change PIN" and the fingerprint switch only show while the lock is on. */
    private fun refreshPrivacyRows() {
        val on = GnlLock.isEnabled(this)
        lockSwitch?.setChecked(on, true)
        setRowShown(changePinRow, on)
        setRowShown(bioRow, on && biometricAvailable())
        bioSwitch?.setChecked(GnlPrefs.biometricOn(this), false)
    }

    private fun setRowShown(row: View?, shown: Boolean) {
        if (row == null) return
        val v = if (shown) View.VISIBLE else View.GONE
        row.visibility = v
        hairlines[row]?.visibility = v
    }

    private fun onLockToggled(on: Boolean) {
        if (pendingLockMode >= 0) {
            lockSwitch?.setChecked(GnlLock.isEnabled(this), true)
            return
        }
        if (on == GnlLock.isEnabled(this)) return
        launchLock(if (on) LockActivity.MODE_SET else LockActivity.MODE_VERIFY)
    }

    private fun launchLock(mode: Int) {
        if (pendingLockMode >= 0) return
        pendingLockMode = mode
        try {
            lockLauncher.launch(LockActivity.intent(this, mode))
        } catch (e: ActivityNotFoundException) {
            pendingLockMode = -1
            refreshPrivacyRows()
        }
    }

    private fun onLockResult(resultCode: Int) {
        val mode = pendingLockMode
        pendingLockMode = -1
        val ok = resultCode == RESULT_OK
        when (mode) {
            LockActivity.MODE_SET -> if (ok && GnlLock.isEnabled(this)) {
                Toast.makeText(this, R.string.gnl_set_lock_on_done, Toast.LENGTH_SHORT).show()
            }
            LockActivity.MODE_VERIFY -> if (ok) {
                GnlLock.disable(this)
                Toast.makeText(this, R.string.gnl_set_lock_off_done, Toast.LENGTH_SHORT).show()
            }
            LockActivity.MODE_CHANGE -> if (ok) {
                Toast.makeText(this, R.string.gnl_set_pin_changed, Toast.LENGTH_SHORT).show()
            }
        }
        refreshPrivacyRows()
        applySecureFlag()
    }

    /* ---------------- Notifications ---------------- */

    private fun buildNotificationRows() {
        val card = findViewById<LinearLayout>(R.id.gnl_set_card_notifications)
        val row = addRow(
            card, R.drawable.gnl_ic_bell, R.string.gnl_set_notifications, R.string.gnl_set_notifications_sub,
        )
        notificationValue = row.findViewById<TextView>(R.id.gnl_set_row_value).apply {
            visibility = View.VISIBLE
        }
        showChevron(row)
        makeTappable(row) { openNotificationSettings() }
    }

    private fun openNotificationSettings() {
        openFirst(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            Intent(Settings.ACTION_SETTINGS),
        )
    }

    /* ---------------- Language ---------------- */

    private fun buildLanguage() {
        val seg = findViewById<GnlSegmentedControl>(R.id.gnl_set_language)
        val langs = GnlPrefs.languages
        seg.setSegments(
            listOf(
                getString(R.string.gnl_set_lang_system),
                getString(R.string.gnl_set_lang_tr),
                getString(R.string.gnl_set_lang_en),
            )
        )
        seg.setSelectedIndex(langs.indexOf(GnlPrefs.language(this)).coerceAtLeast(0))
        seg.setOnSegmentSelectedListener { i ->
            val lang = langs.getOrElse(i) { "" }
            if (lang == GnlPrefs.language(this)) return@setOnSegmentSelectedListener
            // Let the thumb finish its slide before the screens are recreated.
            seg.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    GnlPrefs.setLanguage(this, lang)
                    // The channel name follows the new language right away.
                    GnlNotifier.createChannels(localized(lang))
                }
            }, 260L)
        }
    }

    /** The application context with [lang] ("" = the phone's languages). */
    private fun localized(lang: String): Context {
        val locales = if (lang.isBlank()) Resources.getSystem().configuration.locales
        else LocaleList.forLanguageTags(lang)
        val config = Configuration(applicationContext.resources.configuration)
        config.setLocales(locales)
        return applicationContext.createConfigurationContext(config)
    }

    /* ---------------- Data ---------------- */

    private fun buildDataRows() {
        val card = findViewById<LinearLayout>(R.id.gnl_set_card_data)

        val backup = addRow(card, R.drawable.gnl_ic_upload, R.string.gnl_set_backup, R.string.gnl_set_backup_sub)
        showChevron(backup)
        makeTappable(backup) { launchPicker(backupLauncher, "gunluk-yedek-${LocalDate.now()}.json") }

        val restore = addRow(card, R.drawable.gnl_ic_download, R.string.gnl_set_restore, R.string.gnl_set_restore_sub)
        showChevron(restore)
        makeTappable(restore) {
            launchPicker(restoreLauncher, arrayOf("application/json", "text/*", "application/octet-stream"))
        }

        val csv = addRow(card, R.drawable.gnl_ic_file, R.string.gnl_set_csv, R.string.gnl_set_csv_sub)
        showChevron(csv)
        makeTappable(csv) { launchPicker(csvLauncher, "gunluk-${LocalDate.now()}.csv") }

        val row = addRow(card, R.drawable.gnl_ic_trash, R.string.gnl_set_reset, 0, RED)
        row.findViewById<TextView>(R.id.gnl_set_row_title).setTextColor(RED)
        makeTappable(row) { confirmReset() }
    }

    /** Opens a system file picker; returning from it does not ask for the PIN again. */
    private fun <I> launchPicker(launcher: ActivityResultLauncher<I>, input: I) {
        try {
            launcher.launch(input)
            GnlLock.suspendOnce()
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.gnl_set_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun writeText(uri: Uri, text: () -> String, @StringRes done: Int, @StringRes failed: Int) {
        val ok = try {
            val bytes = text().toByteArray(Charsets.UTF_8)
            val out = try {
                contentResolver.openOutputStream(uri, "wt")
            } catch (e: Exception) {
                null
            } ?: contentResolver.openOutputStream(uri)
            if (out == null) {
                false
            } else {
                out.use { it.write(bytes) }
                true
            }
        } catch (e: Exception) {
            false
        }
        Toast.makeText(this, if (ok) done else failed, Toast.LENGTH_SHORT).show()
    }

    private fun readBackup(uri: Uri) {
        val text = try {
            contentResolver.openInputStream(uri)?.use { it.bufferedReader(Charsets.UTF_8).readText() }
        } catch (e: Exception) {
            null
        }
        if (text == null) {
            Toast.makeText(this, R.string.gnl_set_restore_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val n = GnlStore.importJson(this, text)
        if (n < 0) {
            Toast.makeText(this, R.string.gnl_set_restore_invalid, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, getString(R.string.gnl_set_restore_done, n), Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmReset() {
        showGlassDialog(
            icon = R.drawable.gnl_ic_trash,
            color = RED,
            title = getString(R.string.gnl_set_reset_title),
            message = getString(R.string.gnl_set_reset_message),
            confirmText = getString(R.string.gnl_set_delete),
            destructive = true,
        ) {
            GnlStore.clearAll(this)
            Toast.makeText(this, R.string.gnl_set_reset_done, Toast.LENGTH_SHORT).show()
        }
    }

    /** A glass confirmation sheet: icon tile, title, message, Cancel and a confirm pill. */
    private fun showGlassDialog(
        @DrawableRes icon: Int,
        @ColorInt color: Int,
        title: String,
        message: String,
        confirmText: String,
        destructive: Boolean,
        onConfirm: () -> Unit,
    ) {
        if (glassDialog?.isShowing == true) return
        val root = layoutInflater.inflate(R.layout.gnl_dialog_confirm, FrameLayout(this), false)
        val card = root.findViewById<View>(R.id.gnl_set_dialog_card)
        val radius = 28f
        val solid = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = gnlDpf(radius)
            setColor(gnlColor(android.R.attr.colorBackground, Color.WHITE))
        }
        card.background = LayerDrawable(arrayOf(solid, GnlGlass.card(this, radius)))
        root.findViewById<View>(R.id.gnl_set_dialog_icon).background = GnlGlass.iconTile(this, color, 26f)
        root.findViewById<ImageView>(R.id.gnl_set_dialog_glyph).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(color)
        }
        root.findViewById<TextView>(R.id.gnl_set_dialog_title).text = title
        root.findViewById<TextView>(R.id.gnl_set_dialog_message).text = message

        val cancel = root.findViewById<TextView>(R.id.gnl_set_dialog_cancel)
        cancel.background = GnlGlass.pill(this)
        val confirm = root.findViewById<TextView>(R.id.gnl_set_dialog_delete)
        confirm.text = confirmText
        confirm.background = if (destructive) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = gnlDpf(999f)
                setColor(RED)
            }
        } else {
            GnlGlass.accentPill(this)
        }
        listOf(cancel, confirm).forEach {
            announceAsButton(it)
            it.gnlPressSpring(0.95f)
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.setCanceledOnTouchOutside(true)
        cancel.setOnClickListener { dialog.dismiss() }
        confirm.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }
        dialog.setOnDismissListener { glassDialog = null }
        glassDialog = dialog
        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(if (gnlIsNight()) 0.55f else 0.32f)
        }
        card.alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(320L)
            .setInterpolator(OvershootInterpolator(1.3f))
            .start()
    }

    /* ---------------- About ---------------- */

    private fun buildAboutRows() {
        val card = findViewById<LinearLayout>(R.id.gnl_set_card_about)
        val version = addRow(card, R.drawable.gnl_ic_info, R.string.gnl_set_version)
        version.findViewById<TextView>(R.id.gnl_set_row_value).apply {
            text = appVersion()
            visibility = View.VISIBLE
        }
        val source = addRow(card, R.drawable.gnl_ic_code, R.string.gnl_set_source, R.string.gnl_set_source_sub)
        showChevron(source)
        makeTappable(source) {
            openFirst(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)))
        }
    }

    @Suppress("DEPRECATION")
    private fun appVersion(): String =
        try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }

    /* ---------------- Rows ---------------- */

    private fun hairlineColor(): Int = gnlAlpha(gnlColor(R.attr.gnl_textPrimary, Color.BLACK), 0.10f)

    /** Adds a row (with a hairline above it when it isn't the first) and returns it. */
    private fun addRow(
        card: LinearLayout,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        @StringRes subtitle: Int = 0,
        @ColorInt tint: Int = gnlColor(R.attr.gnl_accent, Color.BLUE),
    ): View {
        var line: View? = null
        if (card.childCount > 0) {
            line = View(this)
            val h = (resources.displayMetrics.density * 0.6f).roundToInt().coerceAtLeast(1)
            line.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply {
                marginStart = gnlDp(58)
            }
            line.setBackgroundColor(hairlineColor())
            line.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            card.addView(line)
        }
        val row = layoutInflater.inflate(R.layout.gnl_item_setting_row, card, false)
        // iOS Settings look: a solid colored tile with a white glyph, readable in every theme
        row.findViewById<View>(R.id.gnl_set_row_tile).background =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = gnlDpf(9f)
                setColor(tint)
            }
        row.findViewById<ImageView>(R.id.gnl_set_row_icon).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
        }
        row.findViewById<TextView>(R.id.gnl_set_row_title).setText(title)
        if (subtitle != 0) {
            row.findViewById<TextView>(R.id.gnl_set_row_subtitle).apply {
                setText(subtitle)
                visibility = View.VISIBLE
            }
        }
        card.addView(row)
        if (line != null) hairlines[row] = line
        return row
    }

    private fun showChevron(row: View) {
        row.findViewById<View>(R.id.gnl_set_row_chevron).visibility = View.VISIBLE
    }

    private fun pressedBackground(): Drawable = StateListDrawable().apply {
        setEnterFadeDuration(60)
        setExitFadeDuration(240)
        addState(
            intArrayOf(android.R.attr.state_pressed),
            ColorDrawable(gnlColor(R.attr.gnl_glassPressed, 0x14000000)),
        )
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }

    /** Whole-row action: pressed highlight, a soft spring and TalkBack reads it as a button. */
    private fun makeTappable(row: View, onTap: () -> Unit) {
        row.background = pressedBackground()
        row.isClickable = true
        row.isFocusable = true
        announceAsButton(row)
        row.gnlPressSpring(0.98f)
        row.setOnClickListener { onTap() }
    }

    /** A row with a trailing [GnlSwitch]; tapping anywhere on the row flips it. */
    private fun addSwitchRow(
        card: LinearLayout,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        @StringRes subtitle: Int,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): View {
        val row = addRow(card, icon, title, subtitle)
        val sw = row.findViewById<GnlSwitch>(R.id.gnl_set_row_switch)
        sw.visibility = View.VISIBLE
        sw.setChecked(checked, false)
        sw.contentDescription = getString(title)
        sw.onCheckedChange = onChange
        row.background = pressedBackground()
        row.gnlPressSpring(0.98f)
        row.setOnClickListener { sw.performClick() }
        // TalkBack goes to the texts and the switch itself, not the row.
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        return row
    }

    private fun announceAsButton(v: View) {
        ViewCompat.setAccessibilityDelegate(v, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        })
    }

    /** Starts the first intent some app can handle. */
    private fun openFirst(vararg intents: Intent) {
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                // try the next one
            } catch (e: SecurityException) {
                // try the next one
            }
        }
        Toast.makeText(this, R.string.gnl_set_open_failed, Toast.LENGTH_SHORT).show()
    }

    /* ---------------- Theme preview tile ---------------- */

    /** A mini phone screen for one theme mode: background, a title line, a card and an accent bar. */
    private class ThemePreviewDrawable(
        private val mode: String,
        @ColorInt private val accent: Int,
        @ColorInt private val accent2: Int,
        private val radius: Float,
        private val unit: Float,
    ) : Drawable() {

        private class Look(val top: Int, val bottom: Int, val card: Int, val line: Int, val border: Int)

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val clip = Path()
        private val half = Path()

        private val light = Look(0xFFF5F7FC.toInt(), 0xFFE2E7F2.toInt(), 0xE6FFFFFF.toInt(), 0x330B0C12, 0x1F000000)
        private val dark = Look(0xFF1A1D29.toInt(), 0xFF05060A.toInt(), 0x2EFFFFFF, 0x59FFFFFF, 0x2EFFFFFF)

        private fun look(): Look = when (mode) {
            GnlPrefs.MODE_LIGHT -> light
            GnlPrefs.MODE_DARK -> dark
            GnlPrefs.MODE_BLACK -> Look(0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF1C1C1E.toInt(), 0x59FFFFFF, 0x38FFFFFF)
            GnlPrefs.MODE_WHITE -> Look(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFF2F2F7.toInt(), 0x26000000, 0x24000000)
            else -> Look(0, 0, 0x99FFFFFF.toInt(), 0x66808080, 0x24000000)
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val l = b.left.toFloat()
            val t = b.top.toFloat()
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            val lk = look()

            val save = canvas.save()
            rect.set(l, t, l + w, t + h)
            clip.reset()
            clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
            canvas.clipPath(clip)

            paint.style = Paint.Style.FILL
            if (mode == GnlPrefs.MODE_SYSTEM) {
                // Light in the upper-left half, dark in the lower-right half.
                paint.shader = LinearGradient(l, t, l, t + h, light.top, light.bottom, Shader.TileMode.CLAMP)
                canvas.drawRect(rect, paint)
                paint.shader = LinearGradient(l, t, l, t + h, dark.top, dark.bottom, Shader.TileMode.CLAMP)
                half.reset()
                half.moveTo(l + w, t)
                half.lineTo(l + w, t + h)
                half.lineTo(l, t + h)
                half.close()
                canvas.drawPath(half, paint)
            } else {
                paint.shader = LinearGradient(l, t, l, t + h, lk.top, lk.bottom, Shader.TileMode.CLAMP)
                canvas.drawRect(rect, paint)
            }
            paint.shader = null

            val pad = 7f * unit
            // Title line
            paint.color = lk.line
            rect.set(l + pad, t + 11f * unit, l + pad + w * 0.42f, t + 15f * unit)
            canvas.drawRoundRect(rect, 2f * unit, 2f * unit, paint)
            // Card
            paint.color = lk.card
            rect.set(l + pad - unit, t + h * 0.32f, l + w - pad + unit, t + h * 0.62f)
            canvas.drawRoundRect(rect, 6f * unit, 6f * unit, paint)
            // Accent button
            paint.shader = LinearGradient(l + pad, t, l + w - pad, t, accent, accent2, Shader.TileMode.CLAMP)
            rect.set(l + pad, t + h - pad - 10f * unit, l + w - pad, t + h - pad)
            canvas.drawRoundRect(rect, 5f * unit, 5f * unit, paint)
            paint.shader = null
            canvas.restoreToCount(save)

            // Hairline border so every preview stands out on any background
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = unit
            paint.color = lk.border
            val i = unit / 2f
            rect.set(l + i, t + i, l + w - i, t + h - i)
            canvas.drawRoundRect(rect, radius - i, radius - i, paint)
            paint.style = Paint.Style.FILL
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private companion object {
        const val CARD_RADIUS = 22f
        const val RED = 0xFFFF3B30.toInt()
        const val SOURCE_URL = "https://github.com/dragony1905/gunluk"
        const val PURPOSE_NONE = 0
        const val PURPOSE_REMIND = 1
        const val PURPOSE_TEST = 2
        const val KEY_PURPOSE = "gnl_set_purpose"
        const val KEY_LOCK_MODE = "gnl_set_lock_mode"
    }
}
