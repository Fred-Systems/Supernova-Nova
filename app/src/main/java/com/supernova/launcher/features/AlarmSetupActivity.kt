package com.supernova.launcher.features

import android.graphics.Color
import android.os.Bundle
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.UUID

// Set a zman alarm: how long before (or after) the zman, adjusted in
// 5-minute steps or typed, repeating daily, on chosen weekdays, or once.
// Alarms use the phone's alarm clock and recompute each day's zman.
class AlarmSetupActivity : AppCompatActivity() {

    private var offsetMinutes: Int = -20
    private lateinit var offsetLabel: TextView
    private var mode: String = ZmanimAlarms.MODE_ONCE
    private val dayChecks = mutableListOf<CheckBox>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra(EXTRA_ZMAN_KEY) ?: "sunset"
        render(key)
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        NovaUi.cardBackground(this@AlarmSetupActivity, this)
        layoutParams = LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = NovaUi.dp(this@AlarmSetupActivity, 12) }
    }

    private fun render(key: String) {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NovaUi.dp(this@AlarmSetupActivity, 16), NovaUi.dp(this@AlarmSetupActivity, 16),
                NovaUi.dp(this@AlarmSetupActivity, 16), NovaUi.dp(this@AlarmSetupActivity, 24))
            setBackgroundColor(0xFF12141A.toInt())
        }
        scroll.addView(root)
        val loc = ZmanimAlarms.location(this)
        val zmanim = loc?.let { GeoWeather.zmanim(it.lat, it.lon) }
        val label = zmanim?.labelOf(key) ?: key
        val timeText = zmanim?.timeOf(key)?.let { GeoWeather.formatTime(it) } ?: "—"

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.gradientHeader(this@AlarmSetupActivity, this)
        }
        header.addView(NovaUi.title(this, label, 26f).apply { setTextColor(Color.WHITE) })
        header.addView(NovaUi.body(this, "Today at $timeText · your location", 15f, 0xE6FFFFFF.toInt()))
        if (loc == null) {
            header.addView(NovaUi.body(this,
                "Location is off — allow it in Features → Permissions, or tap the Zmanim widget.", 13f,
                0xE6FFFFFF.toInt()))
        }
        root.addView(header)

        // When: big offset display with steppers.
        val whenCard = card().apply { topMargin(this, 14) }
        whenCard.addView(NovaUi.title(this, "When", 17f))
        offsetLabel = TextView(this).apply {
            text = offsetText()
            textSize = 26f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = android.view.Gravity.CENTER
            setPadding(0, NovaUi.dp(this@AlarmSetupActivity, 10), 0, NovaUi.dp(this@AlarmSetupActivity, 10))
        }
        whenCard.addView(offsetLabel)
        val steppers = NovaUi.row(this).apply { gravity = android.view.Gravity.CENTER }
        steppers.addView(NovaUi.chip(this, "−5 min") { offsetMinutes -= 5; offsetLabel.text = offsetText() })
        steppers.addView(NovaUi.chip(this, "At the zman") { offsetMinutes = 0; offsetLabel.text = offsetText() })
        steppers.addView(NovaUi.chip(this, "+5 min") { offsetMinutes += 5; offsetLabel.text = offsetText() })
        whenCard.addView(steppers)
        val custom = NovaUi.input(this, "Custom minutes before (20) or after (-10)")
        custom.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_CLASS_TEXT
        whenCard.addView(custom)
        root.addView(whenCard)

        // Repeat: segmented pills.
        val repeatCard = card()
        repeatCard.addView(NovaUi.title(this, "Repeat", 17f))
        val pills = NovaUi.row(this)
        val pillButtons = mutableListOf<TextView>()
        fun pill(text: String, value: String) {
            lateinit var btn: android.widget.TextView
            btn = NovaUi.chip(this, text) {
                mode = value
                pillButtons.forEach { it.alpha = 0.55f }
                btn.alpha = 1f
            }
            pillButtons += btn
            pills.addView(btn)
        }
        pill("Once", ZmanimAlarms.MODE_ONCE)
        pill("Daily", ZmanimAlarms.MODE_DAILY)
        pill("Weekdays", ZmanimAlarms.MODE_WEEKDAYS)
        pillButtons.firstOrNull()?.alpha = 1f
        pillButtons.drop(1).forEach { it.alpha = 0.55f }
        repeatCard.addView(pills)
        repeatCard.addView(NovaUi.body(this, "Daily and weekday alarms always follow that day's zman."))
        val dayNames = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val todayDow = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK)
        dayChecks.clear()
        val dayRow = NovaUi.row(this)
        dayNames.forEachIndexed { index, name ->
            val box = CheckBox(this).apply {
                text = name
                textSize = 12f
                isChecked = index + 1 == todayDow
                setTextColor(NovaUi.primaryText(this@AlarmSetupActivity))
            }
            dayChecks += box
            dayRow.addView(box)
        }
        repeatCard.addView(dayRow)
        root.addView(repeatCard)

        root.addView(NovaUi.button(this, "Set alarm") {
            val typed = custom.text?.toString()?.trim()
            val offset = if (!typed.isNullOrEmpty()) {
                val v = typed.toIntOrNull()
                if (v == null) { toast("Custom minutes must be a number."); return@button }
                -v
            } else offsetMinutes
            val days = dayChecks.mapIndexedNotNull { i, box -> if (box.isChecked) i + 1 else null }.toSet()
            if (mode == ZmanimAlarms.MODE_WEEKDAYS && days.isEmpty()) {
                toast("Pick at least one weekday."); return@button
            }
            val alarm = FeatureStore.ZmanAlarm(
                id = "zman-" + UUID.randomUUID().toString().take(8),
                zmanKey = key,
                offsetMinutes = offset,
                mode = mode,
                days = days,
                onceEpochDay = ZmanimAlarms.todayEpochDay()
            )
            FeatureStore.addZmanAlarm(this, alarm)
            ZmanimAlarms.schedule(this, alarm)
            toast("Alarm set: ${ZmanimAlarms.describe(this, alarm)}")
            finish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })

        root.addView(NovaUi.title(this, "Your zman alarms", 17f).apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AlarmSetupActivity, 18) }
        })
        val alarms = FeatureStore.zmanAlarms(this)
        if (alarms.isEmpty()) {
            root.addView(NovaUi.body(this, "No zman alarms yet."))
        }
        alarms.forEach { alarm ->
            val row = card()
            val inner = NovaUi.row(this)
            inner.addView(NovaUi.body(this, ZmanimAlarms.describe(this, alarm), 14f, NovaUi.primaryText(this)),
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            inner.addView(NovaUi.smallButton(this, "Delete") {
                FeatureStore.removeZmanAlarm(this, alarm.id)
                ZmanimAlarms.cancel(this, alarm)
                render(key)
            })
            row.addView(inner)
            root.addView(row)
        }
        setContentView(scroll)
    }

    private fun topMargin(view: LinearLayout, dp: Int) {
        (view.layoutParams as? LinearLayout.LayoutParams)?.topMargin = NovaUi.dp(this, dp)
    }

    private fun offsetText(): String = when {
        offsetMinutes == 0 -> "At the zman"
        offsetMinutes < 0 -> "${-offsetMinutes} minutes before"
        else -> "$offsetMinutes minutes after"
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_ZMAN_KEY = "zman_key"
    }
}
