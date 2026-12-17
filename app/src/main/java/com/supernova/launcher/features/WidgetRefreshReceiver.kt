package com.supernova.launcher.features

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.supernova.launcher.R

// Redraws every Supernova widget after an app update or a reboot: a host
// keeps blank views when the RemoteViews can no longer be applied by itself.
class WidgetRefreshReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val manager = AppWidgetManager.getInstance(context)
        listOf(
            NovaHomeWidgetProvider::class.java,
            WeatherWidgetProvider::class.java,
            ZmanimWidgetProvider::class.java,
            StatusBarWidgetProvider::class.java,
            QuickTilesWidgetProvider::class.java,
            WorldClockWidgetProvider::class.java,
            CarouselWidgetProvider::class.java,
            ClockWidgetProvider::class.java
        ).forEach { provider ->
            val ids = manager.getAppWidgetIds(ComponentName(context, provider))
            if (ids.isEmpty()) return@forEach
            runCatching {
                context.sendBroadcast(
                    Intent(context, provider)
                        .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                )
            }
        }
        // The list-backed widgets reload their rows too.
        listOf(
            ZmanimWidgetProvider::class.java to R.id.widget_zmanim_list,
            NotificationWidgetProvider::class.java to R.id.widget_notifications_list,
            QuickTilesWidgetProvider::class.java to R.id.quick_tiles_list,
            WorldClockWidgetProvider::class.java to R.id.widget_world_clock_list,
            CarouselWidgetProvider::class.java to R.id.carousel_flipper
        ).forEach { (provider, listId) ->
            val ids = manager.getAppWidgetIds(ComponentName(context, provider))
            if (ids.isNotEmpty()) runCatching { manager.notifyAppWidgetViewDataChanged(ids, listId) }
        }
    }
}
