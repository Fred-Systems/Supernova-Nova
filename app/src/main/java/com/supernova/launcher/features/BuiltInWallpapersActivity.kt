package com.supernova.launcher.features

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.CheckBox
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaApp
import com.supernova.launcher.data.Pref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Built-in wallpapers, modern picker: the weather-and-time auto mode and
// the daily switch up top, then filter chips (Weather and Photos first —
// the newest additions), then a thumbnail grid. Tap a picture, choose
// where it goes (home, lock, drawer), and it is set.
class BuiltInWallpapersActivity : AppCompatActivity() {

    private var theme: String = "Weather"
    private lateinit var grid: GridLayout
    private lateinit var themeRow: LinearLayout
    private lateinit var statusView: android.widget.TextView
    private lateinit var dailyBox: CheckBox
    private lateinit var dailyThemeView: android.widget.TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val outer = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NovaUi.dp(this@BuiltInWallpapersActivity, 16), NovaUi.dp(this@BuiltInWallpapersActivity, 16),
                NovaUi.dp(this@BuiltInWallpapersActivity, 16), NovaUi.dp(this@BuiltInWallpapersActivity, 24))
        }
        outer.addView(root)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.gradientHeader(this@BuiltInWallpapersActivity, this)
        }
        header.addView(NovaUi.title(this, "Wallpapers", 24f).apply {
            setTextColor(android.graphics.Color.WHITE)
        })
        header.addView(NovaUi.body(this,
            "Weather scenes, photographs and drawn pictures. Tap one, then choose where it goes.", 14f,
            0xE6FFFFFF.toInt()))
        root.addView(header)

        // Weather and time based (auto), with its current state.
        val weatherCard = card(root)
        weatherCard.addView(NovaUi.title(this, "Weather and time based", 17f))
        statusView = NovaUi.body(this, weatherStatus(), 13f)
        weatherCard.addView(statusView)
        val weatherRow = NovaUi.row(this)
        weatherRow.addView(NovaUi.smallButton(this, "Use weather auto") { useWeatherAuto() })
        weatherRow.addView(NovaUi.smallButton(this, "Live weather") { useLiveWeather() })
        weatherCard.addView(weatherRow)

        // Switch daily.
        val dailyCard = card(root)
        dailyCard.addView(NovaUi.title(this, "Switch daily", 17f))
        dailyBox = CheckBox(this).apply {
            text = "A fresh wallpaper every day"
            isChecked = FeatureStore.dailyRandom(this@BuiltInWallpapersActivity)
            setTextColor(NovaUi.primaryText(this@BuiltInWallpapersActivity))
            setOnCheckedChangeListener { _, checked ->
                FeatureStore.setDailyRandom(this@BuiltInWallpapersActivity, checked)
                toast(if (checked) "Daily wallpaper on." else "Daily wallpaper off.")
            }
        }
        dailyCard.addView(dailyBox)
        dailyThemeView = NovaUi.body(this, dailyThemeLabel(), 13f)
        dailyCard.addView(dailyThemeView)
        dailyCard.addView(NovaUi.smallButton(this, "Daily from…") { pickDailyTheme() })

        // Filters: Weather and Photos lead.
        root.addView(NovaUi.title(this, "Browse", 17f).apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@BuiltInWallpapersActivity, 18) }
        })
        themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(themeRow)
        })

        grid = GridLayout(this).apply { columnCount = 3 }
        root.addView(grid)
        setContentView(outer)
        refreshThemes()
        refreshGrid()
    }

    private fun card(root: LinearLayout): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@BuiltInWallpapersActivity, this)
            setPadding(NovaUi.dp(this@BuiltInWallpapersActivity, 14), NovaUi.dp(this@BuiltInWallpapersActivity, 12), NovaUi.dp(this@BuiltInWallpapersActivity, 14), NovaUi.dp(this@BuiltInWallpapersActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@BuiltInWallpapersActivity, 14) }
        }
        root.addView(c)
        return c
    }

    private fun dailyThemeLabel(): String {
        val t = FeatureStore.dailyRandomTheme(this)
        return "Daily from: ${t.ifBlank { "All sections" }}"
    }

    private fun pickDailyTheme() {
        val themes = listOf("") + BuiltInWallpapers.THEMES
        NovaUi.menu(this, "Daily from", themes.map { it.ifBlank { "All sections" } }) { which ->
            FeatureStore.setDailyRandomTheme(this, themes[which])
            dailyThemeView.text = dailyThemeLabel()
        }
    }

    private fun useWeatherAuto() {
        lifecycleScope.launch {
            (application as SupernovaApp).graph.preferences.set(Pref.dynamicWallpaper, true)
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val result = WeatherWallpapers.enableAuto(this@BuiltInWallpapersActivity)
            withContext(Dispatchers.Main) {
                toast(
                    if (result.isSuccess) "Weather and time based — now: ${WeatherWallpapers.currentStateLabel(this@BuiltInWallpapersActivity)}"
                    else "Could not apply: ${result.exceptionOrNull()?.message ?: ""}"
                )
                statusView.text = weatherStatus()
            }
        }
    }

    private fun useLiveWeather() {
        FeatureStore.setLiveWeatherEffects(this, true)
        lifecycleScope.launch {
            (application as SupernovaApp).graph.preferences.set(Pref.animatedWallpaper, true)
        }
        val ok = runCatching {
            startActivity(
                android.content.Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(
                        android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                        android.content.ComponentName(this, WeatherLiveWallpaperService::class.java)
                    )
            )
        }.isSuccess
        toast(
            if (ok) "Pick the live weather wallpaper to turn it on."
            else "Could not open the live wallpaper picker."
        )
    }

    private fun refreshThemes() {
        themeRow.removeAllViews()
        (listOf("All") + BuiltInWallpapers.THEMES).forEach { name ->
            val chip = NovaUi.chip(this, name) {
                theme = name
                refreshThemes()
                refreshGrid()
            }
            if (name == theme) {
                chip.setTextColor(android.graphics.Color.WHITE)
                chip.background = getDrawable(com.supernova.launcher.R.drawable.bg_nova_dialog)
            }
            themeRow.addView(chip)
        }
    }

    private fun weatherStatus(): String {
        val applied = FeatureStore.weatherWpApplied(this)
        val appliedLabel = applied.takeIf { it.isNotBlank() }
            ?.let { " Applied now: ${WeatherWallpapers.labelOf(it)}." }.orEmpty()
        return if (FeatureStore.weatherWpMode(this) == "manual") {
            "Auto is off (a weather picture was picked by hand).$appliedLabel Tap “Use weather auto” to turn it back on."
        } else {
            "Auto is on — now: ${WeatherWallpapers.currentStateLabel(this)}.$appliedLabel"
        }
    }

    override fun onResume() {
        super.onResume()
        if (::statusView.isInitialized) statusView.text = weatherStatus()
        if (::dailyBox.isInitialized) dailyBox.isChecked = FeatureStore.dailyRandom(this)
        if (::dailyThemeView.isInitialized) dailyThemeView.text = dailyThemeLabel()
    }

    private fun refreshGrid() {
        if (::statusView.isInitialized) statusView.text = weatherStatus()
        val entries = BuiltInWallpapers.ofTheme(theme)
        grid.removeAllViews()
        val cellW = (resources.displayMetrics.widthPixels - NovaUi.dp(this, 44)) / 3
        val cellH = cellW * 16 / 9
        entries.forEach { entry ->
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                setPadding(NovaUi.dp(this@BuiltInWallpapersActivity, 3),
                    NovaUi.dp(this@BuiltInWallpapersActivity, 6),
                    NovaUi.dp(this@BuiltInWallpapersActivity, 3),
                    NovaUi.dp(this@BuiltInWallpapersActivity, 6))
            }
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = entry.name
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, NovaUi.dp(view.context, 10).toFloat())
                    }
                }
                layoutParams = LinearLayout.LayoutParams(cellW, cellH)
            }
            column.addView(image)
            column.addView(NovaUi.body(this, entry.name, 11f, NovaUi.primaryText(this)).apply {
                maxLines = 1
                gravity = android.view.Gravity.CENTER
            })
            column.setOnClickListener { chooseTargets(entry) }
            grid.addView(column, GridLayout.LayoutParams().apply { width = cellW })
            lifecycleScope.launch(Dispatchers.Default) {
                val thumb = BuiltInWallpapers.render(this@BuiltInWallpapersActivity, entry, 270, 480)
                withContext(Dispatchers.Main) { image.setImageBitmap(thumb) }
            }
        }
    }

    // Where this wallpaper goes: home, lock, drawer (any mix).
    private fun chooseTargets(entry: BuiltInWallpapers.Entry) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this, "${entry.name} · ${entry.theme}"))
        fun box(label: String, checked: Boolean) = CheckBox(this).apply {
            text = label
            isChecked = checked
            setTextColor(NovaUi.primaryText(this@BuiltInWallpapersActivity))
        }
        val home = box("Home screen", true)
        val lock = box("Lock screen", true)
        val drawer = box("App drawer", false)
        column.addView(home); column.addView(lock); column.addView(drawer)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Set wallpaper") {
            if (!home.isChecked && !lock.isChecked && !drawer.isChecked) {
                toast("Tick at least one place first.")
            } else {
                dlg?.dismiss()
                apply(entry, home.isChecked, lock.isChecked, drawer.isChecked)
            }
        })
        dlg = NovaUi.dialog(this, "Where does it go?", column)
    }

    private fun apply(entry: BuiltInWallpapers.Entry, home: Boolean, lock: Boolean, drawer: Boolean) {
        toast("Setting ${entry.name}...")
        // A weather picture picked by hand: a manual choice (auto off).
        if (entry.theme == "Weather" && entry.asset.isNotBlank()) {
            val file = entry.asset.substringAfterLast('/')
            lifecycleScope.launch(Dispatchers.IO) {
                val result = WeatherWallpapers.applyFile(
                    this@BuiltInWallpapersActivity, file, home, lock, drawer, manual = true
                )
                withContext(Dispatchers.Main) {
                    toast(
                        if (result.isSuccess) "${WeatherWallpapers.labelOf(file)} is your wallpaper."
                        else "Could not set it."
                    )
                    if (::statusView.isInitialized) statusView.text = weatherStatus()
                }
            }
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val metrics = resources.displayMetrics
            val bitmap: Bitmap = BuiltInWallpapers.render(
                this@BuiltInWallpapersActivity, entry, metrics.widthPixels, metrics.heightPixels
            )
            var ok = true
            if (home || lock) {
                var flags = 0
                if (home) flags = flags or android.app.WallpaperManager.FLAG_SYSTEM
                if (lock) flags = flags or android.app.WallpaperManager.FLAG_LOCK
                ok = ok && runCatching {
                    NovaMedia.setWallpaper(this@BuiltInWallpapersActivity, bitmap, flags)
                }.isSuccess
            }
            if (drawer) {
                ok = ok && FeatureStore.setDrawerWallpaper(this@BuiltInWallpapersActivity, bitmap)
            }
            bitmap.recycle()
            withContext(Dispatchers.Main) {
                toast(if (ok) "${entry.name} is your wallpaper." else "Could not set it.")
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
