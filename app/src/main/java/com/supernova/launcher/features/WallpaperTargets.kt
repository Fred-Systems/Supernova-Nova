package com.supernova.launcher.features

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Toast

// Where a wallpaper goes, and whether each area blurs it: home and lock
// start ticked, the drawer unticked, every blur unticked. The same dialog
// fronts every wallpaper source (built-in, weather based, live weather,
// AI and picked images), so the choice is always offered the same way.
data class WallpaperChoice(
    val home: Boolean = true,
    val lock: Boolean = true,
    val drawer: Boolean = false,
    val homeBlur: Boolean = false,
    val lockBlur: Boolean = false,
    val drawerBlur: Boolean = false
) {
    fun any(): Boolean = home || lock || drawer
}

object WallpaperTargets {

    // A soft blur: shrink to a postage stamp and grow back filtered, twice
    // for smoothness. Cheap enough for a full-screen bitmap on any phone.
    fun blurBitmap(source: Bitmap): Bitmap {
        if (source.width <= 0 || source.height <= 0) return source
        val smallW = (source.width / 14).coerceIn(8, 120)
        val smallH = (source.height * smallW / source.width).coerceAtLeast(8)
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val grown = Bitmap.createScaledBitmap(small, source.width, source.height, true)
        if (grown !== small && grown !== source) small.recycle()
        val softer = Bitmap.createScaledBitmap(grown, smallW / 2 + 1, smallH / 2 + 1, true)
        val out = Bitmap.createScaledBitmap(softer, source.width, source.height, true)
        if (softer !== grown && softer !== out) softer.recycle()
        if (grown !== out) grown.recycle()
        return out
    }

    // Apply a bitmap to the chosen areas, blurring each ticked area's own
    // copy. The source stays the caller's to recycle.
    fun applyBitmap(context: Context, bitmap: Bitmap, choice: WallpaperChoice): Boolean {
        var ok = true
        val homeBmp = if (choice.home && choice.homeBlur) blurBitmap(bitmap) else bitmap
        val lockBmp = if (choice.lock && choice.lockBlur) blurBitmap(bitmap) else bitmap
        val drawerBmp = if (choice.drawer && choice.drawerBlur) blurBitmap(bitmap) else bitmap
        try {
            if (choice.home) {
                ok = runCatching {
                    NovaMedia.setWallpaper(context, homeBmp, WallpaperManager.FLAG_SYSTEM)
                }.isSuccess && ok
            }
            if (choice.lock) {
                ok = runCatching {
                    NovaMedia.setWallpaper(context, lockBmp, WallpaperManager.FLAG_LOCK)
                }.isSuccess && ok
            }
            if (choice.drawer) {
                ok = FeatureStore.setDrawerWallpaper(context, drawerBmp) && ok
            }
        } finally {
            if (homeBmp !== bitmap) homeBmp.recycle()
            if (lockBmp !== bitmap && lockBmp !== homeBmp) lockBmp.recycle()
            if (drawerBmp !== bitmap && drawerBmp !== homeBmp && drawerBmp !== lockBmp) {
                drawerBmp.recycle()
            }
        }
        return ok && choice.any()
    }

    // The targets dialog. `live` changes the note only (a live wallpaper
    // covers home and lock together); the choices stay the same.
    fun show(
        context: Context,
        title: String,
        initial: WallpaperChoice = WallpaperChoice(),
        live: Boolean = false,
        onChoose: (WallpaperChoice) -> Unit
    ) {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(context,
            if (live) {
                "The live weather wallpaper covers the home and lock screens together — tick either one (both is usual). " +
                    "The drawer can get the matching still. Blur softens the picture under the effects."
            } else {
                "Tick where this wallpaper goes. Home and lock start ticked; the drawer is yours to add. " +
                    "Blur ticked beside a place softens the wallpaper there only."
            }, 13f))
        fun areaRow(label: String, checked: Boolean, blur: Boolean): Pair<CheckBox, CheckBox> {
            val row = NovaUi.row(context)
            val area = CheckBox(context).apply {
                text = label
                isChecked = checked
                setTextColor(NovaUi.primaryText(context))
            }
            val blurBox = CheckBox(context).apply {
                text = "Blur"
                isChecked = blur
                isEnabled = checked || blur
                setTextColor(NovaUi.primaryText(context))
                setOnCheckedChangeListener { _, on ->
                    if (on && !area.isChecked) area.isChecked = true
                }
            }
            area.setOnCheckedChangeListener { _, on ->
                blurBox.isEnabled = on
                if (!on) blurBox.isChecked = false
            }
            row.addView(area, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(blurBox)
            column.addView(row)
            return area to blurBox
        }
        val (home, homeBlur) = areaRow("Home screen", initial.home, initial.homeBlur)
        val (lock, lockBlur) = areaRow("Lock screen", initial.lock, initial.lockBlur)
        val (drawer, drawerBlur) = areaRow("App drawer", initial.drawer, initial.drawerBlur)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(context, "Set wallpaper") {
            val choice = WallpaperChoice(
                home.isChecked, lock.isChecked, drawer.isChecked,
                homeBlur.isChecked, lockBlur.isChecked, drawerBlur.isChecked
            )
            if (!choice.any()) {
                Toast.makeText(context, "Tick at least one place first.", Toast.LENGTH_LONG).show()
            } else {
                dlg?.dismiss()
                onChoose(choice)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        dlg = NovaUi.dialog(context, title, column)
    }

    // Turn the live weather wallpaper on: set it directly when the system
    // allows, else open its picker (the user taps Set there). Remembers
    // the choice so silent refreshes never overwrite it with a still.
    fun applyLiveWeather(context: Context, blur: Boolean): Boolean {
        FeatureStore.setLiveWeatherEffects(context, true)
        FeatureStore.setLiveWallpaperBlur(context, blur)
        FeatureStore.setLiveWallpaperOn(context, true)
        val component = ComponentName(context, WeatherLiveWallpaperService::class.java)
        val direct = runCatching {
            val manager = WallpaperManager.getInstance(context)
            val method = manager.javaClass.getMethod("setWallpaperService", ComponentName::class.java)
            method.invoke(manager, component)
            true
        }.getOrDefault(false)
        if (direct) {
            val active = runCatching {
                WallpaperManager.getInstance(context).wallpaperInfo?.component == component
            }.getOrDefault(false)
            if (active) return true
        }
        return runCatching {
            context.startActivity(
                Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
    }

    fun liveActive(context: Context): Boolean {
        val component = ComponentName(context, WeatherLiveWallpaperService::class.java)
        return runCatching {
            WallpaperManager.getInstance(context).wallpaperInfo?.component == component
        }.getOrDefault(false)
    }
}
