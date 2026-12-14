package com.supernova.launcher.features

import android.content.Context
import com.supernova.launcher.SupernovaApp
import com.supernova.launcher.data.LauncherPrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// Temperature and clock display for every Nova surface. Both default to
// Fahrenheit and a 12-hour clock; each can be changed on its own in
// Settings (weatherFahrenheit, clock24Hour).
object WeatherUnits {

    private fun prefs(context: Context): LauncherPrefs? = runCatching {
        (context.applicationContext as SupernovaApp).graph.preferences.latest
    }.getOrNull()

    fun fahrenheit(context: Context): Boolean = prefs(context)?.weatherFahrenheit ?: true

    fun clock24(context: Context): Boolean = prefs(context)?.clock24Hour ?: false

    // "-3°F": the whole temperature with its unit.
    fun temp(context: Context, tempC: Double): String {
        val f = fahrenheit(context)
        val value = if (f) tempC * 9 / 5 + 32 else tempC
        return "${value.roundToInt()}°${if (f) "F" else "C"}"
    }

    // "72°": just the number, for hourly rows where the unit is in the header.
    fun shortTemp(context: Context, tempC: Double): String {
        val value = if (fahrenheit(context)) tempC * 9 / 5 + 32 else tempC
        return "${value.roundToInt()}°"
    }

    // An Open-Meteo hourly label ("14:00") as "2 PM", or "14:00" on a
    // 24-hour clock.
    fun hourLabel(context: Context, raw: String): String {
        val hour = raw.substringBefore(':').toIntOrNull() ?: return raw
        if (clock24(context)) return String.format(Locale.US, "%02d:00", hour)
        val h = if (hour % 12 == 0) 12 else hour % 12
        return "$h ${if (hour < 12) "AM" else "PM"}"
    }

    fun clock(context: Context, date: Date): String =
        SimpleDateFormat(if (clock24(context)) "HH:mm" else "h:mm a", Locale.getDefault()).format(date)
}
