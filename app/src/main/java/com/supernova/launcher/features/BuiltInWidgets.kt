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
import android.view.View
import android.widget.RemoteViews
import com.supernova.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val REFRESH_ACTION = "com.supernova.launcher.features.WIDGET_REFRESH"

// A refresh: the widget's own tap, or the phone being opened (so the time,
// weather and zmanim are current without waiting for the half-hour update).
private fun isRefreshAction(action: String?): Boolean =
    action == REFRESH_ACTION || action == Intent.ACTION_USER_PRESENT || action == Intent.ACTION_SCREEN_ON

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

// Scales a Strata widget's text (never its size) by the factor picked in
// its edit menu. sizes maps view id -> the layout's text size in sp.
internal fun applyTextScale(
    views: RemoteViews,
    context: Context,
    widgetId: Int,
    sizes: Map<Int, Float>
) {
    val scale = FeatureStore.widgetTextScale(context, widgetId)
    if (scale == 1f) return
    sizes.forEach { (res, baseSp) ->
        views.setTextViewTextSize(res, android.util.TypedValue.COMPLEX_UNIT_SP, baseSp * scale)
    }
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
        if (isRefreshAction(intent.action)) {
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
            applyTextScale(
                views, context, id,
                mapOf(
                    R.id.widget_statusbar_clock to 24f,
                    R.id.widget_statusbar_date to 13f,
                    R.id.widget_statusbar_alarm to 11f,
                    R.id.widget_statusbar_carrier to 11f,
                    R.id.widget_statusbar_battery to 16f,
                    R.id.widget_statusbar_state to 11f
                )
            )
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
            REFRESH_ACTION, Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> Unit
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

        fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_zmanim)
            // The day shown: today by default, with < and > for another one.
            val offset = FeatureStore.zmanimDayOffset(context)
            val day = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, offset) }.time
            val dateFormat = SimpleDateFormat(
                if (offset == 0) "'Today' · EEE d MMM" else "EEE d MMM", Locale.getDefault()
            )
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
            // The list is a collection widget, so it scrolls on the home screen.
            val serviceIntent = Intent(context, ZmanimWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                data = android.net.Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.widget_zmanim_list, serviceIntent)
            views.setEmptyView(R.id.widget_zmanim_list, R.id.widget_zmanim_empty)
            views.setTextViewText(
                R.id.widget_zmanim_empty,
                if (GeoWeather.hasLocationPermission(context)) "Tap the title to find your location"
                else "Tap the title to allow Location"
            )
            // A row opens its zman's alarm screen through this template.
            val template = Intent(context, ZmanTapReceiver::class.java)
            views.setPendingIntentTemplate(
                R.id.widget_zmanim_list,
                PendingIntent.getBroadcast(context, 8103, template,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            )
            applyBlend(views, R.id.widget_zmanim_root, context, id)
            applyTextScale(
                views, context, id,
                mapOf(
                    R.id.widget_zmanim_title to 14f,
                    R.id.widget_zmanim_date to 15f,
                    R.id.widget_zmanim_empty to 12f
                )
            )
            views.setOnClickPendingIntent(
                R.id.widget_zmanim_title,
                rootTapIntent(context, ZmanimWidgetProvider::class.java)
            )
            manager.updateAppWidget(id, views)
            // The rows are rebuilt so the next zman lights up as time passes.
            runCatching { manager.notifyAppWidgetViewDataChanged(id, R.id.widget_zmanim_list) }
        }
    }
}

