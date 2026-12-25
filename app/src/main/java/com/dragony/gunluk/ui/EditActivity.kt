package com.dragony.gunluk.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlEntry
import com.dragony.gunluk.data.GnlMood
import com.dragony.gunluk.data.GnlStats
import com.dragony.gunluk.data.GnlStore
import com.dragony.gunluk.data.GnlTags
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * Writes a new diary entry or edits one: mood faces, day and time, activity tags and a note.
 * Opened with [EditActivity.intent].
 */
class EditActivity : GnlBaseActivity() {

    companion object {
        const val EXTRA_ID = "gnl_entry_id"
        const val EXTRA_DATE = "gnl_date"
        const val EXTRA_MOOD = "gnl_mood"

        private const val NOTE_MAX = 2000
        private const val DEFAULT_OTHER_DAY_MINUTE = 20 * 60
        private val TIME_PRESETS = listOf(8 * 60, 12 * 60, 18 * 60, 21 * 60, 23 * 60)

        private const val S_MOOD = "gnl_edit_s_mood"
        private const val S_DATE = "gnl_edit_s_date"
        private const val S_MINUTE = "gnl_edit_s_minute"
        private const val S_TAGS = "gnl_edit_s_tags"
        private const val S_INIT_MOOD = "gnl_edit_s_init_mood"
        private const val S_INIT_DATE = "gnl_edit_s_init_date"
        private const val S_INIT_MINUTE = "gnl_edit_s_init_minute"
        private const val S_INIT_TAGS = "gnl_edit_s_init_tags"
        private const val S_INIT_NOTE = "gnl_edit_s_init_note"

        fun intent(ctx: Context, id: Long = 0L, date: LocalDate? = null, mood: Int = 0): Intent =
            Intent(ctx, EditActivity::class.java).apply {
                if (id != 0L) putExtra(EXTRA_ID, id)
                if (date != null) putExtra(EXTRA_DATE, date.toString())
                if (mood in 1..5) putExtra(EXTRA_MOOD, mood)
            }
    }

    private var entryId = 0L
    private var mood = 0
    private var date: LocalDate = LocalDate.now()
    private var minute = 0
    private val selectedTags = LinkedHashSet<String>()

    // What the screen opened with, to know whether anything changed.
    private var initMood = 0
    private var initDate: LocalDate = LocalDate.now()
    private var initMinute = 0
    private var initTags: List<String> = emptyList()
    private var initNote = ""

    private lateinit var picker: GnlMoodPicker
    private lateinit var moodName: TextView
    private lateinit var dateText: TextView
    private lateinit var timeText: TextView
    private lateinit var datePill: View
    private lateinit var timePill: View
    private lateinit var tagsBox: GnlFlowLayout
    private lateinit var tagsHint: TextView
    private lateinit var note: EditText
    private lateinit var counter: TextView

    private var openDialog: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        entryId = intent.getLongExtra(EXTRA_ID, 0L)
        val existing: GnlEntry? = if (entryId != 0L) GnlStore.get(this, entryId) else null
        if (entryId != 0L && existing == null) {
            finish()
            return
        }

        setContentView(R.layout.gnl_activity_edit)
        bindViews()
        setUpInsets()
        setUpTopBar(existing != null)

        if (savedInstanceState == null) {
            loadInitial(existing)
            note.setText(initNote)
            note.setSelection(note.text?.length ?: 0)
        } else {
            restore(savedInstanceState, existing)
        }

        setUpPicker()
        setUpDateTime()
        buildTags()
        setUpNote()
        setUpSave()

