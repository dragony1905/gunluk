package com.dragony.gunluk.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.text.TextPaint
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlMood
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.ceil
import kotlin.math.min

/**
 * Month grid, Monday first, with a narrow weekday header and only as many week rows as the
 * month needs. A day with entries is a filled circle in the mood color (number in white);
 * today gets an accent ring, the selected day a thicker accent ring. Days after [maxDate] are
 * faded and not tappable. Each day is a separate button for TalkBack.
 */
class GnlCalendarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var month: YearMonth = YearMonth.now()
        set(value) {
            if (field == value) return
            field = value
            a11y.reset()
            requestLayout()
            invalidate()
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        }

    var selectedDate: LocalDate? = null
        set(value) {
            if (field == value) return
            field = value
            popSelection()
            invalidate()
            a11y.notifyChanged()
        }

    /** Days after this are faded and not clickable (default: today). */
    var maxDate: LocalDate? = LocalDate.now()
        set(value) {
            field = value
            invalidate()
            a11y.notifyChanged()
        }

    var onDayClick: ((LocalDate) -> Unit)? = null

    private var moods: Map<LocalDate, Float> = emptyMap()

    fun setMoods(averages: Map<LocalDate, Float>) {
        moods = HashMap(averages)
        invalidate()
        a11y.notifyChanged()
    }

    /* ---------------- Paints & sizes ---------------- */

    private val headerH = context.gnlDpf(28f)
    private val maxCellH = context.gnlDpf(48f)
    private val bottomPad = context.gnlDpf(4f)
    private val ringOut = context.gnlDpf(2.5f)
    private val todayStroke = context.gnlDpf(1.5f)
    private val selStroke = context.gnlDpf(2.5f)

    private val accent = context.gnlColor(R.attr.gnl_accent, Color.BLUE)
    private val primary = context.gnlColor(R.attr.gnl_textPrimary, Color.BLACK)
    private val muted = context.gnlColor(R.attr.gnl_textMuted, Color.GRAY)
    private val pressedFill = context.gnlColor(R.attr.gnl_glassPressed, 0x14000000)

    private val headerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = context.gnlFont(R.font.inter_semibold)
        textSize = context.gnlSpf(11f)
        color = muted
        letterSpacing = 0.04f
    }
    private val numPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = context.gnlFont(R.font.inter_medium)
        textSize = context.gnlSpf(14f)
        fontFeatureSettings = "tnum"
    }
    private val numBoldPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = context.gnlFont(R.font.inter_semibold)
        textSize = context.gnlSpf(14f)
        fontFeatureSettings = "tnum"
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val weekdays: List<String> = GnlText.weekdaysNarrow(context)

    /* ---------------- Animation state ---------------- */

    private var selPop = 1f
    private var selAnim: ValueAnimator? = null
    private var pressDay = -1
    private var press = 0f
    private var pressAnim: ValueAnimator? = null
    private var downDay = -1
    private val touchSlop = context.gnlDpf(10f)

    private val a11y = A11y()

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /* ---------------- Geometry ---------------- */

    private fun offset(): Int = month.atDay(1).dayOfWeek.value - 1

    private fun weeks(): Int = (offset() + month.lengthOfMonth() + 6) / 7

    private fun contentW(): Float = (width - paddingLeft - paddingRight).coerceAtLeast(1).toFloat()

    private fun cellW(): Float = contentW() / 7f

    private fun cellH(): Float {
        val avail = (height - paddingTop - paddingBottom - headerH - bottomPad) / weeks().toFloat()
        return min(min(cellW(), maxCellH), avail.coerceAtLeast(1f))
    }

    private fun cellCx(day: Int): Float {
        val idx = offset() + day - 1
        return paddingLeft + cellW() * (idx % 7 + 0.5f)
    }

    private fun cellCy(day: Int): Float {
        val idx = offset() + day - 1
        return paddingTop + headerH + cellH() * (idx / 7 + 0.5f)
    }

    private fun dayAt(x: Float, y: Float): Int {
        val top = paddingTop + headerH
        if (y < top || x < paddingLeft) return -1
        val col = ((x - paddingLeft) / cellW()).toInt()
        val row = ((y - top) / cellH()).toInt()
        if (col !in 0..6 || row !in 0 until weeks()) return -1
        val day = row * 7 + col - offset() + 1
        return if (day in 1..month.lengthOfMonth()) day else -1
    }

    private fun isFuture(date: LocalDate): Boolean {
        val max = maxDate ?: return false
        return date.isAfter(max)
    }

    private fun radius(): Float = (min(cellW(), cellH()) / 2f - context.gnlDpf(5f)).coerceAtLeast(context.gnlDpf(8f))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(context.gnlDp(320), widthMeasureSpec)
        val cw = (w - paddingLeft - paddingRight).coerceAtLeast(1) / 7f
        val ch = min(cw, maxCellH)
        val h = paddingTop + headerH + weeks() * ch + bottomPad + paddingBottom
        setMeasuredDimension(w, resolveSize(ceil(h).toInt(), heightMeasureSpec))
    }

    /* ---------------- Drawing ---------------- */

    private fun baselineFor(p: Paint, cy: Float): Float {
        val fm = p.fontMetrics
        return cy - (fm.ascent + fm.descent) / 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cw = cellW()

        // Weekday header
        val hy = baselineFor(headerPaint, paddingTop + headerH / 2f)
        for (i in 0 until 7) {
            val label = weekdays.getOrNull(i) ?: continue
            canvas.drawText(label, paddingLeft + cw * (i + 0.5f), hy, headerPaint)
        }

        val today = LocalDate.now()
        val r = radius()
        val days = month.lengthOfMonth()
        val sel = selectedDate
        for (day in 1..days) {
            val date = month.atDay(day)
            val cx = cellCx(day)
            val cy = cellCy(day)
            val future = isFuture(date)
            val avg = if (future) null else moods[date]
            val isToday = date == today
            val isSel = date == sel
            val pressMul = if (day == pressDay) 1f - 0.12f * press else 1f
            val rr = r * pressMul

            if (avg != null) {
                fillPaint.color = GnlMood.colorFor(avg)
                canvas.drawCircle(cx, cy, rr, fillPaint)
            } else if (isSel) {
                fillPaint.color = gnlAlpha(accent, 0.16f)
                canvas.drawCircle(cx, cy, rr, fillPaint)
            }
            if (day == pressDay && press > 0.01f && avg == null) {
                fillPaint.color = gnlAlpha(pressedFill, Color.alpha(pressedFill) / 255f * press)
                canvas.drawCircle(cx, cy, rr, fillPaint)
            }

            if (isSel) {
                val p = selPop.coerceIn(0f, 1.2f)
                ringPaint.strokeWidth = selStroke
                ringPaint.color = gnlAlpha(accent, p.coerceIn(0f, 1f))
                canvas.drawCircle(cx, cy, (rr + ringOut + selStroke / 2f) * (0.86f + 0.14f * p), ringPaint)
            } else if (isToday) {
                ringPaint.strokeWidth = todayStroke
                ringPaint.color = accent
                canvas.drawCircle(cx, cy, rr + ringOut + todayStroke / 2f, ringPaint)
            }

            val paint: TextPaint
            if (avg != null) {
                paint = numBoldPaint
                paint.color = Color.WHITE
            } else if (future) {
                paint = numPaint
                paint.color = gnlAlpha(muted, Color.alpha(muted) / 255f * 0.45f)
            } else if (isToday || isSel) {
                paint = numBoldPaint
                paint.color = accent
            } else {
                paint = numPaint
                paint.color = primary
            }
            canvas.drawText(day.toString(), cx, baselineFor(paint, cy), paint)
        }
    }

    private fun popSelection() {
        selAnim?.cancel()
        if (!isAttachedToWindow) {
            selPop = 1f
            return
        }
        selAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380L
            interpolator = OvershootInterpolator(2.2f)
            addUpdateListener {
                selPop = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /* ---------------- Touch ---------------- */

    private fun animatePress(down: Boolean) {
        pressAnim?.cancel()
        val target = if (down) 1f else 0f
        if (!isAttachedToWindow) {
            press = target
            if (!down) pressDay = -1
            invalidate()
            return
        }
        pressAnim = ValueAnimator.ofFloat(press, target).apply {
            duration = if (down) 110L else 260L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                press = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun clickable(day: Int): Boolean =
        day in 1..month.lengthOfMonth() && !isFuture(month.atDay(day))

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val d = dayAt(event.x, event.y)
                downDay = if (clickable(d)) d else -1
                if (downDay > 0) {
                    pressDay = downDay
                    animatePress(true)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (downDay > 0) {
                    val out = event.x < -touchSlop || event.x > width + touchSlop ||
                        event.y < -touchSlop || event.y > height + touchSlop
                    if (out || dayAt(event.x, event.y) != downDay) {
                        downDay = -1
                        animatePress(false)
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val d = dayAt(event.x, event.y)
                val ok = downDay > 0 && d == downDay
                downDay = -1
                animatePress(false)
                if (ok) {
                    performClick()
                    pick(d)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                downDay = -1
                animatePress(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    private fun pick(day: Int) {
        if (!clickable(day)) return
        val date = month.atDay(day)
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        selectedDate = date
        onDayClick?.invoke(date)
    }

    /* ---------------- Accessibility ---------------- */

    private fun describe(day: Int): String {
        val date = month.atDay(day)
        val base = GnlText.longDate(context, date)
        val avg = if (isFuture(date)) null else moods[date]
        var s = if (avg != null) {
            context.getString(R.string.gnl_view_day_mood, base, context.getString(GnlMood.ofAverage(avg).label))
        } else {
            context.getString(R.string.gnl_view_day_empty, base)
        }
        if (date == LocalDate.now()) s = context.getString(R.string.gnl_view_day_today, s)
        return s
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = a11y

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        if (am != null && am.isEnabled && am.isTouchExplorationEnabled) {
            when (event.action) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                    val d = dayAt(event.x, event.y)
                    a11y.hover(d)
                    if (d > 0) return true
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    if (a11y.hovered > 0) {
                        a11y.hover(-1)
                        return true
                    }
                }
            }
        }
        return super.dispatchHoverEvent(event)
    }

    private fun dayRect(day: Int, out: Rect) {
        val cw = cellW()
        val ch = cellH()
        val cx = cellCx(day)
        val cy = cellCy(day)
        out.set((cx - cw / 2f).toInt(), (cy - ch / 2f).toInt(), (cx + cw / 2f).toInt(), (cy + ch / 2f).toInt())
    }

    private inner class A11y : AccessibilityNodeProvider() {
        var focused = -1
        var hovered = -1
        private val tmp = Rect()
        private val loc = IntArray(2)

        private fun host(): GnlCalendarView = this@GnlCalendarView

        private fun enabled(): Boolean {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            return am != null && am.isEnabled
        }

        fun reset() {
            focused = -1
            hovered = -1
        }

        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
            val host = host()
            val days = month.lengthOfMonth()
            if (virtualViewId == AccessibilityNodeProvider.HOST_VIEW_ID) {
                @Suppress("DEPRECATION")
                val info = AccessibilityNodeInfo.obtain(host)
                host.onInitializeAccessibilityNodeInfo(info)
                for (d in 1..days) info.addChild(host, d)
                return info
            }
            if (virtualViewId !in 1..days) return null
            val date = month.atDay(virtualViewId)
            val canClick = host.isEnabled && !isFuture(date)
            @Suppress("DEPRECATION")
            val info = AccessibilityNodeInfo.obtain()
            info.setSource(host, virtualViewId)
            info.setParent(host)
            info.packageName = context.packageName
            info.className = "android.widget.Button"
            info.contentDescription = describe(virtualViewId)
            info.isSelected = date == selectedDate
            info.isEnabled = canClick
            info.isClickable = canClick
            info.isFocusable = true
            info.isVisibleToUser = true
            dayRect(virtualViewId, tmp)
            info.setBoundsInParent(tmp)
            host.getLocationOnScreen(loc)
            tmp.offset(loc[0], loc[1])
            info.setBoundsInScreen(tmp)
            if (canClick) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            if (focused == virtualViewId) {
                info.isAccessibilityFocused = true
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
            } else {
                info.isAccessibilityFocused = false
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            }
            return info
        }

        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            val host = host()
            if (virtualViewId == AccessibilityNodeProvider.HOST_VIEW_ID) {
                return host.performAccessibilityAction(action, arguments)
            }
            if (virtualViewId !in 1..month.lengthOfMonth()) return false
            return when (action) {
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    if (focused == virtualViewId) {
                        false
                    } else {
                        val old = focused
                        focused = virtualViewId
                        if (old > 0) send(old, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                        host.invalidate()
                        send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                        true
                    }
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (focused == virtualViewId) {
                        focused = -1
                        host.invalidate()
                        send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                        true
                    } else {
                        false
                    }
                }
                AccessibilityNodeInfo.ACTION_CLICK -> {
                    if (!host.isEnabled || !clickable(virtualViewId)) {
                        false
                    } else {
                        pick(virtualViewId)
                        send(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                        true
                    }
                }
                else -> false
            }
        }

        fun hover(day: Int) {
            if (day == hovered) return
            val old = hovered
            hovered = day
            if (day > 0) send(day, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            if (old > 0) send(old, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        }

        fun notifyChanged() {
            if (!enabled()) return
            host().sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        }

        fun send(day: Int, type: Int) {
            if (!enabled()) return
            if (day !in 1..month.lengthOfMonth()) return
            val host = host()
            val parent = host.parent ?: return
            @Suppress("DEPRECATION")
            val ev = AccessibilityEvent.obtain(type)
            ev.packageName = context.packageName
            ev.className = "android.widget.Button"
            ev.contentDescription = describe(day)
            ev.isEnabled = host.isEnabled && !isFuture(month.atDay(day))
            ev.setSource(host, day)
            parent.requestSendAccessibilityEvent(host, ev)
        }
    }

    override fun onDetachedFromWindow() {
        selAnim?.cancel()
        pressAnim?.cancel()
        selPop = 1f
        press = 0f
        pressDay = -1
        super.onDetachedFromWindow()
    }
}
