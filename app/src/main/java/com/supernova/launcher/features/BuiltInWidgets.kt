package com.supernova.launcher.features

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.BatteryManager
import android.os.Build
import android.telephony.TelephonyManager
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

// Root tap: with location permission, refresh; without it, ask for it via
// the trampoline activity (widgets cannot prompt on their own).
private fun rootTapIntent(context: Context, provider: Class<*>): PendingIntent {
    if (!GeoWeather.hasLocationPermission(context)) {
        val intent = Intent(context, LocationTrampolineActivity::class.java)
        return PendingIntent.getActivity(
            context, provider.name.hashCode() + 7, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
    return refreshIntent(context, provider)
}

internal fun applyBlend(views: RemoteViews, rootRes: Int, context: Context, widgetId: Int) {
    // 0 keeps the card; 100 leaves no background at all; between them the
    // card fades out in steps (the blend bar in Add widget).
    val amount = if (FeatureStore.widgetBlendAmount(context, widgetId) > 0) {
        FeatureStore.widgetBlendAmount(context, widgetId)
    } else if (FeatureStore.widgetBlend(context, widgetId)) 100 else 0
    val level = ((amount + 5) / 10).coerceIn(0, 10)
    if (level == 0) return
    // Direct references, so resource shrinking keeps the faded cards.
    val res = when (level) {
        1 -> R.drawable.bg_nova_widget_card_1
        2 -> R.drawable.bg_nova_widget_card_2
        3 -> R.drawable.bg_nova_widget_card_3
        4 -> R.drawable.bg_nova_widget_card_4
        5 -> R.drawable.bg_nova_widget_card_5
        6 -> R.drawable.bg_nova_widget_card_6
        7 -> R.drawable.bg_nova_widget_card_7
        8 -> R.drawable.bg_nova_widget_card_8
        9 -> R.drawable.bg_nova_widget_card_9
        else -> android.R.color.transparent
    }
    views.setInt(rootRes, "setBackgroundResource", res)
}

private fun batteryState(context: Context): Pair<Int, String> {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    return level to if (charging) "Charging" else "Battery"
}

// A status bar drawn as a widget: clock, date, next alarm, carrier and
// battery with its charging state. Tap refreshes.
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
                WeatherUnits.clock(context, Date())
            )
            views.setTextViewText(
                R.id.widget_statusbar_date,
                SimpleDateFormat("EEEE d MMM", Locale.getDefault()).format(Date())
            )
            val (pct, state) = batteryState(context)
            views.setTextViewText(R.id.widget_statusbar_battery, if (pct >= 0) "$pct%" else "--%")
            views.setTextViewText(R.id.widget_statusbar_state, state)
            val alarmAt = runCatching {
                context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime
            }.getOrNull()
            views.setTextViewText(
                R.id.widget_statusbar_alarm,
                alarmAt?.let {
                    "Alarm " + SimpleDateFormat(
                        if (WeatherUnits.clock24(context)) "EEE HH:mm" else "EEE h:mm a",
                        Locale.getDefault()
                    ).format(Date(it))
                }
                    ?: "No alarm set"
            )
            val carrier = runCatching {
                context.getSystemService(TelephonyManager::class.java)?.networkOperatorName
            }.getOrNull().orEmpty()
            views.setTextViewText(R.id.widget_statusbar_carrier, carrier)
            applyBlend(views, R.id.widget_statusbar_root, context, id)
            views.setOnClickPendingIntent(R.id.widget_statusbar_root, refreshIntent(context, StatusBarWidgetProvider::class.java))
            manager.updateAppWidget(id, views)
        }
    }
}

