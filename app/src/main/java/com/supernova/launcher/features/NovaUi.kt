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

// Shared building blocks for the Strata screens, drawn in the launcher's own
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
    // when created inside dialog windows, which killed every Strata dialog.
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

    // An icon-only round button (the chat composer's attach / voice /
    // send): a symbol, no words, sized for thumbs and easy to tell apart.
    fun iconButton(
        context: Context, iconRes: Int, description: String,
        primary: Boolean = false, onClick: () -> Unit
    ): android.widget.ImageView = android.widget.ImageView(context).apply {
        setImageResource(iconRes)
        contentDescription = description
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        setColorFilter(if (primary) Color.WHITE else primaryText(context))
        background = context.getDrawable(if (primary) R.drawable.bg_nova_primary else R.drawable.bg_nova_chip)
        val size = dp(context, 42)
        layoutParams = LinearLayout.LayoutParams(size, size).apply {
            setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
        }
        val pad = dp(context, 9)
        setPadding(pad, pad, pad, pad)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    // The gradient title block the modern Strata screens open with.
    fun headerCard(context: Context, titleText: String, subtitle: String): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gradientHeader(context, this)
            setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
            addView(title(context, titleText, 22f).apply { setTextColor(Color.WHITE) })
            if (subtitle.isNotBlank()) {
                addView(body(context, subtitle, 13f, 0xE6FFFFFF.toInt()))
            }
        }

    // Pinch to zoom (and drag to pan while zoomed, double-tap to reset)
    // on a fixed-frame picture: the whole photo fits the frame first,
    // then fingers bring the details. Parent scrolling stands aside
    // while a finger is on the picture.
    fun addPinchZoom(image: android.widget.ImageView) {
        var scale = 1f
        var tx = 0f
        var ty = 0f
        var lastX = 0f
        var lastY = 0f
        fun applyZoom() {
            if (image.width > 0 && image.height > 0) {
                val maxX = image.width * (scale - 1f) / 2f
                val maxY = image.height * (scale - 1f) / 2f
                tx = tx.coerceIn(-maxX, maxX)
                ty = ty.coerceIn(-maxY, maxY)
            }
            image.scaleX = scale
            image.scaleY = scale
            image.translationX = tx
            image.translationY = ty
        }
        val detector = android.view.ScaleGestureDetector(
            image.context,
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                    scale = (scale * detector.scaleFactor).coerceIn(1f, 5f)
                    if (scale <= 1f) { tx = 0f; ty = 0f }
                    applyZoom()
                    return true
                }
            }
        )
        val doubleTap = android.view.GestureDetector(
            image.context,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                    scale = 1f; tx = 0f; ty = 0f; applyZoom()
                    return true
                }
            }
        )
        image.isClickable = true
        image.setOnTouchListener { v, ev ->
            v.parent?.requestDisallowInterceptTouchEvent(true)
            detector.onTouchEvent(ev)
            doubleTap.onTouchEvent(ev)
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    lastX = ev.x; lastY = ev.y
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (scale > 1f) {
                        tx += ev.x - lastX
                        ty += ev.y - lastY
                        applyZoom()
                    }
                    lastX = ev.x; lastY = ev.y
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> v.performClick()
            }
            true
        }
    }

    // A rounded-corner picture tile for grids and file rows.
    fun thumb(context: Context, widthPx: Int, heightPx: Int): android.widget.ImageView =
        android.widget.ImageView(context).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(context, 12).toFloat())
                }
            }
            setBackgroundColor(0xFF2A2F3A.toInt())
            layoutParams = LinearLayout.LayoutParams(widthPx, heightPx)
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
    // Plain framework Dialogs holding views Strata draws itself: no AppCompat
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

    var name: String = "Strata"
        set(value) { field = value; invalidate() }
    var accentColor: Int = 0xFF7C8CFF.toInt()
        set(value) { field = value; invalidate() }
    var working: Boolean = false
        set(value) {
            field = value
            startPulse()
            invalidate()
        }

    // ORB, ROBOT, SPARK, GHOST, or a human FACE style (FeatureStore.avatarStyle).
    var style: String = "ORB"
        set(value) {
            field = value
            // The CUSTOM style reads its built params from the store once,
            // when set — never per frame.
            if (value.equals("CUSTOM", true) && customParams == null) {
                customParams = FeatureStore.customAvatarParams(context)
            }
            invalidate()
        }

    // The built custom avatar's parts (species + colours), for CUSTOM.
    data class AvatarParams(
        val species: String = "HUMAN",
        val skin: Int = 0xFFF1C27D.toInt(),
        val hair: Int = 0xFF4A3226.toInt(),
        val hairStyle: Int = 0,
        val glasses: Boolean = false,
        val fur: Int = 0xFFE8944A.toInt()
    )

    var customParams: AvatarParams? = null
        set(value) { field = value; invalidate() }

    // The breathing pulse loop. Small per-message avatars turn it off:
    // dozens of them reposting every 33 ms is what made the chat heavy.
    var animate: Boolean = true
        set(value) {
            field = value
            if (value) startPulse() else removeCallbacks(pulsing)
            invalidate()
        }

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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animate) startPulse()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(pulsing)
        super.onDetachedFromWindow()
    }

    private fun startPulse() {
        removeCallbacks(pulsing)
        if (animate) post(pulsing)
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
            "FACE" -> drawPerson(canvas, skin = 0xFFF1C27D.toInt(), hair = 0xFF4A3226.toInt(), hairStyle = 0)
            "FACE2" -> drawPerson(canvas, skin = 0xFFE0AC69.toInt(), hair = 0xFF232323.toInt(), hairStyle = 1)
            "FACE3" -> drawPerson(canvas, skin = 0xFF8D5524.toInt(), hair = 0xFF141414.toInt(), hairStyle = 2)
            "FACE4" -> drawPerson(canvas, skin = 0xFFFFDBAC.toInt(), hair = 0xFFB5522D.toInt(), hairStyle = 3)
            "FACE5" -> drawPerson(canvas, skin = 0xFFE8B88A.toInt(), hair = 0xFF2B2118.toInt(), hairStyle = 4)
            "FACE6" -> drawPerson(canvas, skin = 0xFFF5CBA7.toInt(), hair = 0xFF171717.toInt(), hairStyle = 5)
            "FACE7" -> drawPerson(canvas, skin = 0xFFC68642.toInt(), hair = 0xFF3B2416.toInt(), hairStyle = 6)
            "FACE8" -> drawPerson(canvas, skin = 0xFFFFDFC4.toInt(), hair = 0xFF5A3A22.toInt(), hairStyle = 1, glasses = true)
            "FACE9" -> drawPerson(canvas, skin = 0xFFFFDBAC.toInt(), hair = 0xFFE8C872.toInt(), hairStyle = 6)
            "FACE10" -> drawPerson(canvas, skin = 0xFFE0AC69.toInt(), hair = 0xFFC0C4CC.toInt(), hairStyle = 1)
            "FACE11" -> drawPerson(canvas, skin = 0xFFFFE0BD.toInt(), hair = 0xFFA04020.toInt(), hairStyle = 2)
            "FACE12" -> drawPerson(canvas, skin = 0xFF6B4226.toInt(), hair = 0xFF171717.toInt(), hairStyle = 3)
            "CAT" -> drawCat(canvas)
            "OWL" -> drawOwl(canvas)
            "DOG" -> drawDogFox(canvas, fox = false)
            "FOX" -> drawDogFox(canvas, fox = true)
            "CUSTOM" -> drawCustom(canvas)
            else -> drawOrb(canvas)
        }
    }

    // The built custom avatar: the species and colours from the builder.
    private fun drawCustom(canvas: Canvas) {
        val p = customParams ?: AvatarParams()
        when (p.species.uppercase()) {
            "CAT" -> drawCat(canvas, p.fur)
            "OWL" -> drawOwl(canvas, p.fur)
            "DOG" -> drawDogFox(canvas, fox = false, fur = p.fur)
            "FOX" -> drawDogFox(canvas, fox = true, fur = p.fur)
            else -> drawPerson(canvas, skin = p.skin, hair = p.hair, hairStyle = p.hairStyle, glasses = p.glasses)
        }
    }

    // A dog (floppy ears, snout) or a fox (pointy ears, white muzzle).
    private fun drawDogFox(canvas: Canvas, fox: Boolean, fur: Int = if (fox) 0xFFE07B39.toInt() else 0xFFA9825A.toInt()) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f
        val base = minOf(w, h) / 2f
        val bob = sin(phase * 0.9).toFloat() * base * 0.02f
        val cy = h / 2f + bob + jumpOffset(base)
        val r = base * 0.6f
        paint.style = Paint.Style.FILL
        paint.color = fur
        if (fox) {
            val earL = android.graphics.Path().apply {
                moveTo(cx - r * 0.9f, cy - r * 0.3f); lineTo(cx - r * 0.75f, cy - r * 1.25f); lineTo(cx - r * 0.15f, cy - r * 0.75f); close()
            }
            val earR = android.graphics.Path().apply {
                moveTo(cx + r * 0.9f, cy - r * 0.3f); lineTo(cx + r * 0.75f, cy - r * 1.25f); lineTo(cx + r * 0.15f, cy - r * 0.75f); close()
            }
            canvas.drawPath(earL, paint); canvas.drawPath(earR, paint)
            paint.color = 0xFF263238.toInt()
            canvas.drawCircle(cx - r * 0.78f, cy - r * 0.45f, r * 0.16f, paint)
            canvas.drawCircle(cx + r * 0.78f, cy - r * 0.45f, r * 0.16f, paint)
        } else {
            canvas.drawOval(RectF(cx - r * 1.05f, cy - r * 0.75f, cx - r * 0.45f, cy + r * 0.55f), paint)
            canvas.drawOval(RectF(cx + r * 0.45f, cy - r * 0.75f, cx + r * 1.05f, cy + r * 0.55f), paint)
        }
        paint.color = fur
        canvas.drawCircle(cx, cy, r, paint)
        // Cheek tufts for the fox.
        if (fox) {
            val tuftL = android.graphics.Path().apply {
                moveTo(cx - r * 0.8f, cy + r * 0.1f); lineTo(cx - r * 1.15f, cy + r * 0.45f); lineTo(cx - r * 0.55f, cy + r * 0.5f); close()
            }
            val tuftR = android.graphics.Path().apply {
                moveTo(cx + r * 0.8f, cy + r * 0.1f); lineTo(cx + r * 1.15f, cy + r * 0.45f); lineTo(cx + r * 0.55f, cy + r * 0.5f); close()
            }
            canvas.drawPath(tuftL, paint); canvas.drawPath(tuftR, paint)
        }
        // Muzzle.
        paint.color = if (fox) 0xFFFFF3DC.toInt() else 0xFFE8C898.toInt()
        canvas.drawOval(RectF(cx - r * 0.5f, cy + r * 0.05f, cx + r * 0.5f, cy + r * 0.75f), paint)
        // Eyes.
        val lookX = if (working) sin(phase * 1.5).toFloat() * r * 0.08f else 0f
        paint.color = 0xFF263238.toInt()
        canvas.drawCircle(cx - r * 0.36f + lookX, cy - r * 0.12f, r * 0.11f, paint)
        canvas.drawCircle(cx + r * 0.36f + lookX, cy - r * 0.12f, r * 0.11f, paint)
        // Nose and smile / tongue.
        paint.color = 0xFF263238.toInt()
        canvas.drawOval(RectF(cx - r * 0.16f, cy + r * 0.22f, cx + r * 0.16f, cy + r * 0.42f), paint)
        if (!fox && working) {
            paint.color = 0xFFEF7A9B.toInt()
            val tongue = android.graphics.Path().apply {
                moveTo(cx - r * 0.14f, cy + r * 0.52f)
                lineTo(cx + r * 0.14f, cy + r * 0.52f)
                lineTo(cx + r * 0.1f, cy + r * 0.85f)
                quadTo(cx, cy + r * 0.98f, cx - r * 0.1f, cy + r * 0.85f)
                close()
            }
            canvas.drawPath(tongue, paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = r * 0.07f
            paint.color = 0xFF263238.toInt()
            canvas.drawArc(RectF(cx - r * 0.3f, cy + r * 0.38f, cx + r * 0.3f, cy + r * 0.72f), 20f, 140f, false, paint)
            paint.style = Paint.Style.FILL
        }
    }

    // A ginger cat: triangle ears, stripes, whiskers, and a working stare.
    private fun drawCat(canvas: Canvas, fur: Int = 0xFFE8944A.toInt()) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f
        val base = minOf(w, h) / 2f
        val bob = sin(phase * 0.9).toFloat() * base * 0.02f
        val cy = h / 2f + bob + jumpOffset(base)
        val r = base * 0.62f
        paint.style = Paint.Style.FILL
        paint.color = fur
        // Ears.
        val earL = android.graphics.Path().apply {
            moveTo(cx - r * 0.95f, cy - r * 0.35f)
            lineTo(cx - r * 0.8f, cy - r * 1.25f)
            lineTo(cx - r * 0.2f, cy - r * 0.8f)
            close()
        }
        val earR = android.graphics.Path().apply {
            moveTo(cx + r * 0.95f, cy - r * 0.35f)
            lineTo(cx + r * 0.8f, cy - r * 1.25f)
            lineTo(cx + r * 0.2f, cy - r * 0.8f)
            close()
        }
        canvas.drawPath(earL, paint)
        canvas.drawPath(earR, paint)
        paint.color = 0xFFFFC4D6.toInt()
        val innerL = android.graphics.Path().apply {
            moveTo(cx - r * 0.72f, cy - r * 0.5f)
            lineTo(cx - r * 0.66f, cy - r * 1.0f)
            lineTo(cx - r * 0.34f, cy - r * 0.72f)
            close()
        }
        val innerR = android.graphics.Path().apply {
            moveTo(cx + r * 0.72f, cy - r * 0.5f)
            lineTo(cx + r * 0.66f, cy - r * 1.0f)
            lineTo(cx + r * 0.34f, cy - r * 0.72f)
            close()
        }
        canvas.drawPath(innerL, paint)
        canvas.drawPath(innerR, paint)
        // Head and muzzle.
        paint.color = fur
        canvas.drawCircle(cx, cy, r, paint)
        paint.color = 0xFFFFE8C8.toInt()
        canvas.drawOval(RectF(cx - r * 0.55f, cy + r * 0.15f, cx + r * 0.55f, cy + r * 0.8f), paint)
        // Forehead stripes.
        paint.color = darken(fur)
        for (i in -1..1) {
            canvas.drawRoundRect(
                RectF(cx + i * r * 0.34f - r * 0.07f, cy - r * 0.95f, cx + i * r * 0.34f + r * 0.07f, cy - r * 0.45f),
                r * 0.07f, r * 0.07f, paint
            )
        }
        // Eyes: slits at rest, wide while working.
        paint.color = 0xFF263238.toInt()
        val lookX = if (working) sin(phase * 1.5).toFloat() * r * 0.08f else 0f
        if (working) {
            val ew = r * 0.16f; val eh = r * 0.26f
            canvas.drawOval(RectF(cx - r * 0.42f + lookX - ew / 2, cy - r * 0.18f - eh / 2, cx - r * 0.42f + lookX + ew / 2, cy - r * 0.18f + eh / 2), paint)
            canvas.drawOval(RectF(cx + r * 0.42f + lookX - ew / 2, cy - r * 0.18f - eh / 2, cx + r * 0.42f + lookX + ew / 2, cy - r * 0.18f + eh / 2), paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = r * 0.09f
            canvas.drawArc(RectF(cx - r * 0.55f, cy - r * 0.42f, cx - r * 0.29f, cy - r * 0.04f), 200f, 140f, false, paint)
            canvas.drawArc(RectF(cx + r * 0.29f, cy - r * 0.42f, cx + r * 0.55f, cy - r * 0.04f), 200f, 140f, false, paint)
            paint.style = Paint.Style.FILL
        }
        // Nose and mouth.
        paint.color = 0xFFEF476F.toInt()
        val nose = android.graphics.Path().apply {
            moveTo(cx - r * 0.12f, cy + r * 0.28f)
            lineTo(cx + r * 0.12f, cy + r * 0.28f)
            lineTo(cx, cy + r * 0.44f)
            close()
        }
        canvas.drawPath(nose, paint)
        // Whiskers.
        paint.color = 0xFF263238.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.045f
        for (s in listOf(-1f, 1f)) {
            for (i in 0..1) {
                val y0 = cy + r * (0.32f + i * 0.16f)
                canvas.drawLine(cx + s * r * 0.4f, y0, cx + s * r * 1.15f, y0 - r * 0.1f + i * r * 0.16f, paint)
            }
        }
        paint.style = Paint.Style.FILL
    }

    // A round owl: ear tufts, cream face discs, big-ringed eyes, tiny beak.
    private fun drawOwl(canvas: Canvas, body: Int = 0xFF8B5A2B.toInt()) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f
        val base = minOf(w, h) / 2f
        val bob = sin(phase * 1.1).toFloat() * base * 0.025f
        val cy = h / 2f + bob + jumpOffset(base)
        val r = base * 0.68f
        paint.style = Paint.Style.FILL
        paint.color = body
        // Ear tufts.
        val tuftL = android.graphics.Path().apply {
            moveTo(cx - r * 0.75f, cy - r * 0.55f)
            lineTo(cx - r * 0.95f, cy - r * 1.2f)
            lineTo(cx - r * 0.25f, cy - r * 0.85f)
            close()
        }
        val tuftR = android.graphics.Path().apply {
            moveTo(cx + r * 0.75f, cy - r * 0.55f)
            lineTo(cx + r * 0.95f, cy - r * 1.2f)
            lineTo(cx + r * 0.25f, cy - r * 0.85f)
            close()
        }
        canvas.drawPath(tuftL, paint)
        canvas.drawPath(tuftR, paint)
        // Body.
        canvas.drawOval(RectF(cx - r, cy - r * 1.05f, cx + r, cy + r * 1.1f), paint)
        // Belly bands.
        paint.color = 0xFFFFE8C8.toInt()
        canvas.drawOval(RectF(cx - r * 0.55f, cy + r * 0.25f, cx + r * 0.55f, cy + r * 1.0f), paint)
        paint.color = 0xFFD9B98A.toInt()
        for (i in 0..2) {
            canvas.drawArc(
                RectF(cx - r * 0.4f, cy + r * (0.35f + i * 0.22f), cx + r * 0.4f, cy + r * (0.62f + i * 0.22f)),
                20f, 140f, false, paint
            )
        }
        // Face discs.
        paint.color = 0xFFFFF3DC.toInt()
        canvas.drawCircle(cx - r * 0.38f, cy - r * 0.3f, r * 0.42f, paint)
        canvas.drawCircle(cx + r * 0.38f, cy - r * 0.3f, r * 0.42f, paint)
        // Eyes with accent rings.
        val lookX = if (working) sin(phase * 1.3).toFloat() * r * 0.07f else 0f
        paint.color = accentColor
        canvas.drawCircle(cx - r * 0.38f + lookX, cy - r * 0.3f, r * 0.24f, paint)
        canvas.drawCircle(cx + r * 0.38f + lookX, cy - r * 0.3f, r * 0.24f, paint)
        paint.color = 0xFF263238.toInt()
        canvas.drawCircle(cx - r * 0.38f + lookX, cy - r * 0.3f, r * 0.13f, paint)
        canvas.drawCircle(cx + r * 0.38f + lookX, cy - r * 0.3f, r * 0.13f, paint)
        // Beak.
        paint.color = 0xFFFFB703.toInt()
        val beak = android.graphics.Path().apply {
            moveTo(cx - r * 0.14f, cy + r * 0.02f)
            lineTo(cx + r * 0.14f, cy + r * 0.02f)
            lineTo(cx, cy + r * 0.26f)
            close()
        }
        canvas.drawPath(beak, paint)
    }

    // A friendly drawn person: shoulders in the accent colour, a head with
    // hair, eyes that glance while working and blink at rest, a smile.
    private fun drawPerson(
        canvas: Canvas, skin: Int, hair: Int, hairStyle: Int, glasses: Boolean = false
    ) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f
        val base = minOf(w, h) / 2f
        val bob = if (working) sin(phase * 1.6).toFloat() * base * 0.03f
            else sin(phase * 0.8).toFloat() * base * 0.015f
        val cy = h / 2f + bob + jumpOffset(base)
        val headR = base * 0.52f
        val headCy = cy - base * 0.08f
        // Shoulders / shirt.
        paint.style = Paint.Style.FILL
        paint.color = accentColor
        canvas.drawOval(
            RectF(cx - base * 0.82f, cy + base * 0.3f, cx + base * 0.82f, cy + base * 1.15f), paint
        )
        // Neck.
        paint.color = skin
        canvas.drawRect(RectF(cx - headR * 0.28f, headCy + headR * 0.55f, cx + headR * 0.28f, headCy + headR * 1.05f), paint)
        paint.color = skin
        // Ears, then a slightly oval face (taller than wide).
        canvas.drawCircle(cx - headR * 0.95f, headCy + headR * 0.08f, headR * 0.2f, paint)
        canvas.drawCircle(cx + headR * 0.95f, headCy + headR * 0.08f, headR * 0.2f, paint)
        canvas.drawOval(
            RectF(cx - headR * 0.9f, headCy - headR * 1.05f, cx + headR * 0.9f, headCy + headR * 1.08f),
            paint
        )
        // Hair by style: 0 bob with sides, 1 short cap, 2 curly puffs, 3 bun.
        paint.color = hair
        when (hairStyle) {
            0 -> {
                canvas.drawArc(RectF(cx - headR, headCy - headR, cx + headR, headCy + headR), 180f, 180f, false, paint)
                canvas.drawRect(RectF(cx - headR, headCy - headR * 0.4f, cx - headR * 0.55f, headCy + headR * 0.75f), paint)
                canvas.drawRect(RectF(cx + headR * 0.55f, headCy - headR * 0.4f, cx + headR, headCy + headR * 0.75f), paint)
            }
            1 -> canvas.drawArc(RectF(cx - headR, headCy - headR, cx + headR, headCy + headR * 0.7f), 180f, 180f, false, paint)
            2 -> {
                for (i in 0 until 9) {
                    val a = Math.toRadians(180.0 + i * 22.5)
                    val ox = cx + (cos(a) * headR * 0.92).toFloat()
                    val oy = headCy + (sin(a) * headR * 0.92).toFloat()
                    canvas.drawCircle(ox, oy, headR * 0.34f, paint)
                }
            }
            3 -> {
                canvas.drawArc(RectF(cx - headR, headCy - headR, cx + headR, headCy + headR * 0.7f), 180f, 180f, false, paint)
                canvas.drawCircle(cx, headCy - headR * 1.08f, headR * 0.42f, paint)
            }
            4 -> {
                // Young man's side-swept fringe: cap plus a swoop to one side.
                canvas.drawArc(RectF(cx - headR, headCy - headR, cx + headR, headCy + headR * 0.7f), 180f, 200f, false, paint)
                val swoop = android.graphics.Path().apply {
                    moveTo(cx - headR * 0.95f, headCy - headR * 0.55f)
                    quadTo(cx - headR * 0.1f, headCy - headR * 1.25f, cx + headR * 0.95f, headCy - headR * 0.6f)
                    quadTo(cx + headR * 0.2f, headCy - headR * 0.35f, cx - headR * 0.95f, headCy - headR * 0.55f)
                    close()
                }
                canvas.drawPath(swoop, paint)
            }
            5 -> {
                // Spiky crop: triangles standing up around the crown.
                canvas.drawArc(RectF(cx - headR, headCy - headR, cx + headR, headCy + headR * 0.7f), 180f, 180f, false, paint)
                for (i in 0 until 7) {
                    val a = Math.toRadians(195.0 + i * 25.0)
                    val tipX = cx + (cos(a) * headR * 1.28).toFloat()
                    val tipY = headCy + (sin(a) * headR * 1.28).toFloat()
                    val baseA = a - 0.28 + Math.PI / 6
                    val baseB = a + 0.28 + Math.PI / 6
                    val spike = android.graphics.Path().apply {
                        moveTo(cx + (cos(baseA) * headR).toFloat(), headCy + (sin(baseA) * headR).toFloat())
                        lineTo(tipX, tipY)
                        lineTo(cx + (cos(baseB) * headR).toFloat(), headCy + (sin(baseB) * headR).toFloat())
                        close()
                    }
                    canvas.drawPath(spike, paint)
                }
            }
            else -> {
                // Long wavy hair: volume on top, long sides past the chin.
                canvas.drawArc(RectF(cx - headR * 1.08f, headCy - headR * 1.08f, cx + headR * 1.08f, headCy + headR * 0.9f), 180f, 180f, false, paint)
                canvas.drawRect(RectF(cx - headR * 1.08f, headCy - headR * 0.5f, cx - headR * 0.62f, headCy + headR * 1.25f), paint)
                canvas.drawRect(RectF(cx + headR * 0.62f, headCy - headR * 0.5f, cx + headR * 1.08f, headCy + headR * 1.25f), paint)
                canvas.drawCircle(cx - headR * 1.08f, headCy + headR * 1.25f, headR * 0.23f, paint)
                canvas.drawCircle(cx + headR * 1.08f, headCy + headR * 1.25f, headR * 0.23f, paint)
            }
        }
        // Brows.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = headR * 0.07f
        paint.color = hair
        canvas.drawLine(cx - headR * 0.42f, headCy - headR * 0.34f, cx - headR * 0.14f, headCy - headR * 0.38f, paint)
        canvas.drawLine(cx + headR * 0.14f, headCy - headR * 0.38f, cx + headR * 0.42f, headCy - headR * 0.34f, paint)
        paint.style = Paint.Style.FILL
        // Eyes: blink at rest, glance while working.
        val lookX = if (working) sin(phase * 1.4).toFloat() * headR * 0.12f else 0f
        val blink = (phase * 10 % 16) < 1.1f && !working
        paint.color = 0xFF263238.toInt()
        if (blink) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = headR * 0.09f
            canvas.drawLine(cx - headR * 0.38f + lookX, headCy - headR * 0.05f, cx - headR * 0.16f + lookX, headCy - headR * 0.05f, paint)
            canvas.drawLine(cx + headR * 0.16f + lookX, headCy - headR * 0.05f, cx + headR * 0.38f + lookX, headCy - headR * 0.05f, paint)
            paint.style = Paint.Style.FILL
        } else {
            canvas.drawCircle(cx - headR * 0.27f + lookX, headCy - headR * 0.05f, headR * 0.075f, paint)
            canvas.drawCircle(cx + headR * 0.27f + lookX, headCy - headR * 0.05f, headR * 0.075f, paint)
        }
        if (glasses) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = headR * 0.055f
            paint.color = 0xFF263238.toInt()
            canvas.drawCircle(cx - headR * 0.27f + lookX, headCy - headR * 0.05f, headR * 0.21f, paint)
            canvas.drawCircle(cx + headR * 0.27f + lookX, headCy - headR * 0.05f, headR * 0.21f, paint)
            canvas.drawLine(
                cx - headR * 0.06f + lookX, headCy - headR * 0.08f,
                cx + headR * 0.06f + lookX, headCy - headR * 0.08f, paint
            )
            paint.style = Paint.Style.FILL
        }
        // Cheeks and mouth.
        paint.color = 0x66EF476F
        canvas.drawCircle(cx - headR * 0.5f, headCy + headR * 0.28f, headR * 0.13f, paint)
        canvas.drawCircle(cx + headR * 0.5f, headCy + headR * 0.28f, headR * 0.13f, paint)
        // Nose: one small soft stroke.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = headR * 0.055f
        paint.color = 0x55263238
        canvas.drawLine(cx, headCy + headR * 0.12f, cx - headR * 0.07f, headCy + headR * 0.3f, paint)
        paint.style = Paint.Style.FILL
        // Freckles for the redhead (hairStyle 2 with the auburn tone).
        if (hair == 0xFFA04020.toInt()) {
            paint.color = 0x88A04020.toInt()
            listOf(-0.45f to 0.3f, -0.3f to 0.38f, 0.3f to 0.38f, 0.45f to 0.3f, 0f to 0.42f)
                .forEach { (fx, fy) ->
                    canvas.drawCircle(cx + headR * fx, headCy + headR * fy, headR * 0.045f, paint)
                }
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = headR * 0.08f
        paint.color = 0xFF263238.toInt()
        if (working) {
            canvas.drawCircle(cx, headCy + headR * 0.34f, headR * 0.09f, paint)
        } else {
            canvas.drawArc(RectF(cx - headR * 0.26f, headCy + headR * 0.12f, cx + headR * 0.26f, headCy + headR * 0.52f), 20f, 140f, false, paint)
        }
        paint.style = Paint.Style.FILL
    }

    private fun darken(color: Int): Int = Color.rgb(
        (Color.red(color) * 0.78f).toInt(),
        (Color.green(color) * 0.78f).toInt(),
        (Color.blue(color) * 0.78f).toInt()
    )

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
