package com.example.stress

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/** Small flat dark widget kit built on platform views only. */
class Ui(private val ctx: Context) {
    companion object {
        const val BG = 0xF2101318.toInt()
        const val CARD = 0xFF1A1F27.toInt()
        const val CHIP = 0xFF262D38.toInt()
        const val ACCENT = 0xFF4F8CFF.toInt()
        const val TEXT = 0xFFF2F4F8.toInt()
        const val MUTED = 0xFF98A2B3.toInt()
    }

    fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).roundToInt()

    fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    fun topRound(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        val r = dp(radius).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun ripple(color: Int, radius: Int) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(color, radius), null)

    fun text(t: String, size: Float = 14f, color: Int = TEXT, bold: Boolean = false) = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun column(pad: Int = 0) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }

    fun params(w: Int = MATCH_PARENT, h: Int = WRAP_CONTENT, weight: Float = 0f, top: Int = 0, left: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); leftMargin = dp(left) }

    fun button(t: String, primary: Boolean = false, onClick: () -> Unit) = text(t, 15f, TEXT, true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = ripple(if (primary) ACCENT else CHIP, 14)
        isClickable = true; isFocusable = true
        setOnClickListener { onClick() }
    }

    /** A rounded card with an optional title; add rows to the returned column. */
    fun card(parent: LinearLayout, title: String? = null): LinearLayout {
        val c = column(14).apply { background = round(CARD, 18) }
        if (title != null) c.addView(text(title, 12f, MUTED, true))
        parent.addView(c, params(top = 10))
        return c
    }

    fun switch(parent: LinearLayout, title: String, initial: Boolean, set: (Boolean) -> Unit) {
        parent.addView(Switch(ctx).apply {
            text = title; textSize = 15f; setTextColor(TEXT)
            minHeight = dp(46)
            isChecked = initial
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(ACCENT, MUTED))
            trackTintList = ColorStateList(states, intArrayOf(ACCENT, MUTED))
            setOnCheckedChangeListener { _, on -> set(on) }
        }, params())
    }

    /** Horizontally scrolling single-choice chips. */
    fun chips(parent: LinearLayout, title: String?, options: List<String>, initial: Int,
              allowed: (Int) -> Boolean = { true }, set: (Int) -> Unit) {
        if (title != null) parent.addView(text(title, 15f), params(top = 8))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val views = ArrayList<TextView>()
        fun paint(sel: Int) = views.forEachIndexed { i, v -> v.background = ripple(if (i == sel) ACCENT else CHIP, 20) }
        options.forEachIndexed { i, o ->
            val v = text(o, 14f).apply {
                gravity = Gravity.CENTER
                minHeight = dp(40); minWidth = dp(56)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                isClickable = true; isFocusable = true
                setOnClickListener { if (allowed(i)) { set(i); paint(i) } }
            }
            views.add(v)
            row.addView(v, params(WRAP_CONTENT, left = if (i == 0) 0 else 8))
        }
        paint(initial)
        parent.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }, params(top = 8))
    }

    /** Title on the left, current value on the right, slider below. */
    fun slider(parent: LinearLayout, title: String, max: Int, initial: Int, format: (Int) -> String,
               live: Boolean, commit: (Int) -> Unit) {
        val value = text(format(initial), 14f, ACCENT, true)
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(text(title, 15f), params(0, weight = 1f))
            addView(value, params(WRAP_CONTENT))
        }
        parent.addView(head, params(top = 8))
        parent.addView(SeekBar(ctx).apply {
            this.max = max; progress = initial
            minimumHeight = dp(40)
            thumbTintList = ColorStateList.valueOf(ACCENT)
            progressTintList = ColorStateList.valueOf(ACCENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    value.text = format(p)
                    if (live && fromUser) commit(p)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) { if (!live) commit(s.progress) }
            })
        }, params())
    }

    fun bar(fraction: Float): View = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000; progress = (fraction * 1000).roundToInt()
        progressTintList = ColorStateList.valueOf(ACCENT)
    }
}