        onBackPressedDispatcher.addCallback(this) { attemptClose() }
    }

    override fun onDestroy() {
        openDialog?.setOnDismissListener(null)
        openDialog?.dismiss()
        openDialog = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(S_MOOD, mood)
        outState.putString(S_DATE, date.toString())
        outState.putInt(S_MINUTE, minute)
        outState.putStringArrayList(S_TAGS, ArrayList(selectedTags))
        outState.putInt(S_INIT_MOOD, initMood)
        outState.putString(S_INIT_DATE, initDate.toString())
        outState.putInt(S_INIT_MINUTE, initMinute)
        outState.putStringArrayList(S_INIT_TAGS, ArrayList(initTags))
        outState.putString(S_INIT_NOTE, initNote)
    }

    /* ---------------- Setup ---------------- */

    private fun bindViews() {
        picker = findViewById(R.id.gnl_edit_picker)
        moodName = findViewById(R.id.gnl_edit_mood_name)
        dateText = findViewById(R.id.gnl_edit_date_text)
        timeText = findViewById(R.id.gnl_edit_time_text)
        datePill = findViewById(R.id.gnl_edit_date_pill)
        timePill = findViewById(R.id.gnl_edit_time_pill)
        tagsBox = findViewById(R.id.gnl_edit_tags)
        tagsHint = findViewById(R.id.gnl_edit_tags_hint)
        note = findViewById(R.id.gnl_edit_note)
        counter = findViewById(R.id.gnl_edit_note_counter)
    }

    private fun setUpInsets() {
        val topBar = findViewById<View>(R.id.gnl_edit_topbar)
        val column = findViewById<View>(R.id.gnl_edit_column)
        val bottom = findViewById<View>(R.id.gnl_edit_bottom)
        val side = gnlDp(16)
        val gapTop = gnlDp(6)
        val gapBottom = gnlDp(14)
        val barSide = gnlDp(20)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById<View>(R.id.gnl_edit_root)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            column.setPadding(bars.left, 0, bars.right, 0)
            topBar.setPadding(side, bars.top + gapTop, side, topBar.paddingBottom)
            bottom.setPadding(barSide, bottom.paddingTop, barSide, maxOf(bars.bottom, ime.bottom) + gapBottom)
            insets
        }
    }

    private fun setUpTopBar(editing: Boolean) {
        findViewById<TextView>(R.id.gnl_edit_title)
            .setText(if (editing) R.string.gnl_edit_title_edit else R.string.gnl_edit_title_new)

        val close = findViewById<ImageView>(R.id.gnl_edit_close)
        close.background = GnlGlass.circle(this)
        close.gnlPressSpring(0.9f)
        close.setOnClickListener { attemptClose() }
        GnlDialogs.asButton(close)

        val delete = findViewById<ImageView>(R.id.gnl_edit_delete)
        if (editing) {
            delete.visibility = View.VISIBLE
            delete.background = GnlGlass.circle(this)
            delete.imageTintList = ColorStateList.valueOf(GnlDialogs.RED)
            delete.gnlPressSpring(0.9f)
            delete.setOnClickListener { confirmDelete() }
            GnlDialogs.asButton(delete)
        } else {
            delete.visibility = View.GONE
        }
    }

    private fun loadInitial(existing: GnlEntry?) {
        if (existing != null) {
            mood = existing.mood
            date = existing.date
            minute = existing.minute
            selectedTags.clear()
            selectedTags.addAll(existing.tags)
            initNote = existing.note
        } else {
            val (today, nowMinute) = GnlStore.nowParts()
            val asked = intent.getStringExtra(EXTRA_DATE)?.let {
                try {
                    LocalDate.parse(it)
                } catch (e: Exception) {
                    null
                }
            }
            val day = if (asked == null || asked.isAfter(today)) today else asked
            date = day
            minute = if (day == today) nowMinute else DEFAULT_OTHER_DAY_MINUTE
            val m = intent.getIntExtra(EXTRA_MOOD, 0)
            mood = if (m in 1..5) m else 0
            selectedTags.clear()
            initNote = ""
        }
        initMood = mood
        initDate = date
        initMinute = minute
        initTags = selectedTags.toList()
    }

    private fun restore(state: Bundle, existing: GnlEntry?) {
        val today = LocalDate.now()
        fun parse(s: String?): LocalDate? = s?.let {
            try {
                LocalDate.parse(it)
            } catch (e: Exception) {
                null
            }
        }
        mood = state.getInt(S_MOOD, existing?.mood ?: 0).let { if (it in 1..5) it else 0 }
        date = parse(state.getString(S_DATE)) ?: existing?.date ?: today
        minute = state.getInt(S_MINUTE, existing?.minute ?: GnlStore.nowParts().second).coerceIn(0, 24 * 60 - 1)
        selectedTags.clear()
        selectedTags.addAll(state.getStringArrayList(S_TAGS) ?: existing?.tags ?: emptyList())
        initMood = state.getInt(S_INIT_MOOD, mood)
        initDate = parse(state.getString(S_INIT_DATE)) ?: date
        initMinute = state.getInt(S_INIT_MINUTE, minute)
        initTags = state.getStringArrayList(S_INIT_TAGS)?.toList() ?: selectedTags.toList()
        initNote = state.getString(S_INIT_NOTE) ?: existing?.note ?: ""
        // The note's text comes back by itself (the EditText has an id).
    }

    /* ---------------- Mood ---------------- */

    private fun setUpPicker() {
        picker.showLabels = true
        picker.faceSizeDp = 54f
        picker.setSelectedMood(mood, false)
        picker.onMoodSelected = { level ->
            mood = if (level in 1..5) level else 0
            showMoodName(animate = true)
        }
        showMoodName(animate = false)
    }

    private fun showMoodName(animate: Boolean) {
        val update = {
            if (mood in 1..5) {
                val m = GnlMood.of(mood)
                moodName.setText(m.label)
                moodName.setTextColor(m.color)
            } else {
                moodName.setText(R.string.gnl_edit_pick_hint)
                moodName.setTextColor(gnlColor(R.attr.gnl_textMuted, Color.GRAY))
            }
        }
        if (!animate) {
            update()
            return
        }
        moodName.animate().cancel()
        moodName.animate()
            .alpha(0f).translationY(-gnlDpf(4f))
            .setDuration(90L)
            .withEndAction {
                update()
                moodName.translationY = gnlDpf(4f)
                moodName.animate().alpha(1f).translationY(0f).setDuration(180L).start()
            }
            .start()
    }

    /* ---------------- Date and time ---------------- */

    private fun setUpDateTime() {
        datePill.background = GnlGlass.pill(this)
        timePill.background = GnlGlass.pill(this)
        datePill.gnlPressSpring(0.94f)
        timePill.gnlPressSpring(0.94f)
        GnlDialogs.asButton(datePill)
        GnlDialogs.asButton(timePill)
        datePill.setOnClickListener { showDateDialog() }
        timePill.setOnClickListener { showTimeDialog() }
        refreshDateTime()
    }

    private fun dateLabel(d: LocalDate): String {
        val today = LocalDate.now()
        return if (d == today || d == today.minusDays(1)) GnlText.dayTitle(this, d, today) else GnlText.shortDate(this, d)
    }

    private fun refreshDateTime() {
        val dl = dateLabel(date)
        val tl = GnlText.time(minute)
        dateText.text = dl
        timeText.text = tl
        datePill.contentDescription = getString(R.string.gnl_edit_date_desc, GnlText.longDate(this, date))
        timePill.contentDescription = getString(R.string.gnl_edit_time_desc, tl)
    }

    private fun setDate(d: LocalDate) {
        val today = LocalDate.now()
        date = if (d.isAfter(today)) today else d
        refreshDateTime()
    }

    private fun showDateDialog() {
        if (openDialog?.isShowing == true) return
        val root = layoutInflater.inflate(R.layout.gnl_edit_dialog_date, FrameLayout(this), false)
        val card = root.findViewById<View>(R.id.gnl_edit_date_card)
        card.background = GnlDialogs.cardBackground(this)

        val today = LocalDate.now()
        val thisMonth = YearMonth.from(today)
        val calendar = root.findViewById<GnlCalendarView>(R.id.gnl_edit_calendar)
        val monthTitle = root.findViewById<TextView>(R.id.gnl_edit_date_month)
        val prev = root.findViewById<ImageView>(R.id.gnl_edit_date_prev)
        val next = root.findViewById<ImageView>(R.id.gnl_edit_date_next)
        listOf(prev, next).forEach {
            it.background = GnlGlass.circle(this)
            it.gnlPressSpring(0.88f)
            GnlDialogs.asButton(it)
        }

        calendar.maxDate = today
        calendar.setMoods(GnlStats.dayAverages(GnlStore.all(this)))
        calendar.selectedDate = date
        val startMonth = YearMonth.from(date).let { if (it.isAfter(thisMonth)) thisMonth else it }
        calendar.month = startMonth

        fun showMonth(ym: YearMonth) {
            calendar.month = ym
            monthTitle.text = GnlText.monthYear(this, ym)
            val canNext = ym.isBefore(thisMonth)
            next.isEnabled = canNext
            next.alpha = if (canNext) 1f else 0.35f
        }
        showMonth(startMonth)
        prev.setOnClickListener { showMonth(calendar.month.minusMonths(1)) }
        next.setOnClickListener {
            val target = calendar.month.plusMonths(1)
            if (!target.isAfter(thisMonth)) showMonth(target)
        }

        val todayPill = root.findViewById<TextView>(R.id.gnl_edit_date_today)
        val yesterdayPill = root.findViewById<TextView>(R.id.gnl_edit_date_yesterday)
        val primary = gnlColor(R.attr.gnl_textPrimary, Color.BLACK)
        listOf(todayPill to today, yesterdayPill to today.minusDays(1)).forEach { (pill, d) ->
            val on = d == date
            pill.background = if (on) GnlGlass.accentPill(this) else GnlGlass.pill(this)
            pill.setTextColor(if (on) Color.WHITE else primary)
            pill.isSelected = on
            val label = pill.text.toString()
            pill.contentDescription = if (on) getString(R.string.gnl_selected, label) else label
            GnlDialogs.asButton(pill)
            pill.gnlPressSpring(0.95f)
        }

        val dialog = GnlDialogs.show(this, root, card, editable = false)
        val pick: (LocalDate) -> Unit = { d ->
            if (!d.isAfter(LocalDate.now())) {
                setDate(d)
                dialog.dismiss()
            }
        }
        calendar.onDayClick = { d -> pick(d) }
        todayPill.setOnClickListener { pick(today) }
        yesterdayPill.setOnClickListener { pick(today.minusDays(1)) }
        track(dialog)
    }

    private fun showTimeDialog() {
        if (openDialog?.isShowing == true) return
        val root = layoutInflater.inflate(R.layout.gnl_edit_dialog_time, FrameLayout(this), false)
        val card = root.findViewById<View>(R.id.gnl_edit_time_card)
        card.background = GnlDialogs.cardBackground(this)
        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        root.findViewById<View>(R.id.gnl_edit_time_icon_tile).background = GnlGlass.iconTile(this, accent, 26f)

        val hourBox = root.findViewById<EditText>(R.id.gnl_edit_time_hour)
        val minuteBox = root.findViewById<EditText>(R.id.gnl_edit_time_minute)
        listOf(hourBox, minuteBox).forEach { box ->
            box.background = GnlGlass.pill(this)
            box.typeface = gnlFont(R.font.inter_semibold)
        }
        fun fill(m: Int) {
            hourBox.setText(String.format(Locale.ROOT, "%02d", m / 60))
            minuteBox.setText(String.format(Locale.ROOT, "%02d", m % 60))
        }
        fill(minute)

        fun typedMinute(): Int? {
            val h = hourBox.text?.toString()?.trim().orEmpty().toIntOrNull() ?: return null
            val mText = minuteBox.text?.toString()?.trim().orEmpty()
            val m = if (mText.isEmpty()) 0 else (mText.toIntOrNull() ?: return null)
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }

        // Presets: "Now" first (its minute is read when tapped), then fixed times. -1 = now.
        val presets = listOf(-1) + TIME_PRESETS
        val presetsBox = root.findViewById<LinearLayout>(R.id.gnl_edit_time_presets)
        val primary = gnlColor(R.attr.gnl_textPrimary, Color.BLACK)
        val pills = ArrayList<Pair<Int, TextView>>()
        fun highlight() {
            val typed = typedMinute()
            val now = GnlStore.nowParts().second
            pills.forEach { (p, pill) ->
                val value = if (p < 0) now else p
                val on = typed != null && value == typed
                pill.background = if (on) GnlGlass.accentPill(this) else GnlGlass.pill(this)
                pill.setTextColor(if (on) Color.WHITE else primary)
                pill.isSelected = on
                val label = pill.text.toString()
                pill.contentDescription = if (on) getString(R.string.gnl_selected, label) else label
            }
        }
        presets.chunked(3).forEachIndexed { rowIndex, chunk ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { if (rowIndex > 0) topMargin = gnlDp(8) }
            chunk.forEachIndexed { i, p ->
                val pill = TextView(this)
                pill.layoutParams = LinearLayout.LayoutParams(0, gnlDp(42), 1f).apply {
                    if (i > 0) marginStart = gnlDp(8)
                }
                pill.gravity = Gravity.CENTER
                pill.includeFontPadding = false
                pill.maxLines = 1
                pill.textSize = 15f
                pill.typeface = gnlFont(R.font.inter_semibold)
                pill.text = if (p < 0) getString(R.string.gnl_edit_time_now) else GnlText.time(p)
                pill.isClickable = true
                pill.isFocusable = true
                GnlDialogs.asButton(pill)
                pill.gnlPressSpring(0.93f)
                pill.setOnClickListener {
                    fill(if (p < 0) GnlStore.nowParts().second else p)
                    highlight()
                }
                pills += p to pill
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

        val cancel = root.findViewById<TextView>(R.id.gnl_edit_time_cancel)
        cancel.background = GnlGlass.pill(this)
        val save = root.findViewById<TextView>(R.id.gnl_edit_time_save)
        save.background = GnlGlass.accentPill(this)
        listOf(cancel, save).forEach {
            GnlDialogs.asButton(it)
            it.gnlPressSpring(0.95f)
        }

        val dialog = GnlDialogs.show(this, root, card, editable = true)
        cancel.setOnClickListener { dialog.dismiss() }
        val commit = commit@{
            val m = typedMinute()
            if (m == null) {
                Toast.makeText(this, R.string.gnl_edit_time_invalid, Toast.LENGTH_SHORT).show()
                return@commit
            }
            minute = m
            refreshDateTime()
            dialog.dismiss()
        }
        save.setOnClickListener { commit() }
        minuteBox.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commit()
                true
            } else {
                false
            }
        }
        track(dialog)
    }

    /* ---------------- Tags ---------------- */

    private fun buildTags() {
        tagsBox.removeAllViews()
        GnlTags.presets.forEach { def ->
            addTagChip(def.id, def.emoji + "  " + getString(def.label), custom = false)
        }
        // The user's own tags, plus any this entry carries that are no longer in the list.
        val customs = LinkedHashSet<String>(GnlStore.customTags(this))
        selectedTags.filter { GnlTags.isCustom(it) }.forEach { customs += it }
        customs.forEach { id ->
            addTagChip(id, GnlTags.emoji(id) + "  " + GnlTags.label(this, id), custom = true)
        }
        // Any other unknown id kept by an old entry: show it so it is not lost silently.
        selectedTags.filter { !GnlTags.isCustom(it) && GnlTags.preset(it) == null }.forEach { id ->
            addTagChip(id, GnlTags.emoji(id) + "  " + GnlTags.label(this, id), custom = false)
        }

        val add = GnlChips.make(this, "+  " + getString(R.string.gnl_edit_new_tag))
        add.setTextColor(gnlColor(R.attr.gnl_accent, Color.BLUE))
        add.typeface = gnlFont(R.font.inter_semibold)
        add.contentDescription = getString(R.string.gnl_edit_new_tag)
        GnlDialogs.asButton(add)
        add.setOnClickListener { showNewTagDialog() }
        tagsBox.addView(add)

        tagsHint.visibility = if (customs.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun addTagChip(id: String, text: String, custom: Boolean): TextView {
        val chip = GnlChips.make(this, text)
        val label = GnlTags.label(this, id)
        chip.contentDescription = label
        GnlChips.style(chip, id in selectedTags)
        chip.setOnClickListener {
            val on = id !in selectedTags
            if (on) selectedTags += id else selectedTags -= id
            GnlChips.style(chip, on)
        }
        if (custom) {
            chip.setOnLongClickListener {
                confirmRemoveTag(id)
                true
            }
        }
        tagsBox.addView(chip)
        return chip
    }

    private fun confirmRemoveTag(id: String) {
        if (openDialog?.isShowing == true) return
        val label = GnlTags.label(this, id)
        val dialog = GnlDialogs.confirmWithIcon(
            this,
            getString(R.string.gnl_edit_tag_remove_title, label),
            getString(R.string.gnl_edit_tag_remove_message),
            getString(R.string.gnl_edit_tag_remove),
            true,
            R.drawable.gnl_ic_tag,
        ) {
            GnlStore.removeCustomTag(this, id)
            selectedTags -= id
            buildTags()
        }
        track(dialog)
    }

    private fun showNewTagDialog() {
        if (openDialog?.isShowing == true) return
        val root = layoutInflater.inflate(R.layout.gnl_edit_dialog_tag, FrameLayout(this), false)
        val card = root.findViewById<View>(R.id.gnl_edit_tag_card)
        card.background = GnlDialogs.cardBackground(this)
        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        root.findViewById<View>(R.id.gnl_edit_tag_icon_tile).background = GnlGlass.iconTile(this, accent, 26f)

        val input = root.findViewById<EditText>(R.id.gnl_edit_tag_input)
        input.background = GnlGlass.pill(this)

        val cancel = root.findViewById<TextView>(R.id.gnl_edit_tag_cancel)
        cancel.background = GnlGlass.pill(this)
        val add = root.findViewById<TextView>(R.id.gnl_edit_tag_add)
        add.background = GnlGlass.accentPill(this)
        listOf(cancel, add).forEach {
            GnlDialogs.asButton(it)
            it.gnlPressSpring(0.95f)
        }

        val dialog = GnlDialogs.show(this, root, card, editable = true, showKeyboard = true)
        cancel.setOnClickListener { dialog.dismiss() }
        val commit = commit@{
            val name = input.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                Toast.makeText(this, R.string.gnl_edit_tag_empty, Toast.LENGTH_SHORT).show()
                return@commit
            }
            val id = GnlStore.addCustomTag(this, name)
            if (id == null) {
                Toast.makeText(this, R.string.gnl_edit_tag_empty, Toast.LENGTH_SHORT).show()
                return@commit
            }
            selectedTags += id
            buildTags()
            dialog.dismiss()
        }
        add.setOnClickListener { commit() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commit()
                true
            } else {
                false
            }
        }
        input.requestFocus()
        track(dialog)
    }

    /* ---------------- Note ---------------- */

    private fun setUpNote() {
        val card = findViewById<View>(R.id.gnl_edit_note_card)
        card.background = GnlGlass.card(this, 24f)
        card.setOnClickListener {
            note.requestFocus()
            note.setSelection(note.text?.length ?: 0)
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(note, InputMethodManager.SHOW_IMPLICIT)
        }
        note.typeface = gnlFont(R.font.inter_regular)
        note.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updateCounter()
        })
        updateCounter()
    }

    private fun updateCounter() {
        val n = note.text?.length ?: 0
        counter.text = getString(R.string.gnl_edit_counter, n, NOTE_MAX)
        counter.setTextColor(
            if (n >= NOTE_MAX) GnlDialogs.RED else gnlColor(R.attr.gnl_textMuted, Color.GRAY)
        )
    }

    /* ---------------- Save / delete / close ---------------- */

    private fun setUpSave() {
        val save = findViewById<TextView>(R.id.gnl_edit_save)
        save.background = GnlGlass.accentPill(this)
        save.typeface = gnlFont(R.font.inter_semibold)
        save.gnlPressSpring(0.96f)
        GnlDialogs.asButton(save)
        save.setOnClickListener { saveEntry() }
    }

    private fun noteText(): String = note.text?.toString().orEmpty()

    private fun saveEntry() {
        if (mood !in 1..5) {
            picker.shake()
            Toast.makeText(this, R.string.gnl_edit_pick_mood, Toast.LENGTH_SHORT).show()
            return
        }
        val old = if (entryId != 0L) GnlStore.get(this, entryId) else null
        val entry = GnlEntry(
            id = if (old != null) entryId else 0L,
            date = date,
            minute = minute,
            mood = mood,
            tags = selectedTags.toList(),
            note = noteText(),
            created = old?.created ?: 0L,
            updated = old?.updated ?: 0L,
        )
        GnlStore.save(this, entry)
        hideKeyboard()
        Toast.makeText(this, R.string.gnl_saved, Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    private fun confirmDelete() {
        if (openDialog?.isShowing == true) return
        val dialog = GnlDialogs.confirm(
            this,
            getString(R.string.gnl_edit_delete_title),
            getString(R.string.gnl_edit_delete_message),
            getString(R.string.gnl_delete),
            destructive = true,
        ) {
            GnlStore.delete(this, entryId)
            hideKeyboard()
            Toast.makeText(this, R.string.gnl_deleted, Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        }
        track(dialog)
    }

    private fun isDirty(): Boolean =
        mood != initMood ||
            date != initDate ||
            minute != initMinute ||
            selectedTags != initTags.toSet() ||
            noteText().trimEnd() != initNote.trimEnd()

    private fun attemptClose() {
        if (!isDirty()) {
            hideKeyboard()
            finish()
            return
        }
        if (openDialog?.isShowing == true) return
        val dialog = GnlDialogs.confirm(
            this,
            getString(R.string.gnl_edit_discard_title),
            getString(R.string.gnl_edit_discard_message),
            getString(R.string.gnl_edit_discard),
            destructive = true,
        ) {
            hideKeyboard()
            finish()
        }
        track(dialog)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(note.windowToken, 0)
    }

    /** Remembers the open sheet so it is closed with the screen and not opened twice. */
    private fun track(dialog: Dialog) {
        openDialog = dialog
        dialog.setOnDismissListener {
            if (openDialog === dialog) openDialog = null
        }
    }
}
