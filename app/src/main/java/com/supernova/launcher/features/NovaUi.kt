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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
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

    // Buttons are plain TextViews with drawn backgrounds: AppCompat and
    // Material buttons throw "requires Theme.AppCompat/MaterialComponents"
    // when created inside dialog windows, which killed every Nova dialog.
    fun button(context: Context, text: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(android.graphics.Color.WHITE)
            background = context.getDrawable(R.drawable.bg_nova_primary)
            setPadding(dp(context, 18), dp(context, 11), dp(context, 18), dp(context, 11))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4)) }
        }

    fun smallButton(context: Context, text: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(primaryText(context))
            background = context.getDrawable(R.drawable.bg_nova_chip)
            setPadding(dp(context, 12), dp(context, 7), dp(context, 12), dp(context, 7))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3)) }
        }

    // A chip with a leading glyph, for the modern action rows.
    fun chip(context: Context, text: String, iconRes: Int = 0, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 12f
            setTextColor(primaryText(context))
            if (iconRes != 0) {
                setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawablePadding = dp(context, 6)
            }
            background = context.getDrawable(R.drawable.bg_nova_chip)
            setPadding(dp(context, 12), dp(context, 7), dp(context, 12), dp(context, 7))
            isClickable = true
            isFocusable = true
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

    // -- Dialogs ---------------------------------------------------------------
    // Plain framework Dialogs holding views Nova draws itself: no AppCompat
    // or Material widget is created, so no dialog can fail on a theme
    // attribute ("requires your app theme to be Theme.AppCompat"). A dialog
    // that cannot show says so instead of taking the screen down.

    fun dialog(
        context: Context,
        title: String,
        content: View,
        onClose: (() -> Unit)? = null
    ): android.app.Dialog {
        val dialog = android.app.Dialog(context)
        val metrics = context.resources.displayMetrics
        val pad = dp(context, 18)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_nova_dialog)
            setPadding(pad, pad, pad, dp(context, 10))
        }
        val titleView = title(context, title)
        column.addView(titleView)
        val scroll = android.widget.ScrollView(context).apply { addView(content) }
        column.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        val close = smallButton(context, "Close") { dialog.dismiss() }
        column.addView(close)
        dialog.setContentView(column)
        val width = metrics.widthPixels - dp(context, 24)
        dialog.window?.let { window ->
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window.setLayout(width, (metrics.heightPixels * 0.78f).toInt())
            window.setGravity(Gravity.CENTER)
        }
        // A short menu shouldn't sit in a tall empty window: once laid out,
        // the window shrinks to what the content needs (capped above).
        column.post {
            val maxH = (metrics.heightPixels * 0.78f).toInt()
            val natural = pad + titleView.height + content.height +
                close.height + close.layoutParams.let { (it as? LinearLayout.LayoutParams)?.topMargin ?: 0 } +
                dp(context, 10)
            dialog.window?.setLayout(width, natural.coerceIn(dp(context, 140), maxH))
        }
        if (onClose != null) dialog.setOnDismissListener { onClose() }
        runCatching { dialog.show() }.onFailure {
            android.widget.Toast.makeText(
                context, "Could not open $title: ${it.message ?: ""}", android.widget.Toast.LENGTH_LONG
            ).show()
        }
        return dialog
    }

    fun menu(context: Context, title: String, items: List<String>, onPick: (Int) -> Unit): android.app.Dialog {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: android.app.Dialog
        items.forEachIndexed { index, item ->
            column.addView(TextView(context).apply {
                text = item
                textSize = 15f
                setTextColor(primaryText(context))
                setPadding(dp(context, 6), dp(context, 12), dp(context, 6), dp(context, 12))
                isClickable = true
                setOnClickListener {
                    dialog.dismiss()
                    onPick(index)
                }
            })
        }
        dialog = dialog(context, title, column)
        return dialog
    }

    fun confirm(
        context: Context,
        title: String,
        message: String,
        positive: String,
        onYes: () -> Unit
    ): android.app.Dialog {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(body(context, message, 14f, primaryText(context)))
        lateinit var dialog: android.app.Dialog
        val buttons = row(context)
        buttons.addView(smallButton(context, positive) {
            dialog.dismiss()
            onYes()
        })
        buttons.addView(smallButton(context, "Cancel") { dialog.dismiss() })
        column.addView(buttons)
        dialog = dialog(context, title, column)
        return dialog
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
            startPulse()
            invalidate()
        }

    // ORB, ROBOT, SPARK or GHOST (FeatureStore.avatarStyle).
    var style: String = "ORB"
        set(value) { field = value; invalidate() }

    // Tap-to-jump: a little hop whenever the avatar is tapped.
    private var jumpPhase: Float = -1f

    fun jump() {
        jumpPhase = 0f
        startPulse()
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private val pulsing = object : Runnable {
        override fun run() {
            phase += if (working) 0.08f else 0.03f
            if (jumpPhase >= 0f) {
                jumpPhase += 0.09f
                if (jumpPhase >= 1f) jumpPhase = -1f
            }
            invalidate()
            postDelayed(this, 33)
        }
    }

    init {
        post(pulsing)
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
        when (style.uppercase()) {
            "ROBOT" -> drawRobot(canvas)
            "SPARK" -> drawSpark(canvas)
            "GHOST" -> drawGhost(canvas)
            else -> drawOrb(canvas)
        }
    }

    private fun jumpOffset(base: Float): Float =
        if (jumpPhase in 0f..1f) -sin(jumpPhase * Math.PI.toFloat()) * base * 0.22f else 0f

    private fun drawOrb(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f + jumpOffset(minOf(w, h) / 2f)
        val base = minOf(w, h) / 2f
        val breathe = sin(phase * (if (working) 2.0 else 0.7)).toFloat() * base * 0.05f
        val r = base * 0.78f + breathe
        paint.style = Paint.Style.FILL
        paint.color = accentColor
        canvas.drawCircle(cx, cy, r, paint)
        paint.color = Color.WHITE
        paint.alpha = 70
        canvas.drawCircle(cx - r * 0.25f, cy - r * 0.3f, r * 0.45f, paint)
        paint.alpha = 255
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
    }

    private fun drawRobot(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f
        val base = minOf(w, h) / 2f
        val bob = (if (working) sin(phase * 3.0).toFloat() * base * 0.06f else sin(phase).toFloat() * base * 0.02f) +
            jumpOffset(base)
        val cy = h / 2f + bob
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = base * 0.07f
        paint.color = accentColor
        // Antenna with a wiggling ball while working.
        val wiggle = if (working) sin(phase * 6.0).toFloat() * base * 0.16f else 0f
        canvas.drawLine(cx, cy - base * 0.72f, cx + wiggle, cy - base * 0.95f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx + wiggle, cy - base * 0.98f, base * 0.11f, paint)
        // Head: rounded rect.
        val headW = base * 1.15f; val headH = base * 0.92f
        val rect = RectF(cx - headW, cy - headH * 0.62f, cx + headW, cy + headH * 0.62f)
        paint.color = accentColor
        canvas.drawRoundRect(rect, base * 0.34f, base * 0.34f, paint)
        // Ears.
        canvas.drawRoundRect(RectF(cx - headW - base * 0.16f, cy - base * 0.18f, cx - headW + base * 0.05f, cy + base * 0.18f), base * 0.08f, base * 0.08f, paint)
        canvas.drawRoundRect(RectF(cx + headW - base * 0.05f, cy - base * 0.18f, cx + headW + base * 0.16f, cy + base * 0.18f), base * 0.08f, base * 0.08f, paint)
        // Eyes: darting side to side while working, gentle blink otherwise.
        val lookX = if (working) sin(phase * 1.7).toFloat() * base * 0.16f else 0f
        val blink = (phase * 10 % 14) < 1f && !working
        paint.color = Color.WHITE
        if (blink) {
            paint.strokeWidth = base * 0.09f
            canvas.drawLine(cx - base * 0.34f + lookX, cy - base * 0.08f, cx - base * 0.12f + lookX, cy - base * 0.08f, paint)
            canvas.drawLine(cx + base * 0.12f + lookX, cy - base * 0.08f, cx + base * 0.34f + lookX, cy - base * 0.08f, paint)
        } else {
            canvas.drawCircle(cx - base * 0.23f + lookX, cy - base * 0.08f, base * 0.10f, paint)
            canvas.drawCircle(cx + base * 0.23f + lookX, cy - base * 0.08f, base * 0.10f, paint)
        }
        // Mouth: a typing line while working, a calm smile otherwise.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = base * 0.07f
        if (working) {
            val dots = 1 + ((phase * 2) % 3).toInt()
            for (i in 0 until dots) {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx - base * 0.18f + i * base * 0.18f, cy + base * 0.30f, base * 0.045f, paint)
                paint.style = Paint.Style.STROKE
            }
        } else {
            canvas.drawArc(RectF(cx - base * 0.22f, cy + base * 0.10f, cx + base * 0.22f, cy + base * 0.44f), 20f, 140f, false, paint)
        }
        paint.style = Paint.Style.FILL
    }

    private fun drawSpark(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f
        val base = minOf(w, h) / 2f
        val bounce = if (working) -kotlin.math.abs(sin(phase * 2.4)).toFloat() * base * 0.14f else sin(phase).toFloat() * base * 0.03f
        val cy = h / 2f + bounce + jumpOffset(base)
        val rot = if (working) sin(phase * 1.6).toFloat() * 0.10f else sin(phase * 0.5).toFloat() * 0.03f
        canvas.save()
        canvas.rotate(Math.toDegrees(rot.toDouble()).toFloat(), cx, cy)
        val r = base * 0.82f
        val path = android.graphics.Path()
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0 - 90.0)
            val radius = if (i % 2 == 0) r else r * 0.38f
            val px = cx + (cos(angle) * radius).toFloat()
            val py = cy + (sin(angle) * radius).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = accentColor
        canvas.drawPath(path, paint)
        canvas.restore()
        // Face on the spark.
        val lookX = if (working) sin(phase * 1.9).toFloat() * base * 0.08f else 0f
        paint.color = Color.WHITE
        canvas.drawCircle(cx - base * 0.18f + lookX, cy - base * 0.08f, base * 0.075f, paint)
        canvas.drawCircle(cx + base * 0.18f + lookX, cy - base * 0.08f, base * 0.075f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = base * 0.06f
        canvas.drawArc(RectF(cx - base * 0.16f, cy + base * 0.02f, cx + base * 0.16f, cy + base * 0.30f), 25f, 130f, false, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawGhost(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f
        val base = minOf(w, h) / 2f
        val speed = if (working) 2.6 else 0.9
        val bob = sin(phase * speed).toFloat() * base * 0.07f
        val cy = h / 2f + bob + jumpOffset(base)
        val gw = base * 0.72f
        val top = cy - base * 0.78f
        val bottom = cy + base * 0.72f
        val path = android.graphics.Path()
        path.moveTo(cx - gw, bottom)
        path.lineTo(cx - gw, cy - base * 0.1f)
        path.quadTo(cx - gw, top, cx, top)
        path.quadTo(cx + gw, top, cx + gw, cy - base * 0.1f)
        path.lineTo(cx + gw, bottom)
        val waves = 4
        for (i in 0 until waves) {
            val x1 = cx + gw - (2 * gw) * (i / waves.toFloat())
            val x2 = cx + gw - (2 * gw) * ((i + 1) / waves.toFloat())
            val midX = (x1 + x2) / 2f
            val lift = sin(phase * (if (working) 3.0 else 1.4) + i * 1.3).toFloat() * base * 0.07f
            path.quadTo(midX, bottom - base * 0.16f + lift, x2, bottom)
        }
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = accentColor
        paint.alpha = 235
        canvas.drawPath(path, paint)
        paint.alpha = 255
        // Eyes: blink cycles, dart while working.
        val blink = (phase * 10 % 16) < 1.2f
        val lookX = if (working) sin(phase * 2.2).toFloat() * base * 0.10f else 0f
        paint.color = Color.WHITE
        if (blink) {
            paint.strokeWidth = base * 0.08f
            paint.style = Paint.Style.STROKE
            canvas.drawLine(cx - base * 0.26f + lookX, cy - base * 0.18f, cx - base * 0.10f + lookX, cy - base * 0.18f, paint)
            canvas.drawLine(cx + base * 0.10f + lookX, cy - base * 0.18f, cx + base * 0.26f + lookX, cy - base * 0.18f, paint)
        } else {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(cx - base * 0.18f + lookX, cy - base * 0.18f, base * 0.085f, paint)
            canvas.drawCircle(cx + base * 0.18f + lookX, cy - base * 0.18f, base * 0.085f, paint)
        }
        // Mouth: small o while working (thinking), smile otherwise.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = base * 0.06f
        if (working) {
            canvas.drawCircle(cx, cy + base * 0.12f, base * 0.07f, paint)
        } else {
            canvas.drawArc(RectF(cx - base * 0.14f, cy + base * 0.02f, cx + base * 0.14f, cy + base * 0.26f), 25f, 130f, false, paint)
        }
        paint.style = Paint.Style.FILL
    }
}
