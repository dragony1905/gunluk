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
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlMood
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Mood distribution: five rows, best first. Each row has a small face, a rounded bar in the
 * mood's gradient over a faint track (longest bar = most used mood), and the count and percent
 * on the right. The bars grow in one after another.
 */
class GnlMoodBars @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val moods: List<GnlMood> = GnlMood.bestFirst
    private var counts = IntArray(5)

    private var progress = 1f
    private var anim: ValueAnimator? = null
    private var pendingAnimate = false

    private val rowH = context.gnlDpf(28f)
    private val rowGap = context.gnlDpf(10f)
    private val faceSize = context.gnlDpf(24f)
    private val barH = context.gnlDpf(10f)
    private val gapFaceBar = context.gnlDpf(12f)
    private val gapBarText = context.gnlDpf(12f)
    private val gapCountPct = context.gnlDpf(8f)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = context.gnlColor(R.attr.gnl_trackFill, 0x14000000)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
    private val countPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.gnlFont(R.font.inter_semibold)
        textSize = context.gnlSpf(14f)
        color = context.gnlColor(R.attr.gnl_textPrimary, Color.BLACK)
        textAlign = Paint.Align.RIGHT
        fontFeatureSettings = "tnum"
    }
    private val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.gnlFont(R.font.inter_medium)
        textSize = context.gnlSpf(13f)
        color = context.gnlColor(R.attr.gnl_textMuted, Color.GRAY)
        textAlign = Paint.Align.RIGHT
        fontFeatureSettings = "tnum"
    }

    /** Horizontal mood gradients in a 0..1 box, stretched over each bar at draw time. */
    private val shaders: Array<Shader> = Array<Shader>(moods.size) { i ->
        LinearGradient(0f, 0f, 1f, 0f, moods[i].color, moods[i].color2, Shader.TileMode.CLAMP)
    }
    private val matrix = Matrix()
    private val rect = RectF()

    /** index 0 = mood 1 … index 4 = mood 5. */
    fun setCounts(counts: IntArray) {
        val c = IntArray(5)
        for (i in 0 until 5) c[i] = counts.getOrNull(i)?.coerceAtLeast(0) ?: 0
        this.counts = c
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

    /** Staggered, eased progress for one row. */
    private fun rowProgress(row: Int): Float {
        val t = ((progress * 1.4f) - row * 0.1f).coerceIn(0f, 1f)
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
        val h = paddingTop + paddingBottom + moods.size * rowH + (moods.size - 1) * rowGap
        setMeasuredDimension(w, resolveSize(ceil(h).toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        // Data set while the page was hidden (no size yet): start once it is really drawn.
        if (pendingAnimate && isAttachedToWindow && width > 0) {
            pendingAnimate = false
            post { startGrow() }
        }
        super.onDraw(canvas)
        val total = counts.sum()
        val maxC = counts.maxOrNull() ?: 0
        val countW = max(countPaint.measureText(maxC.toString()), countPaint.measureText("00"))
        val pctW = pctPaint.measureText(pctText(100))
        val right = (width - paddingRight).toFloat()
        val barLeft = paddingLeft + faceSize + gapFaceBar
        val barRight = right - pctW - gapCountPct - countW - gapBarText
        val trackW = barRight - barLeft

        moods.forEachIndexed { row, mood ->
            val c = counts[(mood.level - 1).coerceIn(0, 4)]
            val top = paddingTop + row * (rowH + rowGap)
            val cy = top + rowH / 2f

            rect.set(paddingLeft.toFloat(), cy - faceSize / 2f, paddingLeft + faceSize, cy + faceSize / 2f)
            GnlMoodFace.draw(canvas, rect, mood.level)

            if (trackW > 0f) {
                rect.set(barLeft, cy - barH / 2f, barRight, cy + barH / 2f)
                canvas.drawRoundRect(rect, barH / 2f, barH / 2f, trackPaint)

                val p = rowProgress(row)
                if (c > 0 && maxC > 0 && p > 0f) {
                    var fw = trackW * (c.toFloat() / maxC) * p
                    fw = max(fw, barH * p)
                    if (fw > 0.5f) {
                        matrix.setScale(fw, 1f)
                        matrix.postTranslate(barLeft, 0f)
                        val sh = shaders[row]
                        sh.setLocalMatrix(matrix)
                        barPaint.shader = sh
                        rect.set(barLeft, cy - barH / 2f, barLeft + fw, cy + barH / 2f)
                        canvas.drawRoundRect(rect, barH / 2f, barH / 2f, barPaint)
                    }
                }
            }

            val cfm = countPaint.fontMetrics
            val baseline = cy - (cfm.ascent + cfm.descent) / 2f
            canvas.drawText(c.toString(), barRight + gapBarText + countW, baseline, countPaint)
            val pct = if (total > 0) (c * 100f / total).roundToInt() else 0
            canvas.drawText(pctText(pct), right, baseline, pctPaint)
        }
    }

    private fun pctText(p: Int): String = context.getString(R.string.gnl_view_percent, p)

    private fun updateDescription() {
        val total = counts.sum()
        val rows = moods.joinToString("; ") { mood ->
            val c = counts[(mood.level - 1).coerceIn(0, 4)]
            val pct = if (total > 0) (c * 100f / total).roundToInt() else 0
            context.getString(R.string.gnl_view_bars_row, context.getString(mood.label), c, pct)
        }
        contentDescription = context.getString(R.string.gnl_view_bars_desc, rows)
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        updateDescription()
    }
}
