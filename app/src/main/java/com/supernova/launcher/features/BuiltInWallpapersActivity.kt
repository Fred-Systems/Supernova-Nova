package com.supernova.launcher.features

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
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
    private lateinit var dailySourceView: android.widget.TextView
    private var mineCountView: android.widget.TextView? = null

    // Pictures from Files into the user's own wallpapers folder, shown
    // beside the built-in set (and rotatable daily).
    private val pickMine = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val dir = FeatureStore.myWallpapersDir(this@BuiltInWallpapersActivity)
            var added = 0
            uris.forEach { uri ->
                val ok = runCatching {
                    val name = (displayName(uri) ?: "picture_${System.currentTimeMillis()}")
                        .substringAfterLast('/').ifBlank { "picture_${System.currentTimeMillis()}" }
                    var target = java.io.File(dir, name)
                    var n = 1
                    while (target.exists()) target = java.io.File(dir, "${n++}_$name")
                    contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("unreadable")
                    true
                }.getOrDefault(false)
                if (ok) added++
            }
            withContext(Dispatchers.Main) {
                toast(if (added > 0) "$added picture(s) added to your wallpapers." else "Could not add those pictures.")
                refreshThemes()
                refreshGrid()
                updateMineCount()
            }
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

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
        dailySourceView = NovaUi.body(this, dailySourceLabel(), 13f)
        dailyCard.addView(dailySourceView)
        dailyCard.addView(NovaUi.smallButton(this, "Daily pictures from…") { pickDailySource() })

        // The drawer's own wallpaper, set from any wallpaper's App drawer
        // tick above: clear it back to the theme surface here.
        val drawerCard = card(root)
        drawerCard.addView(NovaUi.title(this, "App drawer wallpaper", 17f))
        val drawerStatus = NovaUi.body(this,
            if (FeatureStore.drawerWallpaperFile(this).exists()) {
                "A picture is set behind the app drawer."
            } else {
                "No drawer picture — the drawer uses its theme surface."
            }, 13f)
        drawerCard.addView(drawerStatus)
        drawerCard.addView(NovaUi.button(this, "Clear drawer wallpaper") {
            val cleared = runCatching { FeatureStore.clearDrawerWallpaper(this) }.isSuccess
            drawerStatus.text = if (cleared) {
                "No drawer picture — the drawer uses its theme surface."
            } else {
                "Could not clear it."
            }
            toast(if (cleared) "Drawer wallpaper cleared." else "Could not clear the drawer wallpaper.")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })

        // The user's own folder: pictures picked from Files, browsed and
        // applied right beside the built-in set (the Mine section below),
        // and rotatable daily. Not offered inside Safe Mode.
        if (!FeatureStore.safeLocked(this)) {
            val mineCard = card(root)
            mineCard.addView(NovaUi.title(this, "My wallpapers", 17f))
            mineCountView = NovaUi.body(this, mineCountLabel(), 13f)
            mineCard.addView(mineCountView!!)
            mineCard.addView(NovaUi.smallButton(this, "Add pictures from Files") {
                pickMine.launch(arrayOf("image/*"))
            })
            mineCard.addView(NovaUi.body(this,
                "They appear in the Mine section below, beside the built-in wallpapers. " +
                    "Long-press one there to remove it.", 13f))
        }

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

    private fun dailySourceLabel(): String = "Daily pictures: " + when (FeatureStore.dailyRandomSource(this)) {
        "folder" -> "My folder"
        "both" -> "Built-in + my folder"
        else -> "Built-in collection"
    }

    private fun pickDailySource() {
        val options = listOf(
            "builtin" to "Built-in collection",
            "folder" to "My folder",
            "both" to "Built-in + my folder"
        )
        NovaUi.menu(this, "Daily pictures from", options.map { it.second }) { which ->
            FeatureStore.setDailyRandomSource(this, options[which].first)
            dailySourceView.text = dailySourceLabel()
            if (options[which].first == "folder" && FeatureStore.myWallpaperFiles(this).isEmpty()) {
                toast("Your folder is empty — add pictures below, or the daily switch uses the built-in set for now.")
            }
        }
    }

    private fun mineCountLabel(): String {
        val count = FeatureStore.myWallpaperFiles(this).size
        return if (count == 0) "No pictures of your own yet."
        else "$count picture(s) of your own."
    }

    private fun updateMineCount() {
        mineCountView?.text = mineCountLabel()
    }

    private fun useWeatherAuto() {
        WallpaperTargets.show(
            this, "Weather and time based",
            initial = FeatureStore.weatherWpChoice(this)
        ) { choice ->
            lifecycleScope.launch {
                (application as SupernovaApp).graph.preferences.set(Pref.dynamicWallpaper, true)
            }
            lifecycleScope.launch(Dispatchers.IO) {
                val result = WeatherWallpapers.enableAuto(this@BuiltInWallpapersActivity, choice)
                withContext(Dispatchers.Main) {
                    toast(
                        if (result.isSuccess) "Weather and time based — now: ${WeatherWallpapers.currentStateLabel(this@BuiltInWallpapersActivity)}"
                        else "Could not apply: ${result.exceptionOrNull()?.message ?: ""}"
                    )
                    statusView.text = weatherStatus()
                }
            }
        }
    }

    // Live weather applies whatever the static choice was: auto, manual or
    // the built-in picture picked by hand. The drawer, when ticked, gets
    // the matching still (applied first, so the live flag wins last).
    private fun useLiveWeather() {
        WallpaperTargets.show(
            this, "Live weather wallpaper",
            initial = FeatureStore.weatherWpChoice(this),
            live = true
        ) { choice ->
            FeatureStore.setWeatherWpChoice(this, choice)
            lifecycleScope.launch {
                (application as SupernovaApp).graph.preferences.set(Pref.animatedWallpaper, true)
                (application as SupernovaApp).graph.preferences.set(Pref.dynamicWallpaper, true)
            }
            lifecycleScope.launch(Dispatchers.IO) {
                if (choice.drawer) {
                    val metrics = resources.displayMetrics
                    val still = WeatherWallpapers.resolveFile(this@BuiltInWallpapersActivity, null)
                    WeatherWallpapers.weatherBitmap(
                        this@BuiltInWallpapersActivity, still, metrics.widthPixels, metrics.heightPixels
                    )?.let { bmp ->
                        val drawerBmp = if (choice.drawerBlur) {
                            WallpaperTargets.blurBitmap(bmp, choice.drawerBlurAmount)
                        } else bmp
                        FeatureStore.setDrawerWallpaper(this@BuiltInWallpapersActivity, drawerBmp)
                        if (drawerBmp !== bmp) bmp.recycle()
                    }
                }
                withContext(Dispatchers.Main) {
                    val ok = (choice.home || choice.lock) &&
                        WallpaperTargets.applyLiveWeather(
                            this@BuiltInWallpapersActivity, choice.liveBlurAmount()
                        )
                    toast(
                        when {
                            ok && WallpaperTargets.liveActive(this@BuiltInWallpapersActivity) ->
                                "Live weather wallpaper is on."
                            ok -> "Live weather wallpaper: tap Set wallpaper in the system preview to finish."
                            choice.drawer && !choice.home && !choice.lock ->
                                "Drawer still set. The live wallpaper itself was not ticked."
                            else -> "Could not start the live weather wallpaper."
                        }
                    )
                    if (::statusView.isInitialized) statusView.text = weatherStatus()
                }
            }
        }
    }

    private fun refreshThemes() {
        themeRow.removeAllViews()
        val themes = if (FeatureStore.safeLocked(this)) {
            listOf("All") + BuiltInWallpapers.THEMES
        } else {
            listOf("All", "Mine") + BuiltInWallpapers.THEMES
        }
        themes.forEach { name ->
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
        val live = if (FeatureStore.liveWallpaperOn(this)) " Live weather wallpaper is on." else ""
        return if (FeatureStore.weatherWpMode(this) == "off") {
            "Auto is off (your own wallpaper is set, so it stays put).$appliedLabel Tap “Use weather auto” to turn it back on.$live"
        } else if (FeatureStore.weatherWpMode(this) == "manual") {
            "Auto is off (a weather picture was picked by hand).$appliedLabel Tap “Use weather auto” to turn it back on.$live"
        } else {
            "Auto is on — now: ${WeatherWallpapers.currentStateLabel(this)}.$appliedLabel$live"
        }
    }

    override fun onResume() {
        super.onResume()
        if (::statusView.isInitialized) statusView.text = weatherStatus()
        if (::dailyBox.isInitialized) dailyBox.isChecked = FeatureStore.dailyRandom(this)
        if (::dailyThemeView.isInitialized) dailyThemeView.text = dailyThemeLabel()
        if (::dailySourceView.isInitialized) dailySourceView.text = dailySourceLabel()
        updateMineCount()
    }

    private fun refreshGrid() {
        if (::statusView.isInitialized) statusView.text = weatherStatus()
        val entries = BuiltInWallpapers.ofTheme(this, theme)
        grid.removeAllViews()
        if (entries.isEmpty()) {
            grid.addView(NovaUi.body(this,
                if (theme == "Mine") "No pictures of your own yet — add some from Files above."
                else "Nothing here yet."))
            return
        }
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
            // A picture of your own can be removed again with a long press.
            if (entry.file.isNotBlank()) {
                column.setOnLongClickListener {
                    NovaUi.confirm(this@BuiltInWallpapersActivity, entry.name,
                        "Remove this picture from your wallpapers?", "Remove") {
                        runCatching { java.io.File(entry.file).delete() }
                        refreshGrid()
                        updateMineCount()
                    }
                    true
                }
            }
            grid.addView(column, GridLayout.LayoutParams().apply { width = cellW })
            lifecycleScope.launch(Dispatchers.Default) {
                val thumb = BuiltInWallpapers.render(this@BuiltInWallpapersActivity, entry, 270, 480)
                withContext(Dispatchers.Main) { image.setImageBitmap(thumb) }
            }
        }
    }

    // Where this wallpaper goes: home, lock, drawer (any mix), each with
    // its own blur tick beside it.
    private fun chooseTargets(entry: BuiltInWallpapers.Entry) {
        // Reopens with the last-used targets and blur ticks (and amount),
        // so unticking a blur stays unticked.
        WallpaperTargets.show(
            this, "${entry.name} · ${entry.theme}",
            initial = FeatureStore.weatherWpChoice(this)
        ) { choice ->
            apply(entry, choice)
        }
    }

    private fun apply(entry: BuiltInWallpapers.Entry, choice: WallpaperChoice) {
        toast("Setting ${entry.name}...")
        // A weather picture picked by hand: a manual choice (auto off).
        if (entry.theme == "Weather" && entry.asset.isNotBlank()) {
            val file = entry.asset.substringAfterLast('/')
            lifecycleScope.launch(Dispatchers.IO) {
                val result = WeatherWallpapers.applyFile(
                    this@BuiltInWallpapersActivity, file, choice, manual = true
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
            val ok = runCatching {
                WallpaperTargets.applyBitmap(this@BuiltInWallpapersActivity, bitmap, choice)
            }.getOrDefault(false)
            // Your own wallpaper is set now: weather auto stays off (also
            // in the prefs the unlock refresh reads) and this choice —
            // blur ticks included — is the last-used one to reopen with.
            FeatureStore.setWeatherWpChoice(this@BuiltInWallpapersActivity, choice)
            runCatching {
                val graph = (application as SupernovaApp).graph
                graph.preferences.set(Pref.dynamicWallpaper, false)
                graph.preferences.set(Pref.animatedWallpaper, false)
            }
            bitmap.recycle()
            withContext(Dispatchers.Main) {
                toast(if (ok) "${entry.name} is your wallpaper." else "Could not set it.")
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
