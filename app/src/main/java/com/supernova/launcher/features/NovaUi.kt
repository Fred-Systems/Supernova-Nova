package com.supernova.launcher.features

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.google.android.material.button.MaterialButton
import com.supernova.launcher.R
import kotlin.math.cos
import kotlin.math.sin

// Shared building blocks for the Nova screens, drawn in the launcher's own
// surfaces: the sheet card, the search pill, and its text sizes.
object NovaUi {

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    fun root(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16))
        val bg = styledColor(context, android.R.attr.colorBackground, 0xFF12141A.toInt())
        setBackgroundColor(bg)
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    fun styledColor(context: Context, attr: Int, fallback: Int): Int {
        val a = context.obtainStyledAttributes(intArrayOf(attr))
        val color = a.getColor(0, fallback)
        a.recycle()
        return color
    }

    fun primaryText(context: Context): Int = styledColor(context, android.R.attr.textColorPrimary, Color.WHITE)
    fun secondaryText(context: Context): Int = styledColor(context, android.R.attr.textColorSecondary, 0xFFB9BEC9.toInt())

    fun title(context: Context, text: String, size: Float = 20f): TextView = TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(primaryText(context))
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setPadding(0, 0, 0, dp(context, 6))
    }

    fun body(context: Context, text: String, size: Float = 14f, color: Int = secondaryText(context)): TextView =
        TextView(context).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            setPadding(0, dp(context, 2), 0, dp(context, 2))
        }

    fun button(context: Context, text: String, onClick: () -> Unit): Button =
        MaterialButton(context).apply {
            this.text = text
            isAllCaps = false
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4)) }
        }

    fun smallButton(context: Context, text: String, onClick: () -> Unit): Button =
        AppCompatButton(context).apply {
            this.text = text
            isAllCaps = false
            textSize = 12f
            setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3)) }
        }

    // A chip with a leading glyph, for the modern action rows.
    fun chip(context: Context, text: String, iconRes: Int = 0, onClick: () -> Unit): Button =
        AppCompatButton(context).apply {
            this.text = text
            isAllCaps = false
            textSize = 12f
            if (iconRes != 0) {
                setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawablePadding = dp(context, 6)
            }
            setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
            background = context.getDrawable(R.drawable.bg_nova_chip) ?: background
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3)) }
        }

    // A dark rounded card behind dialog content, so dialog fields (drawn
    // for the dark theme) stay readable on the light dialog window.
    fun darkCard(context: Context, view: View) {
        view.setBackgroundResource(R.drawable.bg_nova_dialog)
    }

    fun gradientHeader(context: Context, view: View) {
        view.setBackgroundResource(R.drawable.bg_nova_header)
    }

    fun input(context: Context, hint: String, multiline: Boolean = false): EditText =
        EditText(context).apply {
            this.hint = hint
            setSingleLine(!multiline)
            if (multiline) minLines = 5 else maxLines = 1
            gravity = if (multiline) Gravity.TOP else Gravity.CENTER_VERTICAL
            setTextColor(primaryText(context))
            setHintTextColor(secondaryText(context))
            setBackgroundResource(R.drawable.bg_search_card)
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(context, 6), 0, dp(context, 6)) }
        }

    fun row(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    fun scrollColumn(context: Context): android.widget.ScrollView {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        return android.widget.ScrollView(context).apply {
            addView(column)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            tag = column
        }
    }

    fun columnOf(scroll: android.widget.ScrollView): LinearLayout = scroll.getChildAt(0) as LinearLayout

    fun cardBackground(context: Context, view: View) {
        view.setBackgroundResource(R.drawable.bg_feed_card)
        val pad = dp(context, 12)
        view.setPadding(pad, pad, pad, pad)
    }
}

// The assistant's face: a soft orb with a ring that breathes while it works.
// Plain Canvas, no images to ship.
class NovaAvatarView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var name: String = "Nova"
        set(value) { field = value; invalidate() }
    var accentColor: Int = 0xFF7C8CFF.toInt()
        set(value) { field = value; invalidate() }
    var working: Boolean = false
        set(value) {
            field = value
            if (value) startPulse() else invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private val pulsing = object : Runnable {
        override fun run() {
            if (!working) return
            phase += 0.08f
            invalidate()
            postDelayed(this, 33)
        }
    }

    private fun startPulse() {
        removeCallbacks(pulsing)
        post(pulsing)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = resolveSize(NovaUi.dp(context, 56), widthMeasureSpec)
        setMeasuredDimension(size, size)
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)
        runCatching { drawAvatar(canvas) }.onFailure {
            // A drawing hiccup must never take the chat down with it.
            paint.style = Paint.Style.FILL
            paint.color = accentColor
            canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f * 0.8f, paint)
        }
    }

    private fun drawAvatar(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val base = minOf(w, h) / 2f
        val breathe = if (working) sin(phase * 2.0).toFloat() * base * 0.05f else 0f
        val r = base * 0.78f + breathe
        paint.style = Paint.Style.FILL
        paint.color = accentColor
        canvas.drawCircle(cx, cy, r, paint)
        // Inner highlight.
        paint.color = Color.WHITE
        paint.alpha = 70
        canvas.drawCircle(cx - r * 0.25f, cy - r * 0.3f, r * 0.45f, paint)
        paint.alpha = 255
        // Orbit ring.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = base * 0.06f
        paint.color = accentColor
        paint.alpha = 190
        val tilt = if (working) (phase * 30.0) % 360.0 else 24.0
        for (i in 0..2) {
            val angle = Math.toRadians(tilt + i * 120.0)
            val ox = cx + (cos(angle) * r * 1.18).toFloat()
            val oy = cy + (sin(angle) * r * 0.42).toFloat()
            canvas.drawCircle(ox, oy, base * 0.05f, paint)
        }
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = r * 0.85f
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "N"
        val fm = paint.fontMetrics
        canvas.drawText(initial, cx, cy - (fm.ascent + fm.descent) / 2f, paint)
        paint.style = Paint.Style.FILL
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)
        paint.color = Color.WHITE
        paint.alpha = 40
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        canvas.drawArc(rect, 0f, 360f, false, paint)
        paint.alpha = 255
    }
}
