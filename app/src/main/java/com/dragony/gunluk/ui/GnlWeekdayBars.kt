package com.dragony.gunluk.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlMood
import java.time.DayOfWeek
import java.time.format.TextStyle
import kotlin.math.max
import kotlin.math.min

/**
 * Average mood per weekday: seven rounded vertical bars (Mon..Sun), height by the average
 * (1..5), colored with the mood color for that average. Days without entries show a faint
 * stub. Weekday labels sit under the bars; the best day's label is in the accent color.
 * The bars grow in one after another.
 */
class GnlWeekdayBars @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var values: List<Float?> = emptyList()
    private var labels: List<String> = emptyList()
    private var best = -1
    private var shaders: Array<Shader?> = emptyArray()

    private var progress = 1f
    private var anim: ValueAnimator? = null
    private var pendingAnimate = false

    private val valueH = context.gnlDpf(18f)
    private val labelH = context.gnlDpf(24f)
    private val maxBarW = context.gnlDpf(26f)

    private val accent = context.gnlColor(R.attr.gnl_accent, Color.BLUE)
    private val muted = context.gnlColor(R.attr.gnl_textMuted, Color.GRAY)

    private val stubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = context.gnlColor(R.attr.gnl_trackFill, 0x14000000)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.gnlFont(R.font.inter_medium)
        textSize = context.gnlSpf(12f)
        textAlign = Paint.Align.CENTER
        color = muted
    }
    private val bestPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.gnlFont(R.font.inter_semibold)
        textSize = context.gnlSpf(12f)
        textAlign = Paint.Align.CENTER
        color = accent
    }
    private val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.gnlFont(R.font.inter_medium)
        textSize = context.gnlSpf(11f)
        textAlign = Paint.Align.CENTER
        color = muted
        fontFeatureSettings = "tnum"
    }
    private val matrix = Matrix()
    private val rect = RectF()

    /** [values]: Mon..Sun averages (null = no entry); [labels]: names under the bars. */
    fun setValues(values: List<Float?>, labels: List<String>) {
        this.values = ArrayList(values)
        this.labels = ArrayList(labels)
        var bi = -1
        var bv = Float.NEGATIVE_INFINITY
        values.forEachIndexed { i, v -> if (v != null && v > bv) { bv = v; bi = i } }
        best = bi
        // Vertical gradient per bar in a 0..1 box: a little lighter at the top.
        shaders = Array<Shader?>(values.size) { i ->
            val v = values[i]
            if (v == null) {
                null
            } else {
                val c = GnlMood.colorFor(v)
                LinearGradient(0f, 0f, 0f, 1f, GnlMood.blend(c, Color.WHITE, 0.22f), c, Shader.TileMode.CLAMP)
            }
        }
        updateDescription()
        anim?.cancel()
        if (isAttachedToWindow && width > 0) {
            pendingAnimate = false
            startGrow()
        } else {
            pendingAnimate = true
            progress = 0f
        }
        invalidate()
    }

    private fun startGrow() {
        anim?.cancel()
        progress = 0f
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000L
            interpolator = LinearInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun colProgress(i: Int): Float {
        val t = ((progress * 1.5f) - i * 0.07f).coerceIn(0f, 1f)
        val inv = 1f - t
        return 1f - inv * inv * inv
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (pendingAnimate && width > 0) {
            pendingAnimate = false
            startGrow()
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        if (!pendingAnimate) progress = 1f
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(context.gnlDp(300), widthMeasureSpec)
        val h = resolveSize(context.gnlDp(150), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        // Data set while the page was hidden (no size yet): start once it is really drawn.
        if (pendingAnimate && isAttachedToWindow && width > 0) {
            pendingAnimate = false
            post { startGrow() }
        }
        super.onDraw(canvas)
        val n = max(values.size, labels.size)
        if (n == 0) return
        val contentW = (width - paddingLeft - paddingRight).toFloat()
        if (contentW <= 0f) return
        val colW = contentW / n
        val barW = min(colW * 0.5f, maxBarW)
        val plotTop = paddingTop + valueH
        val plotBottom = height - paddingBottom - labelH
        val plotH = plotBottom - plotTop
        if (plotH <= 0f) return

        val lfm = labelPaint.fontMetrics
        val labelBase = plotBottom + labelH / 2f - (lfm.ascent + lfm.descent) / 2f + context.gnlDpf(2f)
        val vfm = valuePaint.fontMetrics

        for (i in 0 until n) {
            val cx = paddingLeft + colW * (i + 0.5f)
            val v = values.getOrNull(i)
            val p = colProgress(i)
            if (v != null) {
                val frac = 0.14f + 0.86f * ((v.coerceIn(1f, 5f) - 1f) / 4f)
                val bh = max(plotH * frac * p, barW * p.coerceAtLeast(0.001f))
                val top = plotBottom - bh
                rect.set(cx - barW / 2f, top, cx + barW / 2f, plotBottom)
                val sh = shaders.getOrNull(i)
                if (sh != null && bh > 0.5f) {
                    matrix.setScale(1f, bh)
                    matrix.postTranslate(0f, top)
                    sh.setLocalMatrix(matrix)
                    barPaint.shader = sh
                    val r = min(barW / 2f, bh / 2f)
                    canvas.drawRoundRect(rect, r, r, barPaint)
                }
                if (p > 0.05f) {
                    valuePaint.color = gnlAlpha(muted, Color.alpha(muted) / 255f * p)
                    val text = GnlText.oneDecimal(context, v)
                    canvas.drawText(text, cx, top - context.gnlDpf(5f) - vfm.descent, valuePaint)
                }
            } else {
                val stubH = barW * 0.9f
                rect.set(cx - barW / 2f, plotBottom - stubH, cx + barW / 2f, plotBottom)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, stubPaint)
            }

            val label = labels.getOrNull(i) ?: continue
            val lp = if (i == best) bestPaint else labelPaint
            val shown = TextUtils.ellipsize(label, lp, colW - context.gnlDpf(2f), TextUtils.TruncateAt.END)
            canvas.drawText(shown, 0, shown.length, cx, labelBase, lp)
        }
    }

    private fun updateDescription() {
        val loc = GnlText.locale(context)
        val days = DayOfWeek.values()
        val rows = values.indices.joinToString("; ") { i ->
            val name = if (values.size == 7) days[i].getDisplayName(TextStyle.FULL, loc) else labels.getOrNull(i) ?: ""
            val v = values[i]
            val what = if (v == null) {
                context.getString(R.string.gnl_view_weekday_none)
            } else {
                GnlText.oneDecimal(context, v) + " " + context.getString(GnlMood.ofAverage(v).label)
            }
            context.getString(R.string.gnl_view_weekday_row, name, what)
        }
        contentDescription = context.getString(R.string.gnl_view_weekday_desc, rows)
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        updateDescription()
    }
}
