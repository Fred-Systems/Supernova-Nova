package com.supernova.launcher.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.widget.RemoteViews
import com.supernova.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val REFRESH_ACTION = "com.supernova.launcher.features.WIDGET_REFRESH"

private fun refreshIntent(context: Context, provider: Class<*>): PendingIntent {
    val intent = Intent(context, provider).setAction(REFRESH_ACTION)
    return PendingIntent.getBroadcast(
        context, provider.name.hashCode(), intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

private fun batteryPercent(context: Context): Int {
    val manager = context.getSystemService(BatteryManager::class.java) ?: return -1
    return manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
}

// A status bar drawn as a widget: clock, date and battery in one strip.
// Tap refreshes it.
class StatusBarWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> update(context, manager, id) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == REFRESH_ACTION) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, StatusBarWidgetProvider::class.java))
            onUpdate(context, manager, ids)
        }
    }

    companion object {
        fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_statusbar)
            views.setTextViewText(
                R.id.widget_statusbar_clock,
                SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            )
            views.setTextViewText(
                R.id.widget_statusbar_date,
                SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date())
            )
            val pct = batteryPercent(context)
            views.setTextViewText(R.id.widget_statusbar_battery, if (pct >= 0) "$pct%" else "--%")
            views.setOnClickPendingIntent(R.id.widget_statusbar_root, refreshIntent(context, StatusBarWidgetProvider::class.java))
            manager.updateAppWidget(id, views)
        }
    }
}

// Zmanim for the user's location, computed offline. Tap refreshes.
class ZmanimWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> update(context, manager, id) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == REFRESH_ACTION) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ZmanimWidgetProvider::class.java))
            onUpdate(context, manager, ids)
        }
    }

    companion object {
        fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_zmanim)
            val loc = GeoWeather.lastLocation(context)
            val body = if (loc == null) {
                "Allow Location for Supernova and tap to refresh.\nSunrise and sunset need your position."
            } else {
                val z = GeoWeather.zmanim(loc.lat, loc.lon)
                listOf(
                    "Alos Hashachar" to z.alos,
                    "Sunrise" to z.sunrise,
                    "Sof Zman Shema" to z.shemaLatest,
                    "Chatzos" to z.chatzos,
                    "Mincha Gedola" to z.minchaGedola,
                    "Sunset" to z.sunset,
                    "Tzeis" to z.tzeis
                ).joinToString("\n") { "${it.first}: ${GeoWeather.formatTime(it.second)}" }
            }
            views.setTextViewText(R.id.widget_zmanim_body, body)
            views.setOnClickPendingIntent(R.id.widget_zmanim_root, refreshIntent(context, ZmanimWidgetProvider::class.java))
            manager.updateAppWidget(id, views)
        }
    }
}

// Weather for the user's location from Open-Meteo (free, no key). Tap refreshes.
class WeatherWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val weather = GeoWeather.weather(context).getOrNull()
                ids.forEach { id ->
                    val views = RemoteViews(context.packageName, R.layout.widget_weather)
                    val body = if (weather == null) {
                        "Allow Location for Supernova, then tap to refresh."
                    } else {
                        "${weather.label}\n" +
                            "${"%.0f".format(weather.tempC)}°C  (${"%.0f".format(weather.tempF)}°F)\n" +
                            SimpleDateFormat("EEE h:mm a", Locale.getDefault()).format(Date())
                    }
                    views.setTextViewText(R.id.widget_weather_body, body)
                    views.setOnClickPendingIntent(
                        R.id.widget_weather_root,
                        refreshIntent(context, WeatherWidgetProvider::class.java)
                    )
                    manager.updateAppWidget(id, views)
                }
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == REFRESH_ACTION) {
            // Battery level changes are a good moment to re-read the sky.
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, WeatherWidgetProvider::class.java))
            if (ids.isNotEmpty()) onUpdate(context, manager, ids)
        } else if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
            Unit
        }
    }

    companion object {
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val intent = Intent(context, WeatherWidgetProvider::class.java)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_IDS,
                    manager.getAppWidgetIds(ComponentName(context, WeatherWidgetProvider::class.java))
                )
            context.sendBroadcast(intent)
        }

        fun filter(): IntentFilter = IntentFilter(REFRESH_ACTION)
    }
}
