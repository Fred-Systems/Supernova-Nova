package com.supernova.launcher.features

import android.Manifest
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.widget.RemoteViews
import com.supernova.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The default first-page widget: analog + digital clock, the weather,
// the next zman, and the next calendar event. Tap refreshes.
class NovaHomeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val weather = GeoWeather.weather(context).getOrNull()
                if (weather != null) {
                    FeatureStore.saveLastLocation(context, weather.latLon.lat, weather.latLon.lon)
                }
                val loc = weather?.latLon
                    ?: GeoWeather.lastLocation(context) ?: FeatureStore.cachedLocation(context)
                val now = Date()
                val nextZman = loc?.let {
                    val z = GeoWeather.zmanim(it.lat, it.lon)
                    listOf(
                        "Sunrise" to z.sunrise, "Shema" to z.shemaLatest,
                        "Chatzos" to z.chatzos, "Mincha Gedola" to z.minchaGedola,
                        "Sunset" to z.sunset, "Tzeis" to z.tzeis
                    ).firstOrNull { (_, t) -> t.after(now) }
                        // After tonight's last zman the next one is tomorrow's
                        // sunrise — not "needs Location" (the standalone
                        // Zmanim widget always had the location; this widget
                        // only lacked a tomorrow).
                        ?: run {
                            val tomorrow = java.util.Calendar.getInstance().apply {
                                add(java.util.Calendar.DAY_OF_YEAR, 1)
                            }.time
                            val zt = GeoWeather.zmanim(it.lat, it.lon, tomorrow)
                            "Sunrise tomorrow" to zt.sunrise
                        }
                }
                val nextEvent = nextCalendarEvent(context)
                ids.forEach { id ->
                    val views = RemoteViews(context.packageName, R.layout.widget_novahome)
                    views.setTextViewText(
                        R.id.widget_novahome_date,
                        com.supernova.launcher.AppFormat.date(context, now.time, "EEEMMMd")
                    )
                    val hebrewDate = HebrewCalendar.format(now)
                    // The parsha is fetched in the background once a week and
                    // kept; the cached one shows meanwhile.
                    views.setTextViewText(
                        R.id.widget_novahome_hebrew,
                        buildString {
                            append(hebrewDate)
                            val parsha = FeatureStore.parsha(context)
                            if (parsha.isNotBlank()) append("  ·  ")
                            if (parsha.isNotBlank()) append("Parashat ").append(parsha)
                        }
                    )
                    views.setTextViewText(
                        R.id.widget_novahome_weather,
                        weather?.let { "${it.label} · ${WeatherUnits.temp(context, it.tempC)}" }
                            ?: if (GeoWeather.hasLocationPermission(context)) "Weather: tap to find your location"
                            else "Weather needs Location"
                    )
                    views.setTextViewText(
                        R.id.widget_novahome_zman,
                        nextZman?.let { (name, time) ->
                            "$name ${GeoWeather.formatTime(time)}"
                        } ?: if (GeoWeather.hasLocationPermission(context)) {
                            "Zmanim: tap to find your location"
                        } else {
                            "Zmanim need Location"
                        }
                    )
                    views.setTextViewText(
                        R.id.widget_novahome_event,
                        nextEvent ?: "Next event: allow Calendar to show it"
                    )
                    applyBlend(views, R.id.widget_novahome_root, context, id)
                    applyTextScale(
                        views, context, id,
                        mapOf(
                            R.id.widget_novahome_date to 11f,
                            R.id.widget_novahome_hebrew to 11f,
                            R.id.widget_novahome_weather to 13f,
                            R.id.widget_novahome_zman to 13f,
                            R.id.widget_novahome_event to 12f
                        )
                    )
                    val tapIntent = if (GeoWeather.hasLocationPermission(context)) {
                        refreshIntent(context)
                    } else {
                        android.app.PendingIntent.getActivity(
                            context, id + 991,
                            Intent(context, LocationTrampolineActivity::class.java),
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                                android.app.PendingIntent.FLAG_IMMUTABLE
                        )
                    }
                    views.setOnClickPendingIntent(R.id.widget_novahome_root, tapIntent)
                    manager.updateAppWidget(id, views)
                }
                runCatching {
                    // Now cached: redraw once with the parsha in. A cache that
                    // was already fresh does not redraw again.
                    if (FeatureStore.parshaStale(context) &&
                        Parsha.current(context).isNotBlank()
                    ) {
                        onUpdate(context, manager, ids)
                    }
                }
            } finally {
                pending?.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        // Tapped, or the phone opened: the time and weather are current.
        if (intent.action == REFRESH || intent.action == Intent.ACTION_USER_PRESENT ||
            intent.action == Intent.ACTION_SCREEN_ON
        ) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NovaHomeWidgetProvider::class.java))
            if (ids.isNotEmpty()) onUpdate(context, manager, ids)
        }
    }

    private fun refreshIntent(context: Context): android.app.PendingIntent {
        val intent = Intent(context, NovaHomeWidgetProvider::class.java).setAction(REFRESH)
        return android.app.PendingIntent.getBroadcast(
            context, javaClass.name.hashCode(), intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun nextCalendarEvent(context: Context): String? {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) return null
        val now = System.currentTimeMillis()
        return runCatching {
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART),
                "${CalendarContract.Events.DTSTART} >= ?",
                arrayOf(now.toString()),
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val title = cursor.getString(0).orEmpty()
                    val begin = cursor.getLong(1)
                    val whenText = SimpleDateFormat("EEE h:mm a", Locale.getDefault()).format(Date(begin))
                    "$title · $whenText"
                } else null
            }
        }.getOrNull()
    }

    companion object {
        const val REFRESH = "com.supernova.launcher.features.NOVAHOME_REFRESH"
    }
}