// All the day's zmanim for the user's location: tap a row to set an alarm
// for it. The next zman is highlighted.
class ZmanimWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> update(context, manager, id) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            REFRESH_ACTION -> Unit
            DAY_PREV -> FeatureStore.setZmanimDayOffset(
                context, FeatureStore.zmanimDayOffset(context) - 1
            )
            DAY_NEXT -> FeatureStore.setZmanimDayOffset(
                context, FeatureStore.zmanimDayOffset(context) + 1
            )
            else -> return
        }
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, ZmanimWidgetProvider::class.java))
        onUpdate(context, manager, ids)
    }

    companion object {
        private const val DAY_PREV = "com.supernova.launcher.features.ZMAN_DAY_PREV"
        private const val DAY_NEXT = "com.supernova.launcher.features.ZMAN_DAY_NEXT"
        private val ROW_IDS = intArrayOf(
            R.id.zman_row_0, R.id.zman_row_1, R.id.zman_row_2, R.id.zman_row_3,
            R.id.zman_row_4, R.id.zman_row_5, R.id.zman_row_6, R.id.zman_row_7,
            R.id.zman_row_8, R.id.zman_row_9, R.id.zman_row_10
        )
        private val TIME_IDS = intArrayOf(
            R.id.zman_time_0, R.id.zman_time_1, R.id.zman_time_2, R.id.zman_time_3,
            R.id.zman_time_4, R.id.zman_time_5, R.id.zman_time_6, R.id.zman_time_7,
            R.id.zman_time_8, R.id.zman_time_9, R.id.zman_time_10
        )
        private val NAME_IDS = intArrayOf(
            R.id.zman_name_0, R.id.zman_name_1, R.id.zman_name_2, R.id.zman_name_3,
            R.id.zman_name_4, R.id.zman_name_5, R.id.zman_name_6, R.id.zman_name_7,
            R.id.zman_name_8, R.id.zman_name_9, R.id.zman_name_10
        )

        fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_zmanim)
            val loc = GeoWeather.lastLocation(context) ?: FeatureStore.cachedLocation(context)
            if (loc != null) FeatureStore.saveLastLocation(context, loc.lat, loc.lon)
            // The day shown: today by default, with < and > for another one.
            val offset = FeatureStore.zmanimDayOffset(context)
            val day = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, offset) }.time
            val zmanim = loc?.let { GeoWeather.zmanim(it.lat, it.lon, day) }
            val dateFormat = SimpleDateFormat(if (offset == 0) "'Today' · EEE d MMM" else "EEE d MMM", Locale.getDefault())
            views.setTextViewText(R.id.widget_zmanim_date, dateFormat.format(day))
            val prev = Intent(context, ZmanimWidgetProvider::class.java).setAction(DAY_PREV)
            val next = Intent(context, ZmanimWidgetProvider::class.java).setAction(DAY_NEXT)
            views.setOnClickPendingIntent(
                R.id.widget_zmanim_prev,
                PendingIntent.getBroadcast(context, 8101, prev,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
            views.setOnClickPendingIntent(
                R.id.widget_zmanim_next,
                PendingIntent.getBroadcast(context, 8102, next,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
            val now = Date()
            val all = zmanim?.all().orEmpty()
            var nextIndex = -1
            if (offset == 0) {
                all.forEachIndexed { index, (_, pair) ->
                    if (nextIndex < 0 && pair.second.after(now)) nextIndex = index
                }
            }
            all.forEachIndexed { index, (_, pair) ->
                val isNext = index == nextIndex
                views.setTextViewText(
                    TIME_IDS[index],
                    GeoWeather.formatTime(pair.second)
                )
                views.setTextColor(
                    TIME_IDS[index],
                    if (isNext) Color.parseColor("#FFD166") else Color.WHITE
                )
                views.setTextColor(
                    NAME_IDS[index],
                    if (isNext) Color.parseColor("#FFD166") else Color.parseColor("#E6FFFFFF")
                )
            }
            if (zmanim == null) {
                views.setTextViewText(
                    R.id.widget_zmanim_title,
                    if (GeoWeather.hasLocationPermission(context)) "Zmanim — tap to find your location"
                    else "Zmanim — tap to allow Location"
                )
            } else {
                views.setTextViewText(R.id.widget_zmanim_title, "Zmanim — tap a zman for an alarm")
            }
            all.forEachIndexed { index, (key, _) ->
                val tap = Intent(context, ZmanTapReceiver::class.java)
                    .putExtra(ZmanTapReceiver.EXTRA_KEY, key)
                val pi = PendingIntent.getBroadcast(
                    context, ("zmanrow_" + key).hashCode(), tap,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(ROW_IDS[index], pi)
            }
            applyBlend(views, R.id.widget_zmanim_root, context, id)
            views.setOnClickPendingIntent(
                R.id.widget_zmanim_title,
                rootTapIntent(context, ZmanimWidgetProvider::class.java)
            )
            manager.updateAppWidget(id, views)
        }
    }
}

// Current weather with a condition icon and the coming hours, from the
// user's location (Open-Meteo, free). Tap refreshes (or asks Location).
class WeatherWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val weather = GeoWeather.weather(context).getOrNull()
                if (weather != null) {
                    FeatureStore.saveLastLocation(context, weather.latLon.lat, weather.latLon.lon)
                }
                val hourly = GeoWeather.hourly(context).getOrNull().orEmpty()
                ids.forEach { id ->
                    val views = RemoteViews(context.packageName, R.layout.widget_weather)
                    views.removeAllViews(R.id.widget_weather_hours)
                    if (weather == null) {
                        views.setInt(R.id.widget_weather_root, "setBackgroundResource", R.drawable.bg_wx_cloudy)
                        views.setTextViewText(
                            R.id.widget_weather_temp,
                            if (WeatherUnits.fahrenheit(context)) "--°F" else "--°C"
                        )
                        views.setTextViewText(R.id.widget_weather_body, "Allow Location for weather")
                        views.setTextViewText(R.id.widget_weather_extra, "")
                    } else {
                        views.setInt(
                            R.id.widget_weather_root, "setBackgroundResource",
                            weatherBackground(weather.condition)
                        )
                        views.setImageViewResource(R.id.widget_weather_icon, iconFor(weather.condition, weather.isDay))
                        views.setTextViewText(
                            R.id.widget_weather_temp,
                            WeatherUnits.temp(context, weather.tempC)
                        )
                        views.setTextViewText(R.id.widget_weather_body, weather.label)
                        views.setTextViewText(
                            R.id.widget_weather_extra,
                            buildString {
                                if (weather.humidity > 0) append("Humidity ").append(weather.humidity).append("%")
                                if (weather.feelsC != weather.tempC) {
                                    if (isNotEmpty()) append("  ·  ")
                                    append("Feels ").append(WeatherUnits.temp(context, weather.feelsC))
                                }
                                if (weather.windKmh > 0) {
                                    if (isNotEmpty()) append("  ·  ")
                                    val wind = if (WeatherUnits.fahrenheit(context)) {
                                        "${(weather.windKmh * 0.621371).toInt()} mph"
                                    } else "${weather.windKmh.toInt()} km/h"
                                    append("Wind ").append(wind)
                                }
                            }
                        )
                        hourly.take(6).forEach { hour ->
                            val cell = RemoteViews(context.packageName, R.layout.widget_weather_hour)
                            cell.setTextViewText(
                                R.id.widget_hour_time,
                                WeatherUnits.hourLabel(context, hour.label)
                            )
                            cell.setImageViewResource(R.id.widget_hour_icon, iconFor(hour.condition, true))
                            cell.setTextViewText(
                                R.id.widget_hour_temp,
                                WeatherUnits.shortTemp(context, hour.tempC)
                            )
                            views.addView(R.id.widget_weather_hours, cell)
                        }
                    }
                    applyBlend(views, R.id.widget_weather_root, context, id)
                    views.setOnClickPendingIntent(
                        R.id.widget_weather_root,
                        rootTapIntent(context, WeatherWidgetProvider::class.java)
                    )
                    manager.updateAppWidget(id, views)
                }
            } finally {
                pending.finish()
            }
        }
    }

    // The widget wears the weather it shows.
    private fun weatherBackground(condition: GeoWeather.Condition): Int = when (condition) {
        GeoWeather.Condition.SUNNY -> R.drawable.bg_wx_sunny
        GeoWeather.Condition.CLEAR_NIGHT -> R.drawable.bg_wx_clear_night
        GeoWeather.Condition.SUNSET_GLOW -> R.drawable.bg_wx_sunset
        GeoWeather.Condition.CLOUDY, GeoWeather.Condition.OVERCAST -> R.drawable.bg_wx_cloudy
        GeoWeather.Condition.RAIN, GeoWeather.Condition.DRIZZLE -> R.drawable.bg_wx_rain
        GeoWeather.Condition.SNOW -> R.drawable.bg_wx_snow
        GeoWeather.Condition.THUNDER -> R.drawable.bg_wx_thunder
        GeoWeather.Condition.FOG -> R.drawable.bg_wx_fog
        else -> R.drawable.bg_wx_cloudy
    }

    private fun iconFor(condition: GeoWeather.Condition, isDay: Boolean): Int = when (condition) {
        GeoWeather.Condition.SUNNY -> R.drawable.ic_wx_sun
        GeoWeather.Condition.CLEAR_NIGHT -> R.drawable.ic_wx_moon
        GeoWeather.Condition.CLOUDY, GeoWeather.Condition.OVERCAST -> R.drawable.ic_wx_cloud
        GeoWeather.Condition.RAIN -> R.drawable.ic_wx_rain
        GeoWeather.Condition.DRIZZLE -> R.drawable.ic_wx_rain
        GeoWeather.Condition.SNOW -> R.drawable.ic_wx_snow
        GeoWeather.Condition.THUNDER -> R.drawable.ic_wx_storm
        GeoWeather.Condition.FOG -> R.drawable.ic_wx_fog
        GeoWeather.Condition.SUNSET_GLOW -> R.drawable.ic_wx_sun
        GeoWeather.Condition.UNKNOWN -> if (isDay) R.drawable.ic_wx_sun else R.drawable.ic_wx_moon
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == REFRESH_ACTION) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, WeatherWidgetProvider::class.java))
            if (ids.isNotEmpty()) onUpdate(context, manager, ids)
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

// Kept for builds checking the SDK level of preview layouts.
internal val widgetPreviewApi31: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
