package com.supernova.launcher.features

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.CheckBox
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Built-in wallpapers, drawn on the device: pick a theme, tap a picture,
// choose where it goes (home, lock, drawer), and it is set. A theme can
// also be the daily random wallpaper's source.
class BuiltInWallpapersActivity : AppCompatActivity() {

    private var theme: String = "All"
    private lateinit var grid: GridLayout
    private lateinit var themeRow: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Built-in wallpapers"))
        root.addView(NovaUi.body(this,
            "Drawn right here, in sections. Tap one, then choose where it goes: home screen, lock screen, the app drawer, or any mix."))
        themeRow = NovaUi.row(this)
        root.addView(themeRow)
        grid = GridLayout(this).apply { columnCount = 3 }
        val scroll = ScrollView(this).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        setContentView(root)
        refreshThemes()
        refreshGrid()
    }

    private fun refreshThemes() {
        themeRow.removeAllViews()
        (listOf("All") + BuiltInWallpapers.THEMES).forEach { name ->
            themeRow.addView(NovaUi.smallButton(this, if (name == theme) "[$name]" else name) {
                theme = name
                refreshThemes()
                refreshGrid()
            })
        }
    }

    private fun refreshGrid() {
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
                val thumb = BuiltInWallpapers.render(entry, 270, 480)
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
        lifecycleScope.launch(Dispatchers.IO) {
            val metrics = resources.displayMetrics
            val bitmap: Bitmap = BuiltInWallpapers.render(entry, metrics.widthPixels, metrics.heightPixels)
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
