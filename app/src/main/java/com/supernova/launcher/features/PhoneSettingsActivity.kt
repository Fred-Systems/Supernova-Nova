package com.supernova.launcher.features

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.supernova.launcher.SettingsActivity

// The built-in phone settings app: every Android system settings screen in
// one honest list, Supernova's own screens at the top. It lists no apps, so
// apps hidden in the launcher never appear here either.
class PhoneSettingsActivity : AppCompatActivity() {

    private data class Row(val title: String, val subtitle: String, val action: String?, val intent: Intent? = null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scrollColumn = NovaUi.root(this)
        scrollColumn.addView(NovaUi.title(this, "Phone settings"))
        scrollColumn.addView(NovaUi.body(this,
            "Supernova settings first, then every Android system setting. Hidden apps do not show here."))
        val listColumn = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        rows().forEach { row ->
            listColumn.addView(NovaUi.button(this, row.title) {
                open(row)
            })
            listColumn.addView(NovaUi.body(this, row.subtitle, 12f))
        }
        val scroll = ScrollView(this).apply {
            addView(listColumn)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        scrollColumn.addView(scroll)
        setContentView(scrollColumn)
    }

    private fun open(row: Row) {
        val intent = row.intent ?: row.action?.let { action ->
            runCatching { Intent(action) }.getOrNull()
        }
        if (intent == null) { toast("That screen is not available on this phone."); return }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { startActivity(intent) }.isSuccess
        if (!ok) {
            // Fall back to the main settings screen.
            runCatching { startActivity(Intent("android.settings.SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            toast("Opening Settings instead.")
        }
    }

    private fun rows(): List<Row> {
        val list = mutableListOf(
            Row("Supernova settings", "Home screen, drawer, feed, Nova", null,
                Intent(this, SettingsActivity::class.java)),
            Row("Nova AI", "Assistant, agent, providers and memory", null,
                Intent(this, AiActivity::class.java)),
            Row("Safe Mode", "Locked area with a code", null,
                SafeModeActivity.enterIntent(this)),
            Row("AI wallpapers", "Generate, save and set wallpapers", null,
                Intent(this, AiImageActivity::class.java)),
            Row("Usage statistics", "Time per app and category", null,
                Intent(this, UsageStatsActivity::class.java)),
            Row("Updates", "Newer Supernova Nova releases", null,
                Intent(this, UpdatesActivity::class.java)),
            Row("All settings", "Android settings home", "android.settings.SETTINGS"),
            Row("Wi-Fi", "Networks and connections", "android.settings.WIFI_SETTINGS"),
            Row("Bluetooth", "Paired devices", "android.settings.BLUETOOTH_SETTINGS"),
            Row("Airplane mode", "All radios off or on", "android.settings.AIRPLANE_MODE_SETTINGS"),
            Row("Mobile data", "SIM and data usage", "android.settings.DATA_ROAMING_SETTINGS"),
            Row("Hotspot and tethering", "Share your connection", "android.settings.TETHER_SETTINGS"),
            Row("Display", "Brightness, wallpaper, screen timeout", "android.settings.DISPLAY_SETTINGS"),
            Row("Wallpaper", "Choose a wallpaper", Intent.ACTION_SET_WALLPAPER),
            Row("Sound and vibration", "Volume, ringtones, do not disturb", "android.settings.SOUND_SETTINGS"),
            Row("Notifications", "App notifications and channels", "android.settings.APP_NOTIFICATION_SETTINGS"),
            Row("Apps", "Installed apps and permissions", "android.settings.APPLICATION_SETTINGS"),
            Row("Default apps", "Dialer, browser, home app", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS"),
            Row("Battery", "Battery saver and usage", "android.settings.BATTERY_SAVER_SETTINGS"),
            Row("Storage", "Space by category", "android.settings.INTERNAL_STORAGE_SETTINGS"),
            Row("Security", "Lock screen and credentials", "android.settings.SECURITY_SETTINGS"),
            Row("Location", "Location services and permissions", "android.settings.LOCATION_SOURCE_SETTINGS"),
            Row("Privacy", "Permissions and privacy dashboard", "android.settings.PRIVACY_SETTINGS"),
            Row("Accessibility", "Services like the Nova agent", "android.settings.ACCESSIBILITY_SETTINGS"),
            Row("Language and input", "Keyboard and languages", "android.settings.INPUT_METHOD_SETTINGS"),
            Row("Date and time", "Automatic date and time zone", "android.settings.DATE_SETTINGS"),
            Row("Accounts", "Sync and signed-in accounts", "android.settings.SYNC_SETTINGS"),
            Row("Users", "Multiple users and profiles", "android.settings.USERS_SETTINGS"),
            Row("Cast", "Media devices", "android.settings.CAST_SETTINGS"),
            Row("Connected devices", "Bluetooth, NFC and more", "android.settings.CONNECTED_DEVICE_SETTINGS"),
            Row("System navigation", "Gestures and buttons", "android.settings.HOME_SETTINGS"),
            Row("About phone", "Device info, legal and updates", "android.settings.DEVICE_INFO_SETTINGS"),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            list.add(19, Row("Install unknown apps", "Which apps may install APKs (for updates)", "android.settings.MANAGE_UNKNOWN_APP_SOURCES"))
        }
        return list
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
