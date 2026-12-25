package com.dragony.gunluk.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlMood
import java.time.LocalDate
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Mood over time: a smooth (monotone cubic) line through the day averages with a vertical
 * mood-color gradient (GREAT at the top to AWFUL at the bottom), a soft fill under it, dots at
 * the points, five faint guide lines with tiny faces on the left and 3-4 date labels at the
 * bottom. Days without entries are skipped (the line joins the existing points).
 * The line is revealed from left to right when new data comes in.
 */
class GnlMoodChart @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var points: List<Pair<LocalDate, Float?>> = emptyList()

    // Only the days that have a value: x, y in pixels and the value.
    private var px = FloatArray(0)
    private var py = FloatArray(0)
    private var pv = FloatArray(0)
    private var count = 0

    private val plot = RectF()
    private val linePath = Path()
    private val fillPath = Path()
    private var geometryDirty = true

    private class XLabel(val text: String, val x: Float, val align: Paint.Align, val left: Float, val right: Float)
    private val xLabels = ArrayList<XLabel>()

    private var reveal = 1f
    private var revealAnim: ValueAnimator? = null
    private var pendingAnimate = false

    private val faceSize = context.gnlDpf(16f)
    private val axisGap = context.gnlDpf(10f)
    private val labelH = context.gnlDpf(20f)
    private val faceRect = RectF()

    private val muted = context.gnlColor(R.attr.gnl_textMuted, Color.GRAY)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.gnlDpf(1f)
        color = context.gnlColor(R.attr.gnl_trackFill, 0x14000000)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.gnlDpf(2.6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
    private val dotOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = context.gnlColor(R.attr.gnl_thumbFill, Color.WHITE)
    }
    private val dotInner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.gnlFont(R.font.inter_medium)
        textSize = context.gnlSpf(11f)
        color = muted
        fontFeatureSettings = "tnum"
    }
    private val emptyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.gnlFont(R.font.inter_semibold)
        textSize = context.gnlSpf(20f)
        textAlign = Paint.Align.CENTER
        color = muted
    }

    /** Sets the days to show (one entry per day, null = no entry). */
    fun setSeries(points: List<Pair<LocalDate, Float?>>, animate: Boolean = true) {
        this.points = ArrayList(points)
        geometryDirty = true
        updateDescription()
        revealAnim?.cancel()
        if (!animate) {
            pendingAnimate = false
            reveal = 1f
        } else if (isAttachedToWindow && width > 0) {
            pendingAnimate = false
            startReveal()
        } else {
            pendingAnimate = true
            reveal = 0f
        }
        invalidate()
    }

    private fun startReveal() {
        revealAnim?.cancel()
        reveal = 0f
        revealAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                reveal = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (pendingAnimate && width > 0) {
            pendingAnimate = false
            startReveal()
        }
    }

    override fun onDetachedFromWindow() {
        revealAnim?.cancel()
        if (!pendingAnimate) reveal = 1f
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(context.gnlDp(320), widthMeasureSpec)
        val h = resolveSize(context.gnlDp(200), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        geometryDirty = true
    }

    /* ---------------- Geometry ---------------- */

    private fun yOf(v: Float): Float = plot.top + (5f - v.coerceIn(1f, 5f)) / 4f * plot.height()

    private fun rebuild() {
        geometryDirty = false
        val w = width.toFloat()
        val h = height.toFloat()
        plot.set(
            paddingLeft + faceSize + axisGap,
            paddingTop + faceSize / 2f + context.gnlDpf(2f),
            w - paddingRight - context.gnlDpf(8f),
            h - paddingBottom - labelH - context.gnlDpf(6f),
        )
        if (plot.width() <= 0f || plot.height() <= 0f) {
            count = 0
            linePath.reset()
            fillPath.reset()
            xLabels.clear()
            return
        }

        val n = points.size
        val step = if (n > 1) plot.width() / (n - 1) else 0f
        fun xOf(i: Int): Float = if (n <= 1) plot.centerX() else plot.left + i * step

        val values = ArrayList<Int>()
        points.forEachIndexed { i, p -> if (p.second != null) values += i }
        count = values.size
        px = FloatArray(count)
        py = FloatArray(count)
        pv = FloatArray(count)
        values.forEachIndexed { k, i ->
            val v = (points[i].second ?: 3f).coerceIn(1f, 5f)
            px[k] = xOf(i)
            py[k] = yOf(v)
            pv[k] = v
        }

        buildPaths()

        // Shaders: GREAT at the top guide to AWFUL at the bottom guide.
        val top = yOf(5f)
        val bottom = yOf(1f)
        linePaint.shader = LinearGradient(
            0f, top, 0f, bottom,
            intArrayOf(GnlMood.GREAT.color, GnlMood.GOOD.color, GnlMood.OKAY.color, GnlMood.BAD.color, GnlMood.AWFUL.color),
            null,
            Shader.TileMode.CLAMP,
        )
        fillPaint.shader = LinearGradient(
            0f, top, 0f, bottom,
            intArrayOf(
                gnlAlpha(GnlMood.GREAT.color, 0.26f),
                gnlAlpha(GnlMood.OKAY.color, 0.12f),
                gnlAlpha(GnlMood.AWFUL.color, 0.0f),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )

        buildXLabels(n) { xOf(it) }
    }

    /** Fritsch–Carlson monotone cubic: smooth, and never swings past the points. */
    private fun buildPaths() {
        linePath.reset()
        fillPath.reset()
        if (count < 2) return
        val k = count
        val d = FloatArray(k - 1)
        for (i in 0 until k - 1) {
            val dx = px[i + 1] - px[i]
            d[i] = if (dx == 0f) 0f else (py[i + 1] - py[i]) / dx
        }
        val m = FloatArray(k)
        m[0] = d[0]
        m[k - 1] = d[k - 2]
        for (i in 1 until k - 1) {
            m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
        }
        for (i in 0 until k - 1) {
            if (d[i] == 0f) {
                m[i] = 0f
                m[i + 1] = 0f
            } else {
                val a = m[i] / d[i]
                val b = m[i + 1] / d[i]
                val s = a * a + b * b
                if (s > 9f) {
                    val t = 3f / sqrt(s)
                    m[i] = t * a * d[i]
                    m[i + 1] = t * b * d[i]
                }
            }
        }
        linePath.moveTo(px[0], py[0])
        for (i in 0 until k - 1) {
            val h = (px[i + 1] - px[i]) / 3f
            linePath.cubicTo(
                px[i] + h, py[i] + m[i] * h,
                px[i + 1] - h, py[i + 1] - m[i + 1] * h,
                px[i + 1], py[i + 1],
            )
        }
        fillPath.set(linePath)
        fillPath.lineTo(px[k - 1], plot.bottom)
        fillPath.lineTo(px[0], plot.bottom)
        fillPath.close()
    }

    private fun buildXLabels(n: Int, xOf: (Int) -> Float) {
        xLabels.clear()
        if (n == 0) return
        if (n == 1) {
            xLabels += XLabel(GnlText.shortDate(context, points[0].first), xOf(0), Paint.Align.CENTER, 0f, 0f)
            return
        }
        val idx = ArrayList<Int>()
        if (n <= 4) {
            for (i in 0 until n) idx += i
        } else {
            for (j in 0..3) {
                val i = (j * (n - 1) / 3f).roundToInt().coerceIn(0, n - 1)
                if (idx.isEmpty() || idx.last() != i) idx += i
            }
        }
        val cands = idx.mapIndexed { pos, i ->
            val text = GnlText.shortDate(context, points[i].first)
            val tw = labelPaint.measureText(text)
            val x = xOf(i)
            val align = when (pos) {
                0 -> Paint.Align.LEFT
                idx.size - 1 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            val left = when (align) {
                Paint.Align.LEFT -> x
                Paint.Align.RIGHT -> x - tw
                else -> x - tw / 2f
            }
            XLabel(text, x, align, left, left + tw)
        }
        val gap = context.gnlDpf(10f)
        val first = cands.first()
        val last = cands.last()
        xLabels += first
        var prevRight = first.right
        for (pos in 1 until cands.size - 1) {
            val c = cands[pos]
            if (c.left >= prevRight + gap && c.right <= last.left - gap) {
                xLabels += c
                prevRight = c.right
            }
        }
        if (last.left >= first.right + gap) xLabels += last
    }

    /* ---------------- Drawing ---------------- */

    override fun onDraw(canvas: Canvas) {
        // Data set while the page was hidden (no size yet): start once it is really drawn.
        if (pendingAnimate && isAttachedToWindow && width > 0) {
            pendingAnimate = false
            post { startReveal() }
        }
        super.onDraw(canvas)
        if (geometryDirty) rebuild()
        if (plot.width() <= 0f || plot.height() <= 0f) return

        // Guides with tiny faces
        val faceX = paddingLeft + faceSize / 2f
        for (v in 1..5) {
            val y = yOf(v.toFloat())
            canvas.drawLine(plot.left - context.gnlDpf(2f), y, plot.right, y, gridPaint)
            faceRect.set(faceX - faceSize / 2f, y - faceSize / 2f, faceX + faceSize / 2f, y + faceSize / 2f)
            GnlMoodFace.draw(canvas, faceRect, v, 235)
        }

        // X labels
        val fm = labelPaint.fontMetrics
        val ly = height - paddingBottom - labelH / 2f - (fm.ascent + fm.descent) / 2f
        for (l in xLabels) {
            labelPaint.textAlign = l.align
            canvas.drawText(l.text, l.x, ly, labelPaint)
        }

        if (count == 0) {
            val efm = emptyPaint.fontMetrics
            canvas.drawText("\u2014", plot.centerX(), plot.centerY() - (efm.ascent + efm.descent) / 2f, emptyPaint)
            return
        }

        val pad = context.gnlDpf(8f)
        val edge = plot.left - pad + (plot.width() + 2 * pad) * reveal

        if (count >= 2) {
            canvas.save()
            canvas.clipRect(plot.left - pad, 0f, edge, height.toFloat())
            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(linePath, linePaint)
            canvas.restore()
        }

        // Dots pop in as the line reaches them
        val many = count > 40
        val outerR = if (many) context.gnlDpf(2.6f) else context.gnlDpf(4.6f)
        val innerR = if (many) context.gnlDpf(1.8f) else context.gnlDpf(3.0f)
        val popLen = context.gnlDpf(24f)
        for (k in 0 until count) {
            val p = if (count == 1) reveal else ((edge - px[k]) / popLen + 0.2f).coerceIn(0f, 1f)
            if (p <= 0f) continue
            val sc = if (p < 1f) min(1f, p * 1.15f) else 1f
            canvas.drawCircle(px[k], py[k], outerR * sc, dotOuter)
            dotInner.color = GnlMood.colorFor(pv[k])
            canvas.drawCircle(px[k], py[k], innerR * sc, dotInner)
        }
    }

    /* ---------------- Accessibility ---------------- */

    private fun updateDescription() {
        val vals = points.mapNotNull { it.second }
        contentDescription = if (vals.isEmpty()) {
            context.getString(R.string.gnl_view_chart_empty)
        } else {
            val avg = vals.average().toFloat()
            context.getString(
                R.string.gnl_view_chart_desc,
                vals.size,
                GnlText.oneDecimal(context, avg),
                context.getString(GnlMood.ofAverage(avg).label),
            )
        }
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        updateDescription()
    }
}
