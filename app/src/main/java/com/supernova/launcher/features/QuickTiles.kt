package com.supernova.launcher.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.RemoteViews
import com.supernova.launcher.R

// One switch of the Quick tiles widget: what it says, its icon and what it
// opens when tapped.
data class QuickTile(
    val id: String,
    val label: String,
    val icon: Int,
    val open: (Context) -> Unit
)

// The tiles the widget can show, and the ones it shows until the user picks.
object QuickTiles {

    // Tries each action in turn (a panel may not exist on an older phone),
    // then falls back to the settings list.
    private fun open(context: Context, vararg actions: String) {
        actions.forEach { action ->
            val done = runCatching {
                context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (done) return
        }
        runCatching {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun openActivity(context: Context, cls: Class<*>) {
        runCatching {
            context.startActivity(Intent(context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    @Volatile
    private var torchOn = false

    // The flashlight, through the torch mode of a camera with a flash. No
    // preview opens; without the camera permission it says so.
    private fun toggleTorch(context: Context) {
        val manager = context.getSystemService(android.hardware.camera2.CameraManager::class.java)
        val id = runCatching {
            manager?.cameraIdList?.firstOrNull {
                manager.getCameraCharacteristics(it)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()
        if (manager == null || id == null) {
            android.widget.Toast.makeText(context, "No flashlight on this phone.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val next = !torchOn
        runCatching { manager.setTorchMode(id, next) }
            .onSuccess { torchOn = next }
            .onFailure {
                android.widget.Toast.makeText(
                    context, "Turn on the Camera permission for the flashlight.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                openActivity(context, AiActivity::class.java)
            }
    }

    val ALL: List<QuickTile> by lazy {
        listOf(
            QuickTile("wifi", "Wi-Fi", R.drawable.ic_set_wifi) {
                open(it, "android.settings.panel.action.WIFI", Settings.ACTION_WIFI_SETTINGS)
            },
            QuickTile("internet", "Internet", R.drawable.ic_set_signal) {
                open(it, "android.settings.panel.action.INTERNET_CONNECTIVITY", Settings.ACTION_WIRELESS_SETTINGS)
            },
            QuickTile("bluetooth", "Bluetooth", R.drawable.ic_set_bluetooth) {
                // The panel is Android 13+; older phones open Bluetooth settings.
                open(it, "android.settings.panel.action.BLUETOOTH", Settings.ACTION_BLUETOOTH_SETTINGS)
            },
            QuickTile("airplane", "Airplane mode", R.drawable.ic_set_airplane) {
                open(it, Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            },
            QuickTile("dnd", "Do not disturb", R.drawable.ic_set_bell) {
                open(it, "android.settings.ZEN_MODE_SETTINGS", Settings.ACTION_SOUND_SETTINGS)
            },
            QuickTile("flashlight", "Flashlight", R.drawable.ic_set_eye) {
                toggleTorch(it)
            },
            QuickTile("volume", "Sound", R.drawable.ic_set_sound) {
                open(it, "android.settings.panel.action.VOLUME", Settings.ACTION_SOUND_SETTINGS)
            },
            QuickTile("nfc", "NFC", R.drawable.ic_set_signal) {
                open(it, "android.settings.panel.action.NFC", "android.settings.NFC_SETTINGS")
            },
            QuickTile("battery", "Battery", R.drawable.ic_set_battery) {
                open(it, Settings.ACTION_BATTERY_SAVER_SETTINGS)
            },
            QuickTile("display", "Display", R.drawable.ic_set_display) {
                open(it, Settings.ACTION_DISPLAY_SETTINGS)
            },
            QuickTile("hotspot", "Hotspot", R.drawable.ic_set_wifi) {
                open(it, "android.settings.TETHER_SETTINGS")
            },
            QuickTile("location", "Location", R.drawable.ic_set_pin) {
                open(it, Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            },
            // Apps opens Phone Settings' own Apps area (locked apps out,
            // Safe Mode: allowed apps only) — never the system Apps screen.
            QuickTile("apps", "Apps", R.drawable.ic_settings_icons) {
                openActivity(it, PhoneAppsActivity::class.java)
            },
            QuickTile("alert", "Alarm and clock", R.drawable.ic_menu_limits) {
                open(it, "android.intent.action.SHOW_ALARMS", Settings.ACTION_SETTINGS)
            },
            QuickTile("safe", "Safe Mode", R.drawable.ic_feat_safe) {
                openActivity(it, SafeModeActivity::class.java)
            },
            QuickTile("stats", "Usage statistics", R.drawable.ic_feat_stats) {
                openActivity(it, UsageStatsActivity::class.java)
            },
            QuickTile("camera", "Camera", R.drawable.ic_safe_camera_tile) {
                openActivity(it, SafeCameraActivity::class.java)
            },
            QuickTile("notes", "Notes", R.drawable.ic_safe_notes_tile) {
                openActivity(it, NotesActivity::class.java)
            },
            // Settings opens the special Phone Settings area only.
            QuickTile("settings", "Settings", R.drawable.ic_menu_settings) {
                openActivity(it, PhoneSettingsActivity::class.java)
            }
        )
    }

    val DEFAULTS = listOf("wifi", "bluetooth", "airplane", "dnd", "flashlight", "battery", "settings")

    fun byId(id: String): QuickTile? = ALL.firstOrNull { it.id == id }

    // Tiles that may be offered or shown right now: usage statistics
    // stays out inside Safe Mode (its numbers there cover allowed apps
    // only, and the tile is not offered there at all).
    fun available(context: Context): List<QuickTile> =
        ALL.filter { !FeatureStore.safeLocked(context) || it.id != "stats" }

    // In the user's order; the defaults until they choose.
    fun selected(context: Context): List<QuickTile> {
        val allowed = available(context).map { it.id }.toSet()
        return FeatureStore.quickTiles(context).mapNotNull(::byId)
            .filter { it.id in allowed }
            .ifEmpty { DEFAULTS.mapNotNull(::byId) }
    }
}

// A tapped tile: the tile's action runs here, so it can fall back when a
// panel or settings screen is missing.
class QuickTileReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_TILE) ?: return
        runCatching { QuickTiles.byId(id)?.open?.invoke(context) }
    }

    companion object {
        const val EXTRA_TILE = "nova_quick_tile"

        fun pending(context: Context, tile: QuickTile): PendingIntent =
            PendingIntent.getBroadcast(
                context, ("quick_" + tile.id).hashCode(),
                Intent(context, QuickTileReceiver::class.java).putExtra(EXTRA_TILE, tile.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
    }
}

// The Quick tiles widget: the phone's top switches as a widget, which ones (and
// their order) chosen by the user. Edit tiles (or its settings) changes them
// again at any time.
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
            // A list, so the tiles scroll on the home screen.
            val serviceIntent = Intent(context, QuickTilesWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                data = android.net.Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.quick_tiles_list, serviceIntent)
            views.setEmptyView(R.id.quick_tiles_list, R.id.quick_tiles_empty)
            // A tapped row fills its tile's id into this template.
            val template = Intent(context, QuickTileReceiver::class.java)
            views.setPendingIntentTemplate(
                R.id.quick_tiles_list,
                PendingIntent.getBroadcast(
                    context, 9302, template,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
            )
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
            runCatching { manager.notifyAppWidgetViewDataChanged(id, R.id.quick_tiles_list) }
        }
    }
}

// The Quick tiles widget's scrolling rows.
class QuickTilesWidgetService : android.widget.RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        Factory(applicationContext, intent.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 0))

    private class Factory(
        private val context: Context,
        private val widgetId: Int = 0
    ) : RemoteViewsFactory {
        private var tiles: List<QuickTile> = emptyList()

        override fun onCreate() = Unit
        override fun onDataSetChanged() {
            tiles = QuickTiles.selected(context)
        }
        override fun onDestroy() {
            tiles = emptyList()
        }
        override fun getCount(): Int = tiles.size
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = position.toLong()
        override fun hasStableIds(): Boolean = false
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews? {
            val tile = tiles.getOrNull(position) ?: return null
            val row = RemoteViews(context.packageName, R.layout.widget_quick_tile)
            row.setImageViewResource(R.id.quick_tile_icon, tile.icon)
            row.setTextViewText(R.id.quick_tile_label, tile.label)
            applyTextScale(row, context, widgetId, mapOf(R.id.quick_tile_label to 13f))
            row.setOnClickFillInIntent(
                R.id.quick_tile_root,
                Intent().putExtra(QuickTileReceiver.EXTRA_TILE, tile.id)
            )
            return row
        }
    }
}
