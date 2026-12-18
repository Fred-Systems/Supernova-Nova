package com.supernova.launcher.features

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

// The Clock widget's setup: its colour. Runs on adding, and again from a tap
// on the widget any time.
class ClockConfigActivity : AppCompatActivity() {

    private var widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID
        )
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))

        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Clock colour"))
        root.addView(NovaUi.body(this, "Pick the clock's colour. Tap outside to keep the current one."))
        val colors = listOf(
            "#FFFFFF" to "White",
            "#FFD166" to "Gold",
            "#7FB8E8" to "Sky",
            "#EF476F" to "Rose",
            "#2EC4B6" to "Mint",
            "#B388FF" to "Violet",
            "#FF8C42" to "Sunset"
        )
        val rowTop = NovaUi.row(this)
        colors.take(4).forEach { (hex, label) -> rowTop.addView(colorChip(hex, label)) }
        root.addView(rowTop)
        val rowBottom = NovaUi.row(this)
        colors.drop(4).forEach { (hex, label) -> rowBottom.addView(colorChip(hex, label)) }
        root.addView(rowBottom)

        // How far the clock blends into the wallpaper: 0 keeps its card,
        // 100 leaves no background at all. Blended by default.
        val blendLabel = NovaUi.body(this,
            "Blend into the background: ${if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) FeatureStore.clockBlendAmount(this, widgetId) else FeatureStore.CLOCK_BLEND_DEFAULT}%")
        root.addView(blendLabel)
        val slider = android.widget.SeekBar(this).apply {
            max = 100
            progress = if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                FeatureStore.clockBlendAmount(this@ClockConfigActivity, widgetId)
            } else {
                FeatureStore.CLOCK_BLEND_DEFAULT
            }
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    blendLabel.text = "Blend into the background: $progress%"
                }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                    if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                        FeatureStore.setWidgetBlendAmount(
                            this@ClockConfigActivity, widgetId, seekBar?.progress ?: 0
                        )
                        val manager = AppWidgetManager.getInstance(this@ClockConfigActivity)
                        ClockWidgetProvider().onUpdate(
                            this@ClockConfigActivity, manager, intArrayOf(widgetId)
                        )
                    }
                }
            })
        }
        root.addView(slider)
        setContentView(root)
    }

    private fun colorChip(hex: String, label: String) = android.widget.TextView(this).apply {
        text = label
        textSize = 13f
        gravity = android.view.Gravity.CENTER
        setTextColor(Color.parseColor(hex))
        background = getDrawable(com.supernova.launcher.R.drawable.bg_nova_chip)
        setPadding(NovaUi.dp(this@ClockConfigActivity, 12), NovaUi.dp(this@ClockConfigActivity, 8),
            NovaUi.dp(this@ClockConfigActivity, 12), NovaUi.dp(this@ClockConfigActivity, 8))
        layoutParams = LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(NovaUi.dp(this@ClockConfigActivity, 3), NovaUi.dp(this@ClockConfigActivity, 3),
            NovaUi.dp(this@ClockConfigActivity, 3), NovaUi.dp(this@ClockConfigActivity, 3)) }
        isClickable = true
        setOnClickListener { save(hex, label) }
    }

    private fun save(hex: String, label: String) {
        FeatureStore.setClockColor(this, hex)
        val manager = AppWidgetManager.getInstance(this)
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            ClockWidgetProvider().onUpdate(this, manager, intArrayOf(widgetId))
        }
        setResult(
            RESULT_OK,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        )
        Toast.makeText(this, "Clock colour: $label.", Toast.LENGTH_SHORT).show()
        finish()
    }
}
