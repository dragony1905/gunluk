package com.dragony.gunluk.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.dragony.gunluk.data.GnlMood
import kotlin.math.max
import kotlin.math.min

/**
 * A round mood face: a gradient disc (mood.color at the top-left to mood.color2 at the
 * bottom-right) with a soft glass highlight, a faint light rim, and white eyes and mouth with
 * round caps. Everything is drawn from the size, so it is crisp at any size.
 *
 * 5 = closed happy eyes + open smile, 4 = smile, 3 = flat mouth, 2 = slight frown,
 * 1 = frown, worried brows and a small tear.
 *
 * Drawing runs on the UI thread only (the paints are shared).
 */
object GnlMoodFace {

    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val oval = RectF()
    private val unitMatrix = Matrix()

    /** Disc gradients in a 0..1 square; placed with a local matrix at draw time. */
    private val discShaders = arrayOfNulls<Shader>(5)

    /** Soft highlight near the top-left, also in a 0..1 square. */
    private val glossShader: Shader = RadialGradient(
        0.34f, 0.26f, 0.66f,
        intArrayOf(0x5CFFFFFF, 0x14FFFFFF, 0x00FFFFFF),
        floatArrayOf(0f, 0.6f, 1f),
        Shader.TileMode.CLAMP,
    )

    private fun discShader(m: GnlMood): Shader {
        val i = (m.level - 1).coerceIn(0, 4)
        discShaders[i]?.let { return it }
        val s = LinearGradient(0f, 0f, 1f, 1f, m.color, m.color2, Shader.TileMode.CLAMP)
        discShaders[i] = s
        return s
    }

    private fun white(alpha: Int, f: Float): Int =
        Color.argb((alpha * f).toInt().coerceIn(0, 255), 255, 255, 255)

    /** Draws the face for [mood] (1..5) centered in [bounds] (the smaller side is the diameter). */
    fun draw(canvas: Canvas, bounds: RectF, mood: Int, alpha: Int = 255) {
        val s = min(bounds.width(), bounds.height())
        val a = alpha.coerceIn(0, 255)
        if (s <= 0f || a == 0) return
        val m = GnlMood.of(mood)
        val r = s / 2f
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val left = cx - r
        val top = cy - r

        unitMatrix.setScale(s, s)
        unitMatrix.postTranslate(left, top)

        // Disc
        val disc = discShader(m)
        disc.setLocalMatrix(unitMatrix)
        discPaint.shader = disc
        discPaint.alpha = a
        canvas.drawCircle(cx, cy, r, discPaint)

        // Glass highlight
        glossShader.setLocalMatrix(unitMatrix)
        glossPaint.shader = glossShader
        glossPaint.alpha = a
        canvas.drawCircle(cx, cy, r, glossPaint)

        // Light rim
        val rimW = max(1f, s * 0.022f)
        rimPaint.strokeWidth = rimW
        rimPaint.color = white(a, 0.24f)
        canvas.drawCircle(cx, cy, r - rimW / 2f, rimPaint)

        // Features
        val ink = white(a, 0.97f)
        val sw = max(1f, s * 0.072f)
        linePaint.strokeWidth = sw
        linePaint.color = ink
        dotPaint.color = ink
        shapePaint.color = ink
        shapePaint.strokeWidth = sw * 0.55f

        fun x(u: Float): Float = cx + u * r
        fun y(u: Float): Float = cy + u * r

        val eyeX = 0.34f
        val eyeY = -0.15f
        val eyeR = 0.095f * r

        if (m.level == 5) {
            // Closed happy eyes: little upward arcs
            for (sx in floatArrayOf(-1f, 1f)) {
                path.reset()
                path.moveTo(x(sx * eyeX - 0.13f), y(eyeY + 0.05f))
                path.quadTo(x(sx * eyeX), y(eyeY - 0.13f), x(sx * eyeX + 0.13f), y(eyeY + 0.05f))
                canvas.drawPath(path, linePaint)
            }
        } else {
            val ey = if (m.level == 1) eyeY + 0.04f else eyeY
            canvas.drawCircle(x(-eyeX), y(ey), eyeR, dotPaint)
            canvas.drawCircle(x(eyeX), y(ey), eyeR, dotPaint)
        }

        if (m.level == 1) {
            // Worried brows: inner ends raised
            val browW = sw * 0.8f
            linePaint.strokeWidth = browW
            canvas.drawLine(x(-0.50f), y(-0.35f), x(-0.20f), y(-0.45f), linePaint)
            canvas.drawLine(x(0.50f), y(-0.35f), x(0.20f), y(-0.45f), linePaint)
            linePaint.strokeWidth = sw
        }

        // Mouth
        path.reset()
        when (m.level) {
            5 -> {
                path.moveTo(x(-0.36f), y(0.10f))
                path.cubicTo(x(-0.32f), y(0.54f), x(0.32f), y(0.54f), x(0.36f), y(0.10f))
                path.close()
                canvas.drawPath(path, shapePaint)
            }
            4 -> {
                path.moveTo(x(-0.30f), y(0.16f))
                path.quadTo(x(0f), y(0.46f), x(0.30f), y(0.16f))
                canvas.drawPath(path, linePaint)
            }
            3 -> {
                path.moveTo(x(-0.24f), y(0.27f))
                path.lineTo(x(0.24f), y(0.27f))
                canvas.drawPath(path, linePaint)
            }
            2 -> {
                path.moveTo(x(-0.26f), y(0.36f))
                path.quadTo(x(0f), y(0.18f), x(0.26f), y(0.36f))
                canvas.drawPath(path, linePaint)
            }
            else -> {
                path.moveTo(x(-0.30f), y(0.40f))
                path.quadTo(x(0f), y(0.10f), x(0.30f), y(0.40f))
                canvas.drawPath(path, linePaint)
            }
        }

        if (m.level == 1) {
            // A small tear under the left eye
            val tx = x(-0.40f)
            val ty = y(0.10f)
            val tr = 0.075f * r
            path.reset()
            path.moveTo(tx, ty - tr * 2.3f)
            path.quadTo(tx + tr * 1.05f, ty - tr * 0.7f, tx + tr, ty)
            oval.set(tx - tr, ty - tr, tx + tr, ty + tr)
            path.arcTo(oval, 0f, 180f, false)
            path.quadTo(tx - tr * 1.05f, ty - tr * 0.7f, tx, ty - tr * 2.3f)
            path.close()
            dotPaint.color = Color.argb((a * 0.92f).toInt().coerceIn(0, 255), 214, 238, 255)
            canvas.drawPath(path, dotPaint)
            dotPaint.color = ink
        }
    }

    /** A drawable of the face; intrinsic size 40dp, scales to its bounds. */
    fun drawable(ctx: Context, mood: Int): Drawable = FaceDrawable(mood, ctx.gnlDp(40))

    private class FaceDrawable(private val mood: Int, private val size: Int) : Drawable() {
        private var alphaValue = 255
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            rect.set(bounds)
            GnlMoodFace.draw(canvas, rect, mood, alphaValue)
        }

        override fun setAlpha(alpha: Int) {
            alphaValue = alpha.coerceIn(0, 255)
            invalidateSelf()
        }

        override fun getAlpha(): Int = alphaValue

        override fun setColorFilter(colorFilter: ColorFilter?) {
            // The face keeps its mood colors.
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun getIntrinsicWidth(): Int = size

        override fun getIntrinsicHeight(): Int = size
    }
}
