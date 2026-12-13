package com.supernova.launcher.features

import android.content.Intent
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

    private data class Row(val title: String, val subtitle: String, val action: String?, val intent: Intent? = null, val icon: Int = com.supernova.launcher.R.drawable.ic_settings_default)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scrollColumn = NovaUi.root(this)
        scrollColumn.addView(NovaUi.title(this, "Phone settings"))
        scrollColumn.addView(NovaUi.body(this,
            "Supernova settings first, then every Android system setting. Hidden apps do not show here."))
        val listColumn = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        rows().forEach { row ->
            val line = NovaUi.row(this).apply {
                NovaUi.cardBackground(this@PhoneSettingsActivity, this)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = NovaUi.dp(this@PhoneSettingsActivity, 8) }
                setPadding(NovaUi.dp(this@PhoneSettingsActivity, 14), NovaUi.dp(this@PhoneSettingsActivity, 10),
                    NovaUi.dp(this@PhoneSettingsActivity, 12), NovaUi.dp(this@PhoneSettingsActivity, 10))
            }
            val icon = android.widget.ImageView(this).apply {
                setImageResource(row.icon)
                setColorFilter(NovaUi.primaryText(this@PhoneSettingsActivity))
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    NovaUi.dp(this@PhoneSettingsActivity, 24), NovaUi.dp(this@PhoneSettingsActivity, 24)
                )
            }
            val texts = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
            texts.addView(NovaUi.body(this, row.title, 16f, NovaUi.primaryText(this)))
            texts.addView(NovaUi.body(this, row.subtitle, 12f))
            val chevron = NovaUi.body(this, "›", 22f, NovaUi.secondaryText(this))
            line.addView(icon)
            line.addView(texts, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = NovaUi.dp(this@PhoneSettingsActivity, 12)
            })
            line.addView(chevron)
            line.setOnClickListener { open(row) }
            listColumn.addView(line)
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
            // Never fall back to the full Settings app: it would expose
            // every app, hidden ones included.
            toast("That screen is not available on this phone.")
        }
    }

    private fun rows(): List<Row> {
        val list = mutableListOf(
            Row("Supernova settings", "Home screen, drawer, feed, Nova", null,
                Intent(this, SettingsActivity::class.java), icon = com.supernova.launcher.R.drawable.ic_settings_home),
            Row("Nova AI", "Assistant, agent, providers and memory", null,
                Intent(this, AiActivity::class.java), icon = com.supernova.launcher.R.drawable.ic_feat_ai),
            Row("Safe Mode", "Locked area with a code", null,
                SafeModeActivity.enterIntent(this), icon = com.supernova.launcher.R.drawable.ic_feat_safe),
            Row("AI wallpapers", "Generate, save and set wallpapers", null,
                Intent(this, AiImageActivity::class.java), icon = com.supernova.launcher.R.drawable.ic_feat_image),
            Row("Usage statistics", "Time per app and category", null,
                Intent(this, UsageStatsActivity::class.java), icon = com.supernova.launcher.R.drawable.ic_feat_stats),
            Row("Updates", "Newer Supernova Nova releases", null,
                Intent(this, UpdatesActivity::class.java), icon = com.supernova.launcher.R.drawable.ic_feat_updates),
            Row("Apps", "Visible apps only — long-press for app settings", null,
                Intent(this, PhoneAppsActivity::class.java), icon = com.supernova.launcher.R.drawable.ic_settings_icons),
            Row("Locked apps", "Apps hidden by the admin", null,
                Intent(this, LockedAppsActivity::class.java), icon = com.supernova.launcher.R.drawable.ic_padlock),
            Row("App limits", "Focus, daily, weekly and bedtime limits", null,
                Intent(this, AppLimitsActivity::class.java), icon = com.supernova.launcher.R.drawable.ic_menu_limits),
            Row("Wi-Fi", "Networks and connections", "android.settings.WIFI_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_wifi),
            Row("Bluetooth", "Paired devices", "android.settings.BLUETOOTH_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_bluetooth),
            Row("Airplane mode", "All radios off or on", "android.settings.AIRPLANE_MODE_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_airplane),
            Row("Mobile data", "SIM and data usage", "android.settings.DATA_ROAMING_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_signal),
            Row("Hotspot and tethering", "Share your connection", "android.settings.TETHER_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_wifi),
            Row("Display", "Brightness, wallpaper, screen timeout", "android.settings.DISPLAY_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_display),
            Row("Wallpaper", "Choose a wallpaper", Intent.ACTION_SET_WALLPAPER, icon = com.supernova.launcher.R.drawable.ic_feat_image),
            Row("Sound and vibration", "Volume, ringtones, do not disturb", "android.settings.SOUND_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_sound),
            Row("Notifications", "App notifications and channels", "android.settings.APP_NOTIFICATION_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_bell),
            Row("Default apps", "Dialer, browser, home app", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_settings_icons),
            Row("Battery", "Battery saver and usage", "android.settings.BATTERY_SAVER_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_battery),
            Row("Storage", "Space by category", "android.settings.INTERNAL_STORAGE_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_storage),
            Row("Security", "Lock screen and credentials", "android.settings.SECURITY_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_feat_safe),
            Row("Location", "Location services and permissions", "android.settings.LOCATION_SOURCE_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_pin),
            Row("Privacy", "Permissions and privacy dashboard", "android.settings.PRIVACY_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_eye),
            Row("Accessibility", "Services like the Nova agent", "android.settings.ACCESSIBILITY_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_set_person),
            Row("Language and input", "Keyboard and languages", "android.settings.INPUT_METHOD_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_settings_language),
            Row("Date and time", "Automatic date and time zone", "android.settings.DATE_SETTINGS", icon = com.supernova.launcher.R.drawable.ic_menu_limits),
            Row("Accounts", "Sync and signed-in accounts", "android.settings.SYNC_SETTINGS"),
            Row("About phone", "Device info, legal and updates", "android.settings.DEVICE_INFO_SETTINGS"),
        )
        return list
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
