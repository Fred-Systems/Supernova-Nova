package com.supernova.launcher.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import com.supernova.launcher.R
import kotlinx.coroutines.launch

// A beautiful clock widget: a live digital clock (following the 12/24-hour
// setting), the English date, the Hebrew date with this week's parsha, in a
// colour the user picks. Its own settings change the colour any time.
class ClockWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_clock)
            val color = try {
                Color.parseColor(FeatureStore.clockColor(context))
            } catch (e: Exception) {
                Color.WHITE
            }
            views.setTextColor(R.id.widget_clock_time, color)
            views.setTextColor(R.id.widget_clock_date, color)
            views.setTextColor(R.id.widget_clock_hebrew, color)
            // Blends into the wallpaper by default (70%); the setup slider
            // adjusts it. (This provider never applied the blend before.)
            FeatureStore.clockBlendAmount(context, id)
            applyBlend(views, R.id.widget_clock_root, context, id)
            applyTextScale(
                views, context, id,
                mapOf(
                    R.id.widget_clock_time to 40f,
                    R.id.widget_clock_date to 14f,
                    R.id.widget_clock_hebrew to 12f
                )
            )
            views.setTextViewText(
                R.id.widget_clock_date,
                com.supernova.launcher.AppFormat.date(context, System.currentTimeMillis(), "EEEEMMMd")
            )
            views.setTextViewText(
                R.id.widget_clock_hebrew,
                buildString {
                    val hebrew = HebrewCalendar.format()
                    if (hebrew.isNotBlank()) append(hebrew)
                    val parsha = FeatureStore.parsha(context)
                    if (parsha.isNotBlank()) {
                        if (isNotEmpty()) append("  ·  ")
                        append("Parashat ").append(parsha)
                    }
                }
            )
            runCatching {
                views.setOnClickPendingIntent(
                    R.id.widget_clock_root,
                    PendingIntent.getActivity(
                        context, 9701 + id,
                        Intent(context, ClockConfigActivity::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            manager.updateAppWidget(id, views)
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
            android.content.ComponentName(context, ClockWidgetProvider::class.java)
        )
        onUpdate(context, manager, ids)
        // The parsha is fetched once a week in the background, then redrawn.
        runCatching {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                if (FeatureStore.parshaStale(context) &&
                    Parsha.current(context).isNotBlank()
                ) {
                    onUpdate(context, manager, ids)
                }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.supernova.launcher.features.CLOCK_WIDGET_REFRESH"
    }
}
