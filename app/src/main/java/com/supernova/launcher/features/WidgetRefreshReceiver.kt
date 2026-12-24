package com.supernova.launcher.features

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.supernova.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
            ClockWidgetProvider::class.java,
            AppsAreaWidgetProvider::class.java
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
            WorldClockWidgetProvider::class.java to R.id.widget_world_clock_list
        ).forEach { (provider, listId) ->
            val ids = manager.getAppWidgetIds(ComponentName(context, provider))
            if (ids.isNotEmpty()) runCatching { manager.notifyAppWidgetViewDataChanged(ids, listId) }
        }
        // Boot/update: re-pick the weather wallpaper image when auto is on.
        // The home role can also have been lost while the phone was off (or
        // through this very update): a notification offers it back.
        com.supernova.launcher.HomeRole.notifyIfLost(context)
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val prefs = (context.applicationContext as com.supernova.launcher.SupernovaApp)
                    .graph.preferences.snapshot()
                if (prefs.dynamicWallpaper || prefs.animatedWallpaper) {
                    WeatherWallpapers.refreshForUnlock(context.applicationContext)
                }
            } catch (e: Exception) {
                // Never let a wallpaper refresh break the redraw above.
            } finally {
                pending?.finish()
            }
        }
    }
}
