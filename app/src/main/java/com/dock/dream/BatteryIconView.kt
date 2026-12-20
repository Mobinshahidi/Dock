package com.dock.dream

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Small battery glyph for the clock page's date row (R9-2).
 *
 * Flat, one colour, no glow: a rounded outline with a level fill and the
 * positive nub, plus a bolt while charging — the same restrained shape the
 * settings preview gets from the symbol font. Colour comes from the battery
 * colour setting so the icon and the percentage always agree.
 */
class BatteryIconView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** 0..100 */
    var level: Int = 100
        set(value) {
            val v = value.coerceIn(0, 100)
            if (field != v) {
                field = v
                invalidate()
            }
        }

    var charging: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var iconColor: Int = Color.WHITE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density

    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val stroke = 1.4f * density
        val tipGap = 1.2f * density
        val tipW = 1.6f * density
        val radius = h * 0.28f

        outline.color = iconColor
        outline.alpha = 200
        fillPaint.color = iconColor
        fillPaint.alpha = 210
        boltPaint.color = if (isLight(iconColor)) Color.BLACK else Color.WHITE
        boltPaint.alpha = 235

        val bodyRight = w - tipW - tipGap
        val body = RectF(stroke / 2f, stroke / 2f, bodyRight - stroke / 2f, h - stroke / 2f)

        // Level fill, inset so the outline never sits on top of it.
        val inset = stroke * 1.5f
        val inner = RectF(
            body.left + inset,
            body.top + inset,
            body.right - inset,
            body.bottom - inset,
        )
        val fillRight = inner.left + inner.width() * level / 100f
        if (fillRight > inner.left + radius * 0.4f) {
            canvas.drawRoundRect(
                inner.left,
                inner.top,
                fillRight,
                inner.bottom,
                radius * 0.6f,
                radius * 0.6f,
                fillPaint,
            )
        }

        canvas.drawRoundRect(body, radius, radius, outline)

        // Positive nub on the right.
        val tipLeft = bodyRight + tipGap
        canvas.drawRoundRect(
            tipLeft,
            h * 0.3f,
            tipLeft + tipW,
            h * 0.7f,
            tipW / 2f,
            tipW / 2f,
            fillPaint,
        )

        if (charging) drawBolt(canvas, inner)
    }

    /** Simple lightning bolt, fitted inside the level area. */
    private fun drawBolt(canvas: Canvas, area: RectF) {
        val cx = (area.left + area.right) / 2f
        val cy = (area.top + area.bottom) / 2f
        val hh = area.height() * 0.62f
        val hw = hh * 0.5f
        val path = android.graphics.Path().apply {
            moveTo(cx + hw * 0.45f, cy - hh / 2f)
            lineTo(cx - hw * 0.55f, cy + hh * 0.08f)
            lineTo(cx - hw * 0.02f, cy + hh * 0.08f)
            lineTo(cx - hw * 0.45f, cy + hh / 2f)
            lineTo(cx + hw * 0.55f, cy - hh * 0.08f)
            lineTo(cx + hw * 0.02f, cy - hh * 0.08f)
            close()
        }
        canvas.drawPath(path, boltPaint)
    }

    private fun isLight(color: Int): Boolean {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000 > 150
    }
}
