package com.dragony.gunluk.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlMood
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Five mood faces in a row, best first, each with its label under it (optional).
 * The selected face springs a little bigger with a colored ring and halo; the others fade.
 * Each face is a separate radio button for TalkBack.
 *
 * [selectedMood] / [setSelectedMood] change the selection without calling [onMoodSelected];
 * the callback runs when the user taps a face.
 */
class GnlMoodPicker @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val moods: List<GnlMood> = GnlMood.bestFirst
    private val n = moods.size
    private val labels: List<String> = moods.map { context.getString(it.label) }

    private val scale = FloatArray(n) { 1f }
    private val fade = FloatArray(n) { 1f }
    private val ring = FloatArray(n)
    private val fromScale = FloatArray(n)
    private val fromFade = FloatArray(n)
    private val fromRing = FloatArray(n)
    private val toScale = FloatArray(n) { 1f }
    private val toFade = FloatArray(n) { 1f }
    private val toRing = FloatArray(n)

    private var selected = 0
    private var selAnim: ValueAnimator? = null
    private val springIp = OvershootInterpolator(2.4f)
    private val easeIp = DecelerateInterpolator(1.8f)

    private var pressIndex = -1
    private var press = 0f
    private var pressAnim: ValueAnimator? = null
    private var downIndex = -1

    private var shakeX = 0f
    private var shakeAnim: ValueAnimator? = null

    private val ringGap = context.gnlDpf(4f)
    private val ringStroke = context.gnlDpf(2.5f)
    private val labelGap = context.gnlDpf(6f)
    private val touchSlop = context.gnlDpf(12f)

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringStroke
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val mutedColor = context.gnlColor(R.attr.gnl_textMuted, Color.GRAY)
    private val primaryColor = context.gnlColor(R.attr.gnl_textPrimary, Color.BLACK)
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = context.gnlFont(R.font.inter_medium)
        textSize = context.gnlSpf(12f)
        color = mutedColor
    }
    private val labelSelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = context.gnlFont(R.font.inter_semibold)
        textSize = context.gnlSpf(12f)
        color = primaryColor
    }
    private val faceRect = RectF()

    private val a11y = A11y()

    /** 0 = none, 1..5. Setting it redraws without the callback. */
    var selectedMood: Int
        get() = selected
        set(value) = setSelectedMood(value, false)

    /** Called with the level (1..5) when the user taps a face. */
    var onMoodSelected: ((Int) -> Unit)? = null

    var showLabels: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            invalidate()
        }

    var faceSizeDp: Float = 52f
        set(value) {
            if (field == value) return
            field = value.coerceAtLeast(16f)
            requestLayout()
            invalidate()
        }

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        applySelection(false)
    }

    fun setSelectedMood(level: Int, animate: Boolean) {
        val v = if (level in 1..5) level else 0
        if (v == selected && selAnim?.isRunning != true) {
            applySelection(false)
            return
        }
        selected = v
        applySelection(animate)
        a11y.notifyChanged()
    }

    /** A little horizontal shake that says "pick one". */
    fun shake() {
        shakeAnim?.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            performHapticFeedback(HapticFeedbackConstants.REJECT)
        } else {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        if (!isAttachedToWindow) return
        val amp = context.gnlDpf(9f)
        shakeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480L
            interpolator = LinearInterpolator()
            addUpdateListener {
                val t = it.animatedFraction
                shakeX = sin(t * 6f * PI.toFloat()) * (1f - t) * amp
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    shakeX = 0f
                    invalidate()
                }
            })
            start()
        }
    }

    /* ---------------- Layout ---------------- */

    private fun facePx(): Float = context.gnlDpf(faceSizeDp)

    /** How far a selected face (with its ring) reaches out from its center. */
    private fun reach(face: Float): Float = face / 2f * 1.16f + ringGap + ringStroke

    private fun labelHeight(): Float {
        val fm = labelPaint.fontMetrics
        return fm.descent - fm.ascent
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val face = facePx()
        val desiredW = (n * (face + context.gnlDpf(18f))).toInt() + paddingLeft + paddingRight
        val w = resolveSize(desiredW, widthMeasureSpec)
        var h = paddingTop + 2f * reach(face) + context.gnlDpf(2f) + paddingBottom
        if (showLabels) h += labelGap + labelHeight()
        setMeasuredDimension(w, resolveSize(h.toInt() + 1, heightMeasureSpec))
    }

    private fun cellWidth(): Float = (width - paddingLeft - paddingRight).coerceAtLeast(1) / n.toFloat()

    private fun drawFace(): Float = min(facePx(), cellWidth() * 0.80f)

    private fun centerY(): Float = paddingTop + context.gnlDpf(1f) + reach(facePx())

    private fun indexAt(x: Float): Int {
        val i = ((x - paddingLeft) / cellWidth()).toInt()
        return if (x < paddingLeft || i < 0 || i >= n) -1 else i
    }

    /* ---------------- Drawing ---------------- */

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cellW = cellWidth()
        val face = drawFace()
        val cy = centerY()
        val fmBase = labelPaint.fontMetrics
        val labelTop = cy + reach(facePx()) + labelGap
        val baseline = labelTop - fmBase.ascent
        val maxText = cellW - context.gnlDpf(4f)

        for (i in 0 until n) {
            val mood = moods[i]
            val cx = paddingLeft + cellW * (i + 0.5f) + shakeX
            val pressMul = if (i == pressIndex) 1f - 0.1f * press else 1f
            val half = face / 2f * scale[i] * pressMul

            val rp = ring[i].coerceIn(0f, 1f)
            if (rp > 0.01f) {
                haloPaint.color = gnlAlpha(mood.color, 0.16f * rp)
                canvas.drawCircle(cx, cy, half + ringGap * rp, haloPaint)
                ringPaint.color = gnlAlpha(mood.color, 0.95f * rp)
                canvas.drawCircle(cx, cy, half + ringGap * (0.4f + 0.6f * rp) + ringStroke / 2f, ringPaint)
            }

            faceRect.set(cx - half, cy - half, cx + half, cy + half)
            GnlMoodFace.draw(canvas, faceRect, mood.level, (fade[i].coerceIn(0f, 1f) * 255f).toInt())

            if (showLabels) {
                val isSel = mood.level == selected
                val p = if (isSel) labelSelPaint else labelPaint
                val base = if (isSel) primaryColor else mutedColor
                val f = (0.55f + 0.45f * fade[i]).coerceIn(0f, 1f)
                p.color = gnlAlpha(base, Color.alpha(base) / 255f * f)
                val text = TextUtils.ellipsize(labels[i], p, maxText, TextUtils.TruncateAt.END)
                canvas.drawText(text, 0, text.length, cx, baseline, p)
            }
        }
    }

    /* ---------------- Selection animation ---------------- */

    private fun applySelection(animate: Boolean) {
        for (i in 0 until n) {
            val isSel = moods[i].level == selected
            toScale[i] = when {
                selected == 0 -> 1f
                isSel -> 1.16f
                else -> 0.92f
            }
            toFade[i] = if (selected == 0 || isSel) 1f else 0.5f
            toRing[i] = if (isSel) 1f else 0f
        }
        selAnim?.cancel()
        if (!animate || !isAttachedToWindow) {
            for (i in 0 until n) {
                scale[i] = toScale[i]
                fade[i] = toFade[i]
                ring[i] = toRing[i]
            }
            invalidate()
            return
        }
        for (i in 0 until n) {
            fromScale[i] = scale[i]
            fromFade[i] = fade[i]
            fromRing[i] = ring[i]
        }
        selAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520L
            interpolator = LinearInterpolator()
            addUpdateListener {
                val t = it.animatedFraction
                val sp = springIp.getInterpolation(t)
                val ease = easeIp.getInterpolation(t)
                for (i in 0 until n) {
                    scale[i] = fromScale[i] + (toScale[i] - fromScale[i]) * sp
                    fade[i] = fromFade[i] + (toFade[i] - fromFade[i]) * ease
                    ring[i] = fromRing[i] + (toRing[i] - fromRing[i]) * ease
                }
                invalidate()
            }
            start()
        }
    }

    private fun choose(i: Int) {
        if (i !in 0 until n) return
        val level = moods[i].level
        selected = level
        applySelection(true)
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        a11y.notifyChanged()
        onMoodSelected?.invoke(level)
    }

    /* ---------------- Touch ---------------- */

    private fun animatePress(down: Boolean) {
        pressAnim?.cancel()
        val target = if (down) 1f else 0f
        if (!isAttachedToWindow) {
            press = target
            if (!down) pressIndex = -1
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

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val i = indexAt(event.x)
                downIndex = i
                if (i >= 0) {
                    pressIndex = i
                    animatePress(true)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (downIndex >= 0) {
                    val out = event.y < -touchSlop || event.y > height + touchSlop
                    if (out || indexAt(event.x) != downIndex) {
                        downIndex = -1
                        animatePress(false)
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val i = indexAt(event.x)
                val ok = downIndex >= 0 && i == downIndex &&
                    event.y >= -touchSlop && event.y <= height + touchSlop
                downIndex = -1
                animatePress(false)
                if (ok) {
                    performClick()
                    choose(i)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                downIndex = -1
                animatePress(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    /* ---------------- Accessibility ---------------- */

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = a11y

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        if (am != null && am.isEnabled && am.isTouchExplorationEnabled) {
            when (event.action) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                    val i = indexAt(event.x)
                    a11y.hover(i)
                    if (i >= 0) return true
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    if (a11y.hovered >= 0) {
                        a11y.hover(-1)
                        return true
                    }
                }
            }
        }
        return super.dispatchHoverEvent(event)
    }

    private fun cellRect(i: Int, out: Rect) {
        val cellW = cellWidth()
        out.set(
            (paddingLeft + cellW * i).toInt(),
            0,
            (paddingLeft + cellW * (i + 1)).toInt(),
            height,
        )
    }

    private inner class A11y : AccessibilityNodeProvider() {
        var focused = -1
        var hovered = -1
        private val tmp = Rect()
        private val loc = IntArray(2)

        private fun host(): GnlMoodPicker = this@GnlMoodPicker

        private fun enabled(): Boolean {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            return am != null && am.isEnabled
        }

        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
            val host = host()
            if (virtualViewId == AccessibilityNodeProvider.HOST_VIEW_ID) {
                @Suppress("DEPRECATION")
                val info = AccessibilityNodeInfo.obtain(host)
                host.onInitializeAccessibilityNodeInfo(info)
                for (i in 0 until n) info.addChild(host, i)
                return info
            }
            if (virtualViewId !in 0 until n) return null
            @Suppress("DEPRECATION")
            val info = AccessibilityNodeInfo.obtain()
            info.setSource(host, virtualViewId)
            info.setParent(host)
            info.packageName = context.packageName
            info.className = "android.widget.RadioButton"
            info.contentDescription = labels[virtualViewId]
            info.isCheckable = true
            info.isChecked = moods[virtualViewId].level == selected
            info.isEnabled = host.isEnabled
            info.isClickable = true
            info.isFocusable = true
            info.isVisibleToUser = true
            cellRect(virtualViewId, tmp)
            info.setBoundsInParent(tmp)
            host.getLocationOnScreen(loc)
            tmp.offset(loc[0], loc[1])
            info.setBoundsInScreen(tmp)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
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
            if (virtualViewId == AccessibilityNodeProvider.HOST_VIEW_ID) return host.performAccessibilityAction(action, arguments)
            if (virtualViewId !in 0 until n) return false
            return when (action) {
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    if (focused == virtualViewId) {
                        false
                    } else {
                        val old = focused
                        focused = virtualViewId
                        if (old >= 0) send(old, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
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
                    if (!host.isEnabled) {
                        false
                    } else {
                        choose(virtualViewId)
                        send(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                        true
                    }
                }
                else -> false
            }
        }

        fun hover(i: Int) {
            if (i == hovered) return
            val old = hovered
            hovered = i
            if (i >= 0) send(i, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            if (old >= 0) send(old, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        }

        fun notifyChanged() {
            if (!enabled()) return
            for (i in 0 until n) send(i, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        }

        fun send(id: Int, type: Int) {
            if (!enabled()) return
            val host = host()
            val parent = host.parent ?: return
            @Suppress("DEPRECATION")
            val ev = AccessibilityEvent.obtain(type)
            ev.packageName = context.packageName
            ev.className = "android.widget.RadioButton"
            ev.contentDescription = labels.getOrNull(id)
            ev.isEnabled = host.isEnabled
            ev.isChecked = moods.getOrNull(id)?.level == selected
            ev.setSource(host, id)
            if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                ev.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED
            }
            parent.requestSendAccessibilityEvent(host, ev)
        }
    }

    override fun onDetachedFromWindow() {
        selAnim?.cancel()
        pressAnim?.cancel()
        shakeAnim?.cancel()
        for (i in 0 until n) {
            scale[i] = toScale[i]
            fade[i] = toFade[i]
            ring[i] = toRing[i]
        }
        press = 0f
        pressIndex = -1
        shakeX = 0f
        super.onDetachedFromWindow()
    }
}
