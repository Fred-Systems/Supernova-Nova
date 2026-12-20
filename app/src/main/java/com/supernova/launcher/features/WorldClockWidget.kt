package com.supernova.launcher.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.supernova.launcher.R

// The world clock widget: a scrolling list of clocks for the cities the
// user chose, each in its own time zone, the day word under the time.
class WorldClockWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_world_clock)
            val serviceIntent = Intent(context, WorldClockWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.widget_world_clock_list, serviceIntent)
            views.setEmptyView(R.id.widget_world_clock_list, R.id.widget_world_clock_empty)
            views.setTextViewText(
                R.id.widget_world_clock_empty,
                context.getString(R.string.widget_world_clock_empty)
            )
            runCatching {
                views.setOnClickPendingIntent(
                    R.id.widget_world_clock_empty,
                    PendingIntent.getActivity(
                        context, 9501 + id,
                        Intent(context, WorldClockConfigActivity::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            runCatching {
                views.setOnClickPendingIntent(
                    R.id.widget_world_clock_edit,
                    PendingIntent.getActivity(
                        context, 9502 + id,
                        Intent(context, WorldClockConfigActivity::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            manager.updateAppWidget(id, views)
            runCatching { manager.notifyAppWidgetViewDataChanged(id, R.id.widget_world_clock_list) }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != Intent.ACTION_USER_PRESENT &&
            intent.action != Intent.ACTION_SCREEN_ON &&
            intent.action != ACTION_REFRESH
        ) return
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            android.content.ComponentName(context, WorldClockWidgetProvider::class.java)
        )
        onUpdate(context, manager, ids)
    }

    companion object {
        const val ACTION_REFRESH = "com.supernova.launcher.features.WORLD_CLOCK_REFRESH"
    }
}

// The world clock's scrolling rows.
class WorldClockWidgetService : android.widget.RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        Factory(applicationContext, intent.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 0))

    private class Factory(
        private val context: Context,
        private val widgetId: Int = 0
    ) : RemoteViewsFactory {
        private var cities: List<WorldCity> = emptyList()

        override fun onCreate() = Unit
        override fun onDataSetChanged() {
            cities = WorldCities.selected(context)
        }
        override fun onDestroy() {
            cities = emptyList()
        }
        override fun getCount(): Int = cities.size
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = position.toLong()
        override fun hasStableIds(): Boolean = false
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews? {
            val city = cities.getOrNull(position) ?: return null
            val views = RemoteViews(context.packageName, R.layout.widget_world_clock_row)
            views.setTextViewText(R.id.world_clock_city, city.label)
            views.setTextViewText(
                R.id.world_clock_time,
                WeatherUnits.clockIn(context, city.zoneId)
            )
            views.setTextViewText(
                R.id.world_clock_day,
                WeatherUnits.dayWord(city.zoneId)
            )
            applyTextScale(
                views, context, widgetId,
                mapOf(
                    R.id.world_clock_city to 14f,
                    R.id.world_clock_time to 16f,
                    R.id.world_clock_day to 10f
                )
            )
            return views
        }
    }
}

data class WorldCity(val id: String, val label: String, val zoneId: String)

// The cities a world clock can show, and the ones it shows until picked.
object WorldCities {

    val ALL = listOf(
        WorldCity("jerusalem", "Jerusalem", "Asia/Jerusalem"),
        WorldCity("newyork", "New York", "America/New_York"),
        WorldCity("losangeles", "Los Angeles", "America/Los_Angeles"),
        WorldCity("london", "London", "Europe/London"),
        WorldCity("paris", "Paris", "Europe/Paris"),
        WorldCity("berlin", "Berlin", "Europe/Berlin"),
        WorldCity("dubai", "Dubai", "Asia/Dubai"),
        WorldCity("india", "India", "Asia/Kolkata"),
        WorldCity("tokyo", "Tokyo", "Asia/Tokyo"),
        WorldCity("sydney", "Sydney", "Australia/Sydney"),
        WorldCity("toronto", "Toronto", "America/Toronto"),
        WorldCity("chicago", "Chicago", "America/Chicago"),
        WorldCity("saopaulo", "São Paulo", "America/Sao_Paulo"),
        WorldCity("capetown", "Cape Town", "Africa/Johannesburg")
    )

    val DEFAULTS = listOf("jerusalem", "newyork", "london", "tokyo")

    fun byId(id: String): WorldCity? = ALL.firstOrNull { it.id == id }

    fun selected(context: Context): List<WorldCity> =
        FeatureStore.worldClockCities(context).mapNotNull(::byId)
            .ifEmpty { DEFAULTS.mapNotNull(::byId) }
}
