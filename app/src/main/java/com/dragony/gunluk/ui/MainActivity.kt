package com.dragony.gunluk.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import androidx.core.widget.TextViewCompat
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlEntry
import com.dragony.gunluk.data.GnlMood
import com.dragony.gunluk.data.GnlPrefs
import com.dragony.gunluk.data.GnlStats
import com.dragony.gunluk.data.GnlStore
import com.dragony.gunluk.data.GnlTags
import com.dragony.gunluk.remind.GnlNotifier
import com.dragony.gunluk.remind.GnlReminders
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.TextStyle
import kotlin.math.abs

/**
 * The launcher screen: three pages (Today, Calendar, Insights) behind a floating glass tab bar
 * with a round + button. Everything is redrawn in onResume and whenever the store changes.
 */
class MainActivity : GnlBaseActivity() {

    /** One small stat tile (layout gnl_main_tile). */
    private class Tile(val root: View) {
        val icon: ImageView = root.findViewById(R.id.gnl_main_tile_icon)
        val value: TextView = root.findViewById(R.id.gnl_main_tile_value)
        val label: TextView = root.findViewById(R.id.gnl_main_tile_label)
    }

    /* ---------------- Shell ---------------- */
    private lateinit var root: View
    private lateinit var pages: List<View>
    private lateinit var pageContents: List<LinearLayout>
    private lateinit var tabRow: LinearLayout
    private lateinit var tabs: List<View>
    private lateinit var tabIcons: List<ImageView>
    private lateinit var tabLabels: List<TextView>
    private lateinit var tabHighlight: View
    private lateinit var bar: View
    private lateinit var addButton: ImageView
    private lateinit var undoBar: View

    /* ---------------- Today ---------------- */
    private lateinit var greeting: TextView
    private lateinit var todayTitle: TextView
    private lateinit var picker: GnlMoodPicker
    private lateinit var tileStreak: Tile
    private lateinit var tileWeek: Tile
    private lateinit var tileAvg: Tile
    private lateinit var hint: View
    private lateinit var hintText: TextView
    private lateinit var recentTitle: TextView
    private lateinit var todayList: LinearLayout
    private lateinit var noRecent: TextView
    private lateinit var todayEmpty: View

    /* ---------------- Calendar ---------------- */
    private lateinit var calMonthLabel: TextView
    private lateinit var calPrev: ImageView
    private lateinit var calNext: ImageView
    private lateinit var calendar: GnlCalendarView
    private lateinit var calSumFace: ImageView
    private lateinit var calSummary: TextView
    private lateinit var calDayTitle: TextView
    private lateinit var calList: LinearLayout
    private lateinit var calDayEmpty: TextView
    private lateinit var calAdd: TextView

    /* ---------------- Insights ---------------- */
    private lateinit var range: GnlSegmentedControl
    private lateinit var statsBody: View
    private lateinit var statsEmpty: View
    private lateinit var statAvg: Tile
    private lateinit var statEntries: Tile
    private lateinit var statDays: Tile
    private lateinit var statStreak: Tile
    private lateinit var chart: GnlMoodChart
    private lateinit var moodBars: GnlMoodBars
    private lateinit var tagsBox: LinearLayout
    private lateinit var tagsNone: TextView
    private lateinit var weekdayBars: GnlWeekdayBars
    private lateinit var bestDay: TextView

    /* ---------------- State ---------------- */
    private var page = PAGE_TODAY
    private var calMonth: YearMonth = YearMonth.now()
    private var selectedDate: LocalDate = LocalDate.now()
    private var rangeIndex = 0
    private var pendingUndo: GnlEntry? = null
    private var isResumedNow = false

    private val handler = Handler(Looper.getMainLooper())
    private val hideUndoRunnable = Runnable { hideUndo(true) }

    private val storeListener = GnlStore.Listener {
        runOnUiThread {
            if (isResumedNow && !isFinishing && !isDestroyed) renderAll(false)
        }
    }

