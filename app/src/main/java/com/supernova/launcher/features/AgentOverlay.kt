package com.supernova.launcher.features

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

// The minimized agent view: a small floating panel with the live screen,
// the current step, a Stop button, and a button back to the full chat.
// Needs "Display over other apps"; without it the agent still runs and the
// chat screen shows the same live view.
object AgentOverlay {

    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var imageView: ImageView? = null
    private var statusView: TextView? = null
    private var confirmRowView: LinearLayout? = null
    private var confirmLabel: TextView? = null

   fun canDraw(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun requestPermission(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + context.packageName)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun show(context: Context, onStop: () -> Unit, onExpand: () -> Unit): Boolean {
        if (!canDraw(context)) {
            Toast.makeText(
                context,
                "Turn on Display over other apps for Strata to use the minimized agent view.",
                Toast.LENGTH_LONG
            ).show()
            requestPermission(context)
            return false
        }
        hide()
        val app = context.applicationContext
        val wm = app.getSystemService(WindowManager::class.java) ?: return false
        windowManager = wm
        val density = app.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val panel = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE61A1C22.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val status = TextView(app).apply {
            text = "Agent working..."
            setTextColor(Color.WHITE)
            textSize = 12f
            maxLines = 2
        }
        val image = ImageView(app).apply {
            adjustViewBounds = true
            setBackgroundColor(Color.BLACK)
        }
        val confirmRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(4))
        }
        val confirmText = TextView(app).apply {
            text = "Allow this action?"
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        val allow = Button(app).apply { text = "Allow" }
        val deny = Button(app).apply { text = "Don't" }
        allow.setOnClickListener { AgentControl.pendingConfirm?.complete(true) }
        deny.setOnClickListener { AgentControl.pendingConfirm?.complete(false) }
        confirmRow.addView(confirmText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        confirmRow.addView(allow)
        confirmRow.addView(deny)
        confirmRowView = confirmRow
        confirmLabel = confirmText
        panel.addView(confirmRow)
        val row = LinearLayout(app).apply { orientation = LinearLayout.HORIZONTAL }
        val stop = Button(app).apply { text = "Stop" }
        val expand = Button(app).apply { text = "Open chat" }
        stop.setOnClickListener { AgentControl.stopRequested = true; onStop() }
        expand.setOnClickListener {
            hide()
            val intent = Intent(app, AiActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { app.startActivity(intent) }
            onExpand()
        }
        row.addView(stop, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(expand, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(status)
        panel.addView(image, LinearLayout.LayoutParams(dp(150), dp(260)))
        panel.addView(row)
        root = panel; imageView = image; statusView = status

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(dp(170), WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8); y = dp(48)
        }
        return runCatching { wm.addView(panel, params); true }.getOrDefault(false)
    }

    fun update(status: String, bitmap: Bitmap?, confirmAction: String? = null) {
        Handler(Looper.getMainLooper()).post {
            statusView?.text = status
            if (bitmap != null) imageView?.setImageBitmap(bitmap)
            confirmRowView?.visibility = if (confirmAction != null) View.VISIBLE else View.GONE
            if (confirmAction != null) confirmLabel?.text = "Allow: $confirmAction?"
        }
    }

    fun isShowing(): Boolean = root != null

    fun hide() {
        val view = root ?: return
        runCatching { windowManager?.removeView(view) }
        root = null; imageView = null; statusView = null; windowManager = null
        confirmRowView = null; confirmLabel = null
    }
}

// The floating stop button: while the agent is driving the phone (on by
// default, a setting in the AI screen), a small button floats over
// everything so the task can be stopped from any app, without going back
// to the chat. Drag it anywhere to move it; a tap (no drag) stops the
// agent. Needs "Display over other apps"; without it nothing shows and
// the chat's own Stop (and the minimized panel's) still work.
object AgentStopButton {

    // Sizes in dp: the button's padding, where it starts (off the right
    // edge, below the status bar), and how far a press travels before it
    // counts as a drag rather than a tap.
    private const val BUTTON_PAD_H_DP = 14
    private const val BUTTON_PAD_V_DP = 10
    private const val START_INSET_END_DP = 84
    private const val START_TOP_DP = 140
    private const val DRAG_SLOP_DP = 6
    private const val BUTTON_TEXT_SP = 13f
    private const val BUTTON_ELEVATION_DP = 4
    private const val BUTTON_BG_COLOR = 0xD9C62828.toInt()

    private var windowManager: WindowManager? = null
    private var view: android.view.View? = null

    fun isShowing(): Boolean = view != null

    fun show(context: Context, onStop: () -> Unit): Boolean {
        if (!AgentOverlay.canDraw(context)) return false
        hide()
        return showButton(context, onStop)
    }

    private fun showButton(context: Context, onStop: () -> Unit): Boolean {
        val app = context.applicationContext
        val wm = app.getSystemService(WindowManager::class.java) ?: return false
        val density = app.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val button = android.widget.TextView(app).apply {
            text = "Stop"
            setTextColor(Color.WHITE)
            textSize = BUTTON_TEXT_SP
            gravity = Gravity.CENTER
            setPadding(
                dp(BUTTON_PAD_H_DP), dp(BUTTON_PAD_V_DP),
                dp(BUTTON_PAD_H_DP), dp(BUTTON_PAD_V_DP)
            )
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(BUTTON_BG_COLOR)
            }
            elevation = dp(BUTTON_ELEVATION_DP).toFloat()
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = app.resources.displayMetrics.widthPixels - dp(START_INSET_END_DP)
            y = dp(START_TOP_DP)
        }
        button.setOnTouchListener(dragListener(wm, layout, density, onStop))
        return runCatching { wm.addView(button, layout) }.isSuccess.also { added ->
            if (added) {
                windowManager = wm
                view = button
            }
        }
    }

    // Drag to move, tap (no drag) to stop: a press that travels past the
    // slop moves the button and is spent; a still press stops on the lift.
    private fun dragListener(
        wm: WindowManager,
        layout: WindowManager.LayoutParams,
        density: Float,
        onStop: () -> Unit
    ): View.OnTouchListener {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        val slopPx = DRAG_SLOP_DP * density
        return View.OnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX; downRawY = ev.rawY
                    startX = layout.x; startY = layout.y
                    dragged = false
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (kotlin.math.abs(dx) > slopPx || kotlin.math.abs(dy) > slopPx) dragged = true
                    if (dragged) {
                        layout.x = startX + dx.toInt()
                        layout.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(v, layout) }
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        AgentControl.stopRequested = true
                        onStop()
                    }
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    fun hide() {
        val v = view ?: return
        runCatching { windowManager?.removeView(v) }
        view = null
        windowManager = null
    }
}
