package com.supernova.launcher.features

import android.os.Bundle
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.UUID

// Set a zman alarm: how long before (or after) the zman, adjusted in
// 5-minute steps or typed, repeating daily, on chosen weekdays, or once.
// Alarms use the phone's alarm clock and recompute each day's zman.
class AlarmSetupActivity : AppCompatActivity() {

    private var offsetMinutes: Int = -20
    private lateinit var offsetLabel: android.widget.TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra(EXTRA_ZMAN_KEY) ?: "sunset"
        render(key)
    }

    private fun render(key: String) {
        val root = NovaUi.root(this)
        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(column)
        val loc = ZmanimAlarms.location(this)
        val zmanim = loc?.let { GeoWeather.zmanim(it.lat, it.lon) }
        val label = zmanim?.labelOf(key) ?: key
        val timeText = zmanim?.timeOf(key)?.let { GeoWeather.formatTime(it) } ?: "—"
        column.addView(NovaUi.title(this, "Alarm for $label"))
        column.addView(NovaUi.body(this, "Today at $timeText (your location)."))
        if (loc == null) {
            column.addView(NovaUi.body(this, "Location is off — Zmanim alarms need it. Turn it on in Features → Permissions, or open the Zmanim widget after allowing Location."))
        }

        column.addView(NovaUi.body(this, "When", 15f, NovaUi.primaryText(this)))
        offsetLabel = NovaUi.body(this, offsetText(), 16f, NovaUi.primaryText(this))
        column.addView(offsetLabel)
        val steppers = NovaUi.row(this)
        steppers.addView(NovaUi.smallButton(this, "−5 min") {
            offsetMinutes -= 5; offsetLabel.text = offsetText()
        })
        steppers.addView(NovaUi.smallButton(this, "+5 min") {
            offsetMinutes += 5; offsetLabel.text = offsetText()
        })
        steppers.addView(NovaUi.smallButton(this, "At the zman") {
            offsetMinutes = 0; offsetLabel.text = offsetText()
        })
        column.addView(steppers)
        val custom = NovaUi.input(this, "Custom minutes before (e.g. 20) or after (-10)")
        custom.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_CLASS_TEXT
        column.addView(custom)

        column.addView(NovaUi.body(this, "Repeat", 15f, NovaUi.primaryText(this)))
        val repeatGroup = RadioGroup(this)
        val once = RadioButton(this).apply { text = "Once (today)"; isChecked = true }
        val daily = RadioButton(this).apply { text = "Every day (always follows the zman)" }
        val weekdays = RadioButton(this).apply { text = "On these weekdays" }
        repeatGroup.addView(once); repeatGroup.addView(daily); repeatGroup.addView(weekdays)
        column.addView(repeatGroup)
        val dayNames = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val todayDow = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK)
        val dayChecks = dayNames.mapIndexed { index, name ->
            CheckBox(this).apply {
                text = name
                isChecked = index + 1 == todayDow
                setTextColor(NovaUi.primaryText(this@AlarmSetupActivity))
            }
        }
        val dayRow = NovaUi.row(this)
        dayChecks.forEach { dayRow.addView(it) }
        column.addView(dayRow)

        column.addView(NovaUi.button(this, "Set alarm") {
            val typed = custom.text?.toString()?.trim()
            val offset = if (!typed.isNullOrEmpty()) {
                val v = typed.toIntOrNull()
                if (v == null) { toast("Custom minutes must be a number."); return@button }
                -v
            } else offsetMinutes
            val mode = when {
                daily.isChecked -> ZmanimAlarms.MODE_DAILY
                weekdays.isChecked -> ZmanimAlarms.MODE_WEEKDAYS
                else -> ZmanimAlarms.MODE_ONCE
            }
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
        })

        column.addView(NovaUi.title(this, "Your zman alarms", 16f))
        val alarms = FeatureStore.zmanAlarms(this)
        if (alarms.isEmpty()) {
            column.addView(NovaUi.body(this, "No zman alarms yet."))
        }
        alarms.forEach { alarm ->
            val row = NovaUi.row(this)
            row.addView(NovaUi.body(this, ZmanimAlarms.describe(this, alarm), 14f, NovaUi.primaryText(this)),
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(NovaUi.smallButton(this, "Delete") {
                FeatureStore.removeZmanAlarm(this, alarm.id)
                ZmanimAlarms.cancel(this, alarm)
                render(key)
            })
            column.addView(row)
        }
        root.addView(scroll)
        setContentView(root)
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