// The Zmanim widget's scrolling list: every zman of the chosen day, the next
// one lit, each row opening its alarm screen.
class ZmanimWidgetService : android.widget.RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        Factory(applicationContext, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))

    private class Factory(
        private val context: Context,
        private val widgetId: Int = 0
    ) : RemoteViewsFactory {
        private data class Row(val key: String, val name: String, val time: String, val isNext: Boolean)

        private var rows: List<Row> = emptyList()

        override fun onCreate() = Unit

        override fun onDataSetChanged() {
            val loc = GeoWeather.lastLocation(context) ?: FeatureStore.cachedLocation(context)
            if (loc != null) FeatureStore.saveLastLocation(context, loc.lat, loc.lon)
            val offset = FeatureStore.zmanimDayOffset(context)
            val day = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, offset) }.time
            val all = loc?.let { GeoWeather.zmanim(it.lat, it.lon, day) }?.all().orEmpty()
            val now = Date()
            val nextIndex = if (offset == 0) all.indexOfFirst { it.second.second.after(now) } else -1
            rows = all.mapIndexed { index, (key, pair) ->
                Row(key, pair.first, GeoWeather.formatTime(pair.second), index == nextIndex)
            }
        }

        override fun onDestroy() {
            rows = emptyList()
        }

        override fun getCount(): Int = rows.size
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = position.toLong()
        override fun hasStableIds(): Boolean = false
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews? {
            val row = rows.getOrNull(position) ?: return null
            val views = RemoteViews(context.packageName, R.layout.widget_zmanim_row)
            views.setTextViewText(R.id.zman_row_name, row.name)
            views.setTextViewText(R.id.zman_row_time, row.time)
            applyTextScale(
                views, context, widgetId,
                mapOf(R.id.zman_row_name to 13f, R.id.zman_row_time to 13f)
            )
            val lit = Color.parseColor("#FFD166")
            views.setTextColor(R.id.zman_row_name, if (row.isNext) lit else Color.parseColor("#E6FFFFFF"))
            views.setTextColor(R.id.zman_row_time, if (row.isNext) lit else Color.WHITE)
            views.setOnClickFillInIntent(
                R.id.zman_row_root,
                Intent().putExtra(ZmanTapReceiver.EXTRA_KEY, row.key)
            )
            return views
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
                    // Background mode (the widget's menu): 0 standard card,
                    // 1 the weather picture, 2 the live weather photo with
                    // the current weather drawn over it.
                    val bgMode = FeatureStore.weatherWidgetMode(context, id)
                    fun applyBackground() {
                        when {
                            weather == null || bgMode == 0 -> {
                                views.setInt(
                                    R.id.widget_weather_root, "setBackgroundResource",
                                    R.drawable.bg_nova_widget_card
                                )
                                views.setViewVisibility(R.id.widget_weather_bg, View.GONE)
                            }
                            bgMode == 2 -> {
                                val live = liveBackdropBitmap(context, weather)
                                if (live != null) {
                                    // No card behind it: the live picture
                                    // fills the whole widget, edge to edge.
                                    views.setInt(
                                        R.id.widget_weather_root, "setBackgroundResource",
                                        R.drawable.bg_transparent
                                    )
                                    views.setImageViewBitmap(R.id.widget_weather_bg, live)
                                    views.setViewVisibility(R.id.widget_weather_bg, View.VISIBLE)
                                } else {
                                    views.setInt(
                                        R.id.widget_weather_root, "setBackgroundResource",
                                        weatherBackground(weather.condition)
                                    )
                                    views.setViewVisibility(R.id.widget_weather_bg, View.GONE)
                                }
                            }
                            else -> {
                                views.setInt(
                                    R.id.widget_weather_root, "setBackgroundResource",
                                    weatherBackground(weather.condition)
                                )
                                views.setViewVisibility(R.id.widget_weather_bg, View.GONE)
                            }
                        }
                    }
                    if (weather == null) {
                        if (bgMode == 1) {
                            views.setInt(R.id.widget_weather_root, "setBackgroundResource", R.drawable.bg_wx_cloudy)
                        } else {
                            views.setInt(R.id.widget_weather_root, "setBackgroundResource", R.drawable.bg_nova_widget_card)
                        }
                        views.setViewVisibility(R.id.widget_weather_bg, View.GONE)
                        views.setTextViewText(
                            R.id.widget_weather_temp,
                            if (WeatherUnits.fahrenheit(context)) "--°F" else "--°C"
                        )
                        views.setTextViewText(R.id.widget_weather_body, "Allow Location for weather")
                        views.setTextViewText(R.id.widget_weather_extra, "")
                        views.setTextViewText(R.id.widget_weather_sun, "")
                    } else {
                        applyBackground()
                        views.setImageViewResource(R.id.widget_weather_icon, iconFor(weather.condition, weather.isDay))
                        views.setTextViewText(
                            R.id.widget_weather_temp,
                            WeatherUnits.temp(context, weather.tempC)
                        )
                        views.setTextViewText(R.id.widget_weather_body, weather.label)
                        runCatching {
                            val z = GeoWeather.zmanim(weather.latLon.lat, weather.latLon.lon)
                            views.setTextViewText(
                                R.id.widget_weather_sun,
                                "Sunrise ${WeatherUnits.clock(context, z.sunrise)}" +
                                    "  ·  Sunset ${WeatherUnits.clock(context, z.sunset)}"
                            )
                        }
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
                    applyTextScale(
                        views, context, id,
                        mapOf(
                            R.id.widget_weather_temp to 36f,
                            R.id.widget_weather_body to 14f,
                            R.id.widget_weather_hours to 12f,
                            R.id.widget_weather_sun to 12f,
                            R.id.widget_weather_extra to 12f
                        )
                    )
                    views.setOnClickPendingIntent(
                        R.id.widget_weather_root,
                        rootTapIntent(context, WeatherWidgetProvider::class.java)
                    )
                    manager.updateAppWidget(id, views)
                }
            } finally {
                pending?.finish()
            }
        }
    }

    // The Live background: the current weather wallpaper photo with this
    // moment's weather drawn over it (rain streaks, snow, cloud blobs,
    // fog bands, stars, sun glow). Regenerated each update with a seed
    // that changes every quarter hour, so it visibly moves between
    // refreshes while staying one still bitmap for RemoteViews.
    private fun liveBackdropBitmap(context: Context, weather: GeoWeather.Weather): android.graphics.Bitmap? {
        val file = WeatherWallpapers.resolveFile(context, weather.code)
        val base = WeatherWallpapers.weatherBitmap(context, file, 720, 520) ?: return null
        val mutable = base.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        if (mutable !== base) base.recycle()
        val canvas = android.graphics.Canvas(mutable)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val seed = (System.currentTimeMillis() / (15 * 60 * 1000L)).toInt()
        val rnd = kotlin.random.Random(seed * 31 + weather.code)
        val w = mutable.width.toFloat()
        val h = mutable.height.toFloat()
        fun clouds(count: Int, alpha: Int) {
            paint.color = Color.WHITE
            repeat(count) {
                paint.alpha = (alpha * (0.6f + rnd.nextFloat() * 0.4f)).toInt()
                val cx = rnd.nextFloat() * w
                val cy = rnd.nextFloat() * h * 0.45f
                val r = w * (0.08f + rnd.nextFloat() * 0.12f)
                canvas.drawCircle(cx, cy, r * 0.5f, paint)
                canvas.drawCircle(cx + r * 0.4f, cy + r * 0.1f, r * 0.38f, paint)
                canvas.drawCircle(cx - r * 0.4f, cy + r * 0.1f, r * 0.34f, paint)
            }
        }
        when (weather.condition) {
            GeoWeather.Condition.RAIN, GeoWeather.Condition.DRIZZLE -> {
                clouds(5, 46)
                paint.color = Color.rgb(200, 220, 240)
                paint.strokeWidth = 1.6f
                repeat(if (weather.condition == GeoWeather.Condition.RAIN) 90 else 45) {
                    paint.alpha = 70 + rnd.nextInt(90)
                    val x = rnd.nextFloat() * w
                    val y = rnd.nextFloat() * h
                    val len = h * (0.05f + rnd.nextFloat() * 0.06f)
                    canvas.drawLine(x, y, x - len * 0.18f, y + len, paint)
                }
            }
            GeoWeather.Condition.THUNDER -> {
                clouds(7, 60)
                paint.color = Color.rgb(200, 220, 240)
                paint.strokeWidth = 1.8f
                repeat(110) {
                    paint.alpha = 80 + rnd.nextInt(100)
                    val x = rnd.nextFloat() * w
                    val y = rnd.nextFloat() * h
                    val len = h * (0.06f + rnd.nextFloat() * 0.07f)
                    canvas.drawLine(x, y, x - len * 0.22f, y + len, paint)
                }
            }
            GeoWeather.Condition.SNOW -> {
                clouds(4, 40)
                paint.color = Color.WHITE
                repeat(90) {
                    paint.alpha = 110 + rnd.nextInt(130)
                    canvas.drawCircle(
                        rnd.nextFloat() * w, rnd.nextFloat() * h,
                        1.5f + rnd.nextFloat() * 2.5f, paint
                    )
                }
            }
            GeoWeather.Condition.CLOUDY, GeoWeather.Condition.OVERCAST -> clouds(9, 64)
            GeoWeather.Condition.FOG -> {
                paint.color = Color.rgb(235, 235, 235)
                for (band in 0..3) {
                    paint.alpha = 52 + band * 18
                    val y = h * (0.4f + band * 0.16f) + rnd.nextFloat() * h * 0.04f
                    canvas.drawOval(
                        android.graphics.RectF(-w * 0.1f, y, w * 1.1f, y + h * 0.12f), paint
                    )
                }
            }
            GeoWeather.Condition.CLEAR_NIGHT -> {
                paint.color = Color.WHITE
                repeat(120) {
                    paint.alpha = 60 + rnd.nextInt(170)
                    canvas.drawCircle(
                        rnd.nextFloat() * w, rnd.nextFloat() * h * 0.75f,
                        1f + rnd.nextFloat() * 1.6f, paint
                    )
                }
            }
            GeoWeather.Condition.SUNNY, GeoWeather.Condition.SUNSET_GLOW -> {
                paint.color = if (weather.condition == GeoWeather.Condition.SUNSET_GLOW) {
                    Color.rgb(255, 190, 110)
                } else {
                    Color.rgb(255, 236, 170)
                }
                paint.alpha = 54
                canvas.drawCircle(w * 0.72f, h * 0.18f, w * 0.2f, paint)
                paint.alpha = 90
                canvas.drawCircle(w * 0.72f, h * 0.18f, w * 0.1f, paint)
                clouds(3, 30)
            }
            else -> clouds(5, 40)
        }
        paint.alpha = 255
        return mutable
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
        if (isRefreshAction(intent.action)) {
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
