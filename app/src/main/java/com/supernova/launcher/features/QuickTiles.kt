package com.supernova.launcher.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.RemoteViews
import com.supernova.launcher.R

// One switch of the Quick tiles widget: what it says, its icon, and the
// screen (or panel) it opens.
data class QuickTile(
    val id: String,
    val label: String,
    val icon: Int,
    val action: String
)

// The tiles the widget can show, and the ones it shows until the user picks.
object QuickTiles {

    val ALL = listOf(
        QuickTile("wifi", "Wi-Fi", R.drawable.ic_set_wifi, "android.settings.panel.action.WIFI"),
        QuickTile("internet", "Internet", R.drawable.ic_set_signal,
            "android.settings.panel.action.INTERNET_CONNECTIVITY"),
        QuickTile("bluetooth", "Bluetooth", R.drawable.ic_set_bluetooth,
            "android.settings.panel.action.BLUETOOTH"),
        QuickTile("airplane", "Airplane mode", R.drawable.ic_set_airplane, Settings.ACTION_AIRPLANE_MODE_SETTINGS),
        QuickTile("dnd", "Do not disturb", R.drawable.ic_set_bell, "android.settings.ZEN_MODE_SETTINGS"),
        QuickTile("volume", "Sound", R.drawable.ic_set_sound, "android.settings.panel.action.VOLUME"),
        QuickTile("battery", "Battery", R.drawable.ic_set_battery, Settings.ACTION_BATTERY_SAVER_SETTINGS),
        QuickTile("display", "Display", R.drawable.ic_set_display, Settings.ACTION_DISPLAY_SETTINGS),
        QuickTile("hotspot", "Hotspot", R.drawable.ic_set_wifi, "android.settings.TETHER_SETTINGS"),
        QuickTile("location", "Location", R.drawable.ic_set_pin, Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        QuickTile("privacy", "Privacy", R.drawable.ic_set_eye, Settings.ACTION_PRIVACY_SETTINGS),
        QuickTile("apps", "Apps", R.drawable.ic_settings_icons, Settings.ACTION_APPLICATION_SETTINGS),
        QuickTile("settings", "Settings", R.drawable.ic_menu_settings, Settings.ACTION_SETTINGS)
    )

    val DEFAULTS = listOf("wifi", "bluetooth", "airplane", "dnd", "battery", "volume", "settings")

    fun byId(id: String): QuickTile? = ALL.firstOrNull { it.id == id }

    // In the user's order; the defaults until they choose.
    fun selected(context: Context): List<QuickTile> =
        FeatureStore.quickTiles(context).mapNotNull(::byId).ifEmpty { DEFAULTS.mapNotNull(::byId) }

    fun intent(context: Context, tile: QuickTile): Intent =
        Intent(tile.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

// The Quick tiles widget: the phone's top switches as a widget, which ones (and
// their order) chosen by the user. Long-press the widget and open its settings
// (or tap Edit tiles) to change them again.
class QuickTilesWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> update(context, manager, id) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val refresh = intent.action == Intent.ACTION_USER_PRESENT ||
            intent.action == Intent.ACTION_SCREEN_ON ||
            intent.action == ACTION_REFRESH
        if (!refresh) return
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            android.content.ComponentName(context, QuickTilesWidgetProvider::class.java)
        )
        onUpdate(context, manager, ids)
    }

    companion object {
        const val ACTION_REFRESH = "com.supernova.launcher.features.QUICK_TILES_REFRESH"

        fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_quick_tiles)
            views.removeAllViews(R.id.quick_tiles_container)
            QuickTiles.selected(context).forEach { tile ->
                val row = RemoteViews(context.packageName, R.layout.widget_quick_tile)
                row.setImageViewResource(R.id.quick_tile_icon, tile.icon)
                row.setTextViewText(R.id.quick_tile_label, tile.label)
                runCatching {
                    row.setOnClickPendingIntent(
                        R.id.quick_tile_root,
                        PendingIntent.getActivity(
                            context, ("quick_" + tile.id).hashCode(),
                            QuickTiles.intent(context, tile),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                }
                views.addView(R.id.quick_tiles_container, row)
            }
            runCatching {
                views.setOnClickPendingIntent(
                    R.id.quick_tiles_edit,
                    PendingIntent.getActivity(
                        context, 9301 + id,
                        Intent(context, QuickTilesConfigActivity::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            manager.updateAppWidget(id, views)
        }
    }
}
