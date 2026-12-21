package com.example.stress

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** FPS over time. [capacity] is the number of points across the full width. */
class GraphView(ctx: Context, private val capacity: Int) : View(ctx) {
    var values: FloatArray = FloatArray(0)
        set(v) { field = v; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        draw(canvas, paint, values, capacity, 0f, 0f, width.toFloat(), height.toFloat(), 11f * d)
    }

    companion object {
        /** Also used for the shared image. The vertical axis starts at zero, so drops are not exaggerated. */
        fun draw(c: Canvas, p: Paint, v: FloatArray, capacity: Int,
                 left: Float, top: Float, w: Float, h: Float, textPx: Float) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = textPx * .08f
            p.color = 0xFF2E3644.toInt()
            for (i in 0..2) c.drawLine(left, top + h * i / 2f, left + w, top + h * i / 2f, p)
            val max = v.maxOrNull() ?: return
            if (max <= 0f) return
            val scale = max * 1.15f
            val step = w / maxOf(capacity - 1, 1)
            fun y(f: Float) = top + h - f / scale * h
            p.color = Ui.ACCENT
            p.strokeWidth = textPx * .2f
            for (i in 1 until v.size) c.drawLine(left + (i - 1) * step, y(v[i - 1]), left + i * step, y(v[i]), p)
            p.style = Paint.Style.FILL
            p.color = Ui.MUTED
            p.textSize = textPx
            c.drawText("макс %.0f  мин %.0f".format(java.util.Locale.US, max, v.minOrNull()), left, top + textPx, p)
        }
    }
}