    private val backToToday = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            selectPage(PAGE_TODAY, true)
        }
    }

    /** Android 13+: asked from the "remind me every evening?" card. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                turnOnReminder()
            } else {
                Toast.makeText(this, R.string.gnl_main_hint_denied, Toast.LENGTH_LONG).show()
            }
            GnlPrefs.setRemindHintDone(this)
            hideHint(true)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.gnl_activity_main)

        if (savedInstanceState != null) {
            page = savedInstanceState.getInt(K_PAGE, PAGE_TODAY).coerceIn(0, 2)
            rangeIndex = savedInstanceState.getInt(K_RANGE, 0).coerceIn(0, RANGE_DAYS.size - 1)
            savedInstanceState.getString(K_MONTH)?.let { s ->
                try { calMonth = YearMonth.parse(s) } catch (e: Exception) { /* keep now */ }
            }
            savedInstanceState.getString(K_SELECTED)?.let { s ->
                try { selectedDate = LocalDate.parse(s) } catch (e: Exception) { /* keep today */ }
            }
        }

        bindShell()
        bindToday()
        bindCalendar()
        bindStats()
        applyInsets()

        onBackPressedDispatcher.addCallback(this, backToToday)
        GnlStore.addListener(storeListener)

        selectPage(page, false)
        renderAll(false)
    }

    override fun onResume() {
        super.onResume()
        isResumedNow = true
        picker.setSelectedMood(0, false)
        renderAll(false)
    }

    override fun onPause() {
        isResumedNow = false
        super.onPause()
    }

    override fun onDestroy() {
        GnlStore.removeListener(storeListener)
        handler.removeCallbacks(hideUndoRunnable)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(K_PAGE, page)
        outState.putInt(K_RANGE, rangeIndex)
        outState.putString(K_MONTH, calMonth.toString())
        outState.putString(K_SELECTED, selectedDate.toString())
    }

    /* ================================================================ */
    /*                              Shell                               */
    /* ================================================================ */

    private fun bindShell() {
        root = findViewById(R.id.gnl_main_root)
        pages = listOf(
            findViewById<View>(R.id.gnl_main_page_today),
            findViewById<View>(R.id.gnl_main_page_calendar),
            findViewById<View>(R.id.gnl_main_page_stats),
        )
        pageContents = listOf(
            findViewById<LinearLayout>(R.id.gnl_main_today_content),
            findViewById<LinearLayout>(R.id.gnl_main_cal_content),
            findViewById<LinearLayout>(R.id.gnl_main_stats_content),
        )
        tabRow = findViewById(R.id.gnl_main_tab_row)
        tabs = listOf(
            findViewById<View>(R.id.gnl_main_tab_today),
            findViewById<View>(R.id.gnl_main_tab_calendar),
            findViewById<View>(R.id.gnl_main_tab_stats),
        )
        tabIcons = listOf(
            findViewById<ImageView>(R.id.gnl_main_tab_today_icon),
            findViewById<ImageView>(R.id.gnl_main_tab_calendar_icon),
            findViewById<ImageView>(R.id.gnl_main_tab_stats_icon),
        )
        tabLabels = listOf(
            findViewById<TextView>(R.id.gnl_main_tab_today_label),
            findViewById<TextView>(R.id.gnl_main_tab_calendar_label),
            findViewById<TextView>(R.id.gnl_main_tab_stats_label),
        )
        tabHighlight = findViewById(R.id.gnl_main_tab_highlight)
        bar = findViewById(R.id.gnl_main_bar)
        addButton = findViewById(R.id.gnl_main_add)
        undoBar = findViewById(R.id.gnl_main_undo)

        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)

        // Tab pill: a soft solid underlay so the content scrolling below stays readable.
        findViewById<FrameLayout>(R.id.gnl_main_tabs).background = barBackground()
        tabHighlight.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = gnlDpf(999f)
            setColor(gnlAlpha(accent, 0.16f))
        }
        tabs.forEachIndexed { i, tab ->
            tab.gnlPressSpring(0.9f)
            tab.setOnClickListener {
                if (page == i) {
                    (pages[i] as? NestedScrollView)?.smoothScrollTo(0, 0)
                } else {
                    selectPage(i, true)
                }
            }
        }
        tabRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val w = tabs[page].width
            if (w > 0 && tabHighlight.layoutParams.width != w) tabRow.post { placeHighlight(false) }
        }

        addButton.background = GnlGlass.accentPill(this)
        addButton.gnlPressSpring(0.88f)
        addButton.setOnClickListener { startActivity(EditActivity.intent(this)) }

        undoBar.background = barBackground()
        findViewById<TextView>(R.id.gnl_main_undo_action).apply {
            background = GnlGlass.accentPill(this@MainActivity)
            gnlPressSpring(0.93f)
            setOnClickListener { undoDelete() }
        }

        listOf(R.id.gnl_main_today_settings, R.id.gnl_main_cal_settings, R.id.gnl_main_stats_settings).forEach { id ->
            findViewById<ImageView>(id).apply {
                background = GnlGlass.circle(this@MainActivity)
                gnlPressSpring(0.9f)
                setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
            }
        }
    }

    /** Solid page color under a glass pill, for things that float over scrolling content. */
    private fun barBackground(): Drawable {
        val under = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = gnlDpf(999f)
            setColor(gnlAlpha(gnlColor(android.R.attr.colorBackground, Color.WHITE), 0.92f))
        }
        return LayerDrawable(arrayOf(under, GnlGlass.pill(this)))
    }

    private fun applyInsets() {
        val side = gnlDp(20)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            pageContents.forEach {
                it.setPadding(bars.left + side, bars.top, bars.right + side, bars.bottom + gnlDp(118))
            }
            bar.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = bars.bottom + gnlDp(14)
                marginStart = bars.left + side
                marginEnd = bars.right + side
            }
            undoBar.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = bars.bottom + gnlDp(14 + 64 + 12)
                marginStart = bars.left + side
                marginEnd = bars.right + side
            }
            insets
        }
    }

    private fun selectPage(index: Int, animate: Boolean) {
        val old = page
        page = index.coerceIn(0, pages.size - 1)
        backToToday.isEnabled = page != PAGE_TODAY
        pages.forEachIndexed { i, p ->
            p.animate().cancel()
            if (i == page) {
                if (p.visibility != View.VISIBLE) {
                    p.visibility = View.VISIBLE
                    if (animate) {
                        p.alpha = 0f
                        p.translationY = gnlDpf(10f)
                    }
                }
                if (animate) {
                    p.animate().alpha(1f).translationY(0f)
                        .setDuration(240L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                } else {
                    p.alpha = 1f
                    p.translationY = 0f
                }
            } else if (p.visibility == View.VISIBLE) {
                if (animate) {
                    p.animate().alpha(0f).translationY(0f)
                        .setDuration(140L)
                        .setInterpolator(DecelerateInterpolator())
                        .withEndAction {
                            p.visibility = View.GONE
                            p.alpha = 1f
                        }
                        .start()
                } else {
                    p.visibility = View.GONE
                    p.alpha = 1f
                }
            }
        }
        styleTabs(animate)
        if (animate && page == PAGE_STATS && old != PAGE_STATS) renderStats(true)
    }

    private fun styleTabs(animate: Boolean) {
        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        val muted = gnlColor(R.attr.gnl_textMuted, Color.GRAY)
        tabs.forEachIndexed { i, tab ->
            val on = i == page
            tabIcons[i].imageTintList = ColorStateList.valueOf(if (on) accent else muted)
            tabLabels[i].setTextColor(if (on) accent else muted)
            tabLabels[i].typeface = gnlFont(if (on) R.font.inter_semibold else R.font.inter_medium)
            tab.isSelected = on
            val name = tabLabels[i].text.toString()
            tab.contentDescription = if (on) getString(R.string.gnl_selected, name) else name
        }
        placeHighlight(animate)
    }

    /** Moves the soft accent pill behind the selected tab. */
    private fun placeHighlight(animate: Boolean) {
        val tab = tabs[page]
        val w = tab.width
        if (w <= 0) return
        val lp = tabHighlight.layoutParams
        if (lp.width != w) {
            lp.width = w
            tabHighlight.layoutParams = lp
        }
        val x = tab.left.toFloat()
        tabHighlight.animate().cancel()
        if (animate) {
            tabHighlight.animate().translationX(x)
                .setDuration(380L)
                .setInterpolator(OvershootInterpolator(1.15f))
                .start()
        } else {
            tabHighlight.translationX = x
        }
    }

    private fun renderAll(animateStats: Boolean) {
        val today = LocalDate.now()
        val all = GnlStore.all(this)
        renderToday(all, today)
        renderCalendar(all, today)
        renderStats(animateStats)
    }

    /* ================================================================ */
    /*                              Today                               */
    /* ================================================================ */

    private fun bindToday() {
        greeting = findViewById(R.id.gnl_main_today_greeting)
        todayTitle = findViewById(R.id.gnl_main_today_title)
        picker = findViewById(R.id.gnl_main_today_picker)
        tileStreak = setupTile(findViewById<View>(R.id.gnl_main_tile_streak))
        tileWeek = setupTile(findViewById<View>(R.id.gnl_main_tile_week))
        tileAvg = setupTile(findViewById<View>(R.id.gnl_main_tile_avg))
        hint = findViewById(R.id.gnl_main_hint)
        hintText = findViewById(R.id.gnl_main_hint_text)
        recentTitle = findViewById(R.id.gnl_main_today_recent)
        todayList = findViewById(R.id.gnl_main_today_list)
        noRecent = findViewById(R.id.gnl_main_today_no_recent)
        todayEmpty = findViewById(R.id.gnl_main_today_empty)

        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)

        findViewById<View>(R.id.gnl_main_today_ask_card).background = GnlGlass.card(this, 26f)
        picker.faceSizeDp = 46f
        picker.showLabels = true
        picker.onMoodSelected = { level ->
            startActivity(EditActivity.intent(this, mood = level))
            picker.postDelayed({ picker.setSelectedMood(0, false) }, 350L)
        }

        hint.background = GnlGlass.card(this, 24f)
        findViewById<View>(R.id.gnl_main_hint_tile).background = GnlGlass.iconTile(this, accent, 12f)
        findViewById<ImageView>(R.id.gnl_main_hint_icon).imageTintList = ColorStateList.valueOf(accent)
        findViewById<TextView>(R.id.gnl_main_hint_on).apply {
            background = GnlGlass.accentPill(this@MainActivity)
            gnlPressSpring(0.94f)
            setOnClickListener { onHintTurnOn() }
        }
        findViewById<ImageView>(R.id.gnl_main_hint_close).apply {
            gnlPressSpring(0.85f)
            setOnClickListener {
                GnlPrefs.setRemindHintDone(this@MainActivity)
                hideHint(true)
            }
        }

        todayEmpty.background = GnlGlass.card(this, 26f)
        findViewById<View>(R.id.gnl_main_today_empty_tile).background = GnlGlass.iconTile(this, accent, 20f)
        findViewById<ImageView>(R.id.gnl_main_today_empty_icon).imageTintList = ColorStateList.valueOf(accent)
    }

    private fun setupTile(v: View): Tile {
        val t = Tile(v)
        v.background = GnlGlass.card(this, 22f)
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(t.value, 11, 24, 1, TypedValue.COMPLEX_UNIT_SP)
        ViewCompat.setScreenReaderFocusable(v, true)
        return t
    }

    private fun tileIcon(t: Tile, res: Int, color: Int) {
        t.icon.setImageResource(res)
        t.icon.imageTintList = ColorStateList.valueOf(color)
    }

    private fun tileFace(t: Tile, mood: Int) {
        t.icon.imageTintList = null
        t.icon.setImageDrawable(GnlMoodFace.drawable(this, mood))
    }

    private fun describeTile(t: Tile) {
        t.root.contentDescription = t.value.text.toString() + " " + t.label.text.toString()
    }

    private fun renderToday(all: List<GnlEntry>, today: LocalDate) {
        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        val muted = gnlColor(R.attr.gnl_textMuted, Color.GRAY)

        greeting.text = GnlText.greeting(this, LocalTime.now().hour)
        todayTitle.text = GnlText.longDate(this, today)

        // Streak
        val streak = GnlStats.currentStreak(all, today)
        tileIcon(tileStreak, R.drawable.gnl_ic_flame, if (streak > 0) accent else muted)
        tileStreak.value.text = streak.toString()
        tileStreak.label.setText(R.string.gnl_main_streak_label)
        describeTile(tileStreak)

        // This week (Monday first)
        val monday = today.with(DayOfWeek.MONDAY)
        val week = all.filter { !it.date.isBefore(monday) && !it.date.isAfter(today) }
        tileIcon(tileWeek, R.drawable.gnl_ic_calendar, accent)
        tileWeek.value.text = week.size.toString()
        tileWeek.label.text = resources.getQuantityString(R.plurals.gnl_main_week_label, week.size)
        describeTile(tileWeek)

        // This week's average
        val avg = GnlStats.average(week)
        if (avg == null) {
            tileIcon(tileAvg, R.drawable.gnl_ic_smile, muted)
            tileAvg.value.setText(R.string.gnl_main_dash)
        } else {
            val mood = GnlMood.ofAverage(avg)
            tileFace(tileAvg, mood.level)
            tileAvg.value.setText(mood.label)
        }
        tileAvg.label.setText(R.string.gnl_main_week_avg_label)
        describeTile(tileAvg)

        // One-time reminder hint
        val showHint = !GnlPrefs.remindOn(this) && !GnlPrefs.remindHintDone(this) && GnlStore.count(this) >= 1
        if (showHint) {
            hintText.text = getString(R.string.gnl_main_hint_text, GnlPrefs.formatMinute(GnlPrefs.remindMinute(this)))
            if (hint.visibility != View.VISIBLE) {
                hint.animate().cancel()
                hint.alpha = 1f
                hint.visibility = View.VISIBLE
            }
        } else if (hint.visibility == View.VISIBLE && hint.alpha >= 1f) {
            hint.visibility = View.GONE
        }

        // Recent: the last 14 days, grouped by day (newest first)
        todayList.removeAllViews()
        if (all.isEmpty()) {
            todayEmpty.visibility = View.VISIBLE
            recentTitle.visibility = View.GONE
            noRecent.visibility = View.GONE
            return
        }
        todayEmpty.visibility = View.GONE
        recentTitle.visibility = View.VISIBLE
        val from = today.minusDays(13)
        val recent = all.filter { !it.date.isBefore(from) }
        noRecent.visibility = if (recent.isEmpty()) View.VISIBLE else View.GONE
        recent.groupBy { it.date }.forEach { (date, entries) ->
            todayList.addView(dayHeader(date, entries, today))
            entries.forEach { todayList.addView(entryCard(todayList, it)) }
        }
    }

    private fun dayHeader(date: LocalDate, entries: List<GnlEntry>, today: LocalDate): View {
        val v = layoutInflater.inflate(R.layout.gnl_main_day_header, todayList, false)
        v.findViewById<TextView>(R.id.gnl_main_day_title).text = GnlText.dayTitle(this, date, today)
        val face = v.findViewById<ImageView>(R.id.gnl_main_day_face)
        val avg = GnlStats.average(entries)
        if (avg == null) {
            face.visibility = View.GONE
        } else {
            val mood = GnlMood.ofAverage(avg)
            face.setImageDrawable(GnlMoodFace.drawable(this, mood.level))
            face.contentDescription = getString(R.string.gnl_main_day_avg, getString(mood.label))
        }
        return v
    }

    /** A glass entry card; tap edits, long-press deletes with undo. */
    private fun entryCard(parent: LinearLayout, e: GnlEntry): View {
        val v = layoutInflater.inflate(R.layout.gnl_item_entry, parent, false)
        v.background = GnlGlass.card(this, 22f)
        val mood = e.moodEnum
        val moodName = getString(mood.label)
        val time = GnlText.time(e.minute)

        v.findViewById<ImageView>(R.id.gnl_main_entry_face).setImageDrawable(GnlMoodFace.drawable(this, mood.level))
        v.findViewById<TextView>(R.id.gnl_main_entry_mood).apply {
            text = moodName
            setTextColor(mood.color)
        }
        v.findViewById<TextView>(R.id.gnl_main_entry_time).text = time

        val tagsView = v.findViewById<TextView>(R.id.gnl_main_entry_tags)
        val tagNames = e.tags.map { GnlTags.label(this, it) }
        if (e.tags.isEmpty()) {
            tagsView.visibility = View.GONE
        } else {
            tagsView.visibility = View.VISIBLE
            tagsView.text = e.tags.joinToString("  ·  ") { GnlTags.emoji(it) + " " + GnlTags.label(this, it) }
        }

        val noteView = v.findViewById<TextView>(R.id.gnl_main_entry_note)
        val note = e.note.trim()
        if (note.isEmpty()) {
            noteView.visibility = View.GONE
        } else {
            noteView.visibility = View.VISIBLE
            noteView.text = note
        }

        v.contentDescription = listOf(
            getString(R.string.gnl_main_entry_desc, moodName, time),
            tagNames.joinToString(", "),
            note,
        ).filter { it.isNotBlank() }.joinToString(". ")
        v.gnlPressSpring(0.97f)
        v.setOnClickListener { startActivity(EditActivity.intent(this, id = e.id)) }
        v.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            deleteWithUndo(e)
            true
        }
        ViewCompat.addAccessibilityAction(v, getString(R.string.gnl_delete)) { _, _ ->
            deleteWithUndo(e)
            true
        }
        return v
    }

    private fun hideHint(animate: Boolean) {
        if (hint.visibility != View.VISIBLE) return
        hint.animate().cancel()
        if (!animate) {
            hint.visibility = View.GONE
            return
        }
        hint.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                hint.visibility = View.GONE
                hint.alpha = 1f
                hint.scaleX = 1f
                hint.scaleY = 1f
            }
            .start()
    }

    private fun onHintTurnOn() {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            val deniedForGood = GnlPrefs.askedNotifications(this) &&
                !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            if (!deniedForGood) {
                GnlPrefs.setAskedNotifications(this)
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
            // Android won't show the prompt again: turn the reminder on and open the app's settings.
            turnOnReminder()
            GnlPrefs.setRemindHintDone(this)
            hideHint(true)
            openNotificationSettings()
            return
        }
        turnOnReminder()
        GnlPrefs.setRemindHintDone(this)
        hideHint(true)
        if (!GnlNotifier.canPost(this)) openNotificationSettings()
    }

    private fun turnOnReminder() {
        GnlPrefs.setRemindOn(this, true)
        GnlReminders.schedule(this)
        Toast.makeText(
            this,
            getString(R.string.gnl_main_hint_done, GnlPrefs.formatMinute(GnlPrefs.remindMinute(this))),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun openNotificationSettings() {
        val intents = listOf(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
        for (i in intents) {
            try {
                startActivity(i)
                return
            } catch (e: ActivityNotFoundException) {
                // try the next one
            }
        }
    }

    /* ---------------- Delete with undo ---------------- */

    private fun deleteWithUndo(e: GnlEntry) {
        val removed = GnlStore.delete(this, e.id) ?: return
        pendingUndo = removed
        GnlReminders.schedule(this)
        showUndo()
        if (!isResumedNow) renderAll(false)
    }

    private fun undoDelete() {
        val e = pendingUndo ?: return
        pendingUndo = null
        GnlStore.restore(this, e)
        GnlReminders.schedule(this)
        hideUndo(true)
    }

    private fun showUndo() {
        handler.removeCallbacks(hideUndoRunnable)
        undoBar.animate().cancel()
        if (undoBar.visibility != View.VISIBLE) {
            undoBar.alpha = 0f
            undoBar.translationY = gnlDpf(18f)
            undoBar.visibility = View.VISIBLE
        }
        undoBar.animate().alpha(1f).translationY(0f)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()
        undoBar.announceForAccessibility(getString(R.string.gnl_deleted))
        handler.postDelayed(hideUndoRunnable, UNDO_MS)
    }

    private fun hideUndo(animate: Boolean) {
        handler.removeCallbacks(hideUndoRunnable)
        pendingUndo = null
        if (undoBar.visibility != View.VISIBLE) return
        undoBar.animate().cancel()
        if (!animate) {
            undoBar.visibility = View.GONE
            return
        }
        undoBar.animate().alpha(0f).translationY(gnlDpf(18f))
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { undoBar.visibility = View.GONE }
            .start()
    }

    /* ================================================================ */
    /*                             Calendar                             */
    /* ================================================================ */

    private fun bindCalendar() {
        calMonthLabel = findViewById(R.id.gnl_main_cal_month)
        calPrev = findViewById(R.id.gnl_main_cal_prev)
        calNext = findViewById(R.id.gnl_main_cal_next)
        calendar = findViewById(R.id.gnl_main_cal_view)
        calSumFace = findViewById(R.id.gnl_main_cal_sum_face)
        calSummary = findViewById(R.id.gnl_main_cal_summary)
        calDayTitle = findViewById(R.id.gnl_main_cal_day_title)
        calList = findViewById(R.id.gnl_main_cal_list)
        calDayEmpty = findViewById(R.id.gnl_main_cal_day_empty)
        calAdd = findViewById(R.id.gnl_main_cal_add)

        findViewById<View>(R.id.gnl_main_cal_card).background = GnlGlass.card(this, 26f)
        listOf(calPrev, calNext).forEach {
            it.background = GnlGlass.circle(this)
            it.gnlPressSpring(0.88f)
        }
        calPrev.setOnClickListener { changeMonth(-1L) }
        calNext.setOnClickListener { changeMonth(1L) }

        calendar.onDayClick = { d ->
            selectedDate = d
            calendar.selectedDate = d
            renderSelectedDay(GnlStore.all(this), LocalDate.now())
        }
        setupSwipe()

        calAdd.background = GnlGlass.pill(this)
        calAdd.gnlPressSpring(0.95f)
        calAdd.setOnClickListener {
            if (!selectedDate.isAfter(LocalDate.now())) {
                startActivity(EditActivity.intent(this, date = selectedDate))
            }
        }
    }

    /** A horizontal swipe on the calendar moves a month; taps still reach the days. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipe() {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val minSwipe = gnlDpf(56f)
        var downX = 0f
        var downY = 0f
        calendar.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(e.x - downX)
                    if (dx > slop * 2 && dx > abs(e.y - downY)) v.parent?.requestDisallowInterceptTouchEvent(true)
                    false
                }
                MotionEvent.ACTION_UP -> {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (abs(dx) > minSwipe && abs(dx) > abs(dy) * 1.4f) {
                        // Let the calendar forget the press so the swipe doesn't also pick a day.
                        val cancel = MotionEvent.obtain(e)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        v.onTouchEvent(cancel)
                        cancel.recycle()
                        changeMonth(if (dx < 0) 1L else -1L)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    private fun changeMonth(delta: Long) {
        val today = LocalDate.now()
        val nowMonth = YearMonth.from(today)
        val target = calMonth.plusMonths(delta)
        if (target.isAfter(nowMonth)) return
        calMonth = target
        val all = GnlStore.all(this)
        selectedDate = when {
            YearMonth.from(selectedDate) == target -> selectedDate
            target == nowMonth -> today
            // the latest written day of that month (the list is newest first), else its last day
            else -> all.firstOrNull { YearMonth.from(it.date) == target }?.date ?: target.atEndOfMonth()
        }
        val dir = if (delta > 0) 1f else -1f
        val shift = gnlDpf(28f)
        calendar.animate().cancel()
        calendar.animate().translationX(-dir * shift).alpha(0f)
            .setDuration(110L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                renderCalendar(GnlStore.all(this), LocalDate.now())
                calendar.translationX = dir * shift
                calendar.animate().translationX(0f).alpha(1f)
                    .setDuration(220L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            .start()
    }

    private fun renderCalendar(all: List<GnlEntry>, today: LocalDate) {
        val nowMonth = YearMonth.from(today)
        if (calMonth.isAfter(nowMonth)) calMonth = nowMonth
        if (selectedDate.isAfter(today)) selectedDate = today

        calMonthLabel.text = GnlText.monthYear(this, calMonth)
        val canNext = calMonth.isBefore(nowMonth)
        calNext.isEnabled = canNext
        calNext.alpha = if (canNext) 1f else 0.3f

        calendar.maxDate = today
        calendar.month = calMonth
        calendar.selectedDate = selectedDate
        calendar.setMoods(GnlStats.dayAverages(all))

        val inMonth = all.filter { YearMonth.from(it.date) == calMonth }
        val avg = GnlStats.average(inMonth)
        if (avg == null) {
            calSumFace.visibility = View.GONE
            calSummary.setText(R.string.gnl_main_cal_month_empty)
        } else {
            val mood = GnlMood.ofAverage(avg)
            val days = GnlStats.daysWritten(inMonth)
            calSumFace.visibility = View.VISIBLE
            calSumFace.setImageDrawable(GnlMoodFace.drawable(this, mood.level))
            calSummary.text = resources.getQuantityString(R.plurals.gnl_main_cal_summary, days, days, getString(mood.label))
        }
        renderSelectedDay(all, today)
    }

    private fun renderSelectedDay(all: List<GnlEntry>, today: LocalDate) {
        calDayTitle.text = GnlText.dayTitle(this, selectedDate, today)
        calList.removeAllViews()
        val dayEntries = all.filter { it.date == selectedDate }
        dayEntries.forEach { calList.addView(entryCard(calList, it)) }
        calDayEmpty.visibility = if (dayEntries.isEmpty()) View.VISIBLE else View.GONE
        calAdd.visibility = if (selectedDate.isAfter(today)) View.GONE else View.VISIBLE
    }

    /* ================================================================ */
    /*                             Insights                             */
    /* ================================================================ */

    private fun bindStats() {
        range = findViewById(R.id.gnl_main_stats_range)
        statsBody = findViewById(R.id.gnl_main_stats_body)
        statsEmpty = findViewById(R.id.gnl_main_stats_empty)
        statAvg = setupTile(findViewById<View>(R.id.gnl_main_stat_avg))
        statEntries = setupTile(findViewById<View>(R.id.gnl_main_stat_entries))
        statDays = setupTile(findViewById<View>(R.id.gnl_main_stat_days))
        statStreak = setupTile(findViewById<View>(R.id.gnl_main_stat_streak))
        chart = findViewById(R.id.gnl_main_stats_chart)
        moodBars = findViewById(R.id.gnl_main_stats_bars)
        tagsBox = findViewById(R.id.gnl_main_stats_tags)
        tagsNone = findViewById(R.id.gnl_main_stats_tags_none)
        weekdayBars = findViewById(R.id.gnl_main_stats_weekdays)
        bestDay = findViewById(R.id.gnl_main_stats_best_day)

        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        listOf(
            R.id.gnl_main_stats_chart_card,
            R.id.gnl_main_stats_bars_card,
            R.id.gnl_main_stats_tags_card,
            R.id.gnl_main_stats_week_card,
        ).forEach { findViewById<View>(it).background = GnlGlass.card(this, 26f) }
        statsEmpty.background = GnlGlass.card(this, 26f)
        findViewById<View>(R.id.gnl_main_stats_empty_tile).background = GnlGlass.iconTile(this, accent, 20f)
        findViewById<ImageView>(R.id.gnl_main_stats_empty_icon).imageTintList = ColorStateList.valueOf(accent)

        range.setSegments(
            listOf(
                getString(R.string.gnl_main_range_7),
                getString(R.string.gnl_main_range_30),
                getString(R.string.gnl_main_range_90),
                getString(R.string.gnl_main_range_year),
            )
        )
        range.setSelectedIndex(rangeIndex)
        range.setOnSegmentSelectedListener { i ->
            rangeIndex = i.coerceIn(0, RANGE_DAYS.size - 1)
            renderStats(true)
        }
    }

    private fun renderStats(animate: Boolean) {
        val today = LocalDate.now()
        val from = today.minusDays((RANGE_DAYS[rangeIndex] - 1).toLong())
        val list = GnlStore.between(this, from, today)
        val avg = GnlStats.average(list)
        if (list.isEmpty() || avg == null) {
            statsBody.visibility = View.GONE
            statsEmpty.visibility = View.VISIBLE
            return
        }
        statsEmpty.visibility = View.GONE
        statsBody.visibility = View.VISIBLE

        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)

        val mood = GnlMood.ofAverage(avg)
        tileFace(statAvg, mood.level)
        statAvg.value.setText(mood.label)
        statAvg.label.text = getString(R.string.gnl_main_stat_avg, GnlText.oneDecimal(this, avg))
        describeTile(statAvg)

        tileIcon(statEntries, R.drawable.gnl_ic_note, accent)
        statEntries.value.text = list.size.toString()
        statEntries.label.setText(R.string.gnl_main_stat_entries)
        describeTile(statEntries)

        tileIcon(statDays, R.drawable.gnl_ic_calendar, accent)
        statDays.value.text = GnlStats.daysWritten(list).toString()
        statDays.label.setText(R.string.gnl_main_stat_days)
        describeTile(statDays)

        val best = GnlStats.bestStreak(list)
        tileIcon(statStreak, R.drawable.gnl_ic_flame, accent)
        statStreak.value.text = resources.getQuantityString(R.plurals.gnl_main_days_n, best, best)
        statStreak.label.setText(R.string.gnl_main_stat_streak)
        describeTile(statStreak)

        chart.setSeries(GnlStats.series(list, from, today), animate)
        moodBars.setCounts(GnlStats.distribution(list))

        renderTags(list)

        val weekdays = GnlStats.weekdayAverages(list)
        weekdayBars.setValues(weekdays, GnlText.weekdaysShort(this))
        val filled = weekdays.withIndex().filter { it.value != null }
        val top = filled.maxByOrNull { it.value ?: 0f }
        if (filled.size >= 2 && top != null) {
            val loc = GnlText.locale(this)
            var name = DayOfWeek.of(top.index + 1).getDisplayName(TextStyle.FULL, loc)
                .replaceFirstChar { it.titlecase(loc) }
            if (loc.language == "en") name += "s"
            bestDay.text = getString(R.string.gnl_main_best_day, name)
            bestDay.visibility = View.VISIBLE
        } else {
            bestDay.visibility = View.GONE
        }
    }

    private fun renderTags(list: List<GnlEntry>) {
        tagsBox.removeAllViews()
        val top = GnlStats.tagStats(list).take(8)
        tagsNone.visibility = if (top.isEmpty()) View.VISIBLE else View.GONE
        val divider = gnlAlpha(gnlColor(R.attr.gnl_textMuted, Color.GRAY), 0.18f)
        top.forEachIndexed { i, ts ->
            if (i > 0) {
                val line = View(this)
                line.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = gnlDp(34)
                }
                line.setBackgroundColor(divider)
                line.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                tagsBox.addView(line)
            }
            val row = layoutInflater.inflate(R.layout.gnl_main_tag_row, tagsBox, false)
            val name = GnlTags.label(this, ts.tag)
            val count = resources.getQuantityString(R.plurals.gnl_main_times_n, ts.count, ts.count)
            val mood = GnlMood.ofAverage(ts.average)
            row.findViewById<TextView>(R.id.gnl_main_tag_emoji).text = GnlTags.emoji(ts.tag)
            row.findViewById<TextView>(R.id.gnl_main_tag_name).text = name
            row.findViewById<TextView>(R.id.gnl_main_tag_count).text = count
            row.findViewById<ImageView>(R.id.gnl_main_tag_face).setImageDrawable(GnlMoodFace.drawable(this, mood.level))
            row.contentDescription = getString(R.string.gnl_main_tag_desc, name, count, getString(mood.label))
            ViewCompat.setScreenReaderFocusable(row, true)
            tagsBox.addView(row)
        }
    }

    private companion object {
        const val PAGE_TODAY = 0
        const val PAGE_CALENDAR = 1
        const val PAGE_STATS = 2
        const val UNDO_MS = 4_000L
        val RANGE_DAYS = intArrayOf(7, 30, 90, 365)

        const val K_PAGE = "gnl_main_page"
        const val K_RANGE = "gnl_main_range"
        const val K_MONTH = "gnl_main_month"
        const val K_SELECTED = "gnl_main_selected"
    }
}
