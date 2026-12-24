package com.supernova.launcher.features

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Toast

// The top of a blur level (a percent), shared by every slider and check.
private const val BLUR_MAX = 100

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
    val drawerBlur: Boolean = false,
    // How blurred a ticked area is, 0..100. Each area has its own level
    // (its own slider under its row); blurAmount is the shared fallback an
    // older saved choice carries, and the one a live wallpaper uses (it
    // covers home and lock together).
    val blurAmount: Int = 85,
    val homeBlurAmount: Int = blurAmount,
    val lockBlurAmount: Int = blurAmount,
    val drawerBlurAmount: Int = blurAmount
) {
    fun any(): Boolean = home || lock || drawer

    // The blur a live wallpaper (home and lock together) is set with: the
    // strongest level among the ticked ones, 0 when none is ticked.
    fun liveBlurAmount(): Int = maxOf(
        if (home && homeBlur) homeBlurAmount else 0,
        if (lock && lockBlur) lockBlurAmount else 0
    )
}

object WallpaperTargets {

    // A soft blur at the chosen strength (0..100, default very blurred):
    // shrink to a postage stamp sized by the amount and grow back
    // filtered, twice for smoothness. Amount 0 is a plain copy.
    fun blurBitmap(source: Bitmap, amount: Int = 85): Bitmap {
        if (source.width <= 0 || source.height <= 0) return source
        val amt = amount.coerceIn(0, BLUR_MAX)
        if (amt == 0) return source.copy(source.config ?: Bitmap.Config.ARGB_8888, false) ?: source
        val divisor = 1f + amt / 100f * 30f
        val smallW = (source.width / divisor).toInt().coerceIn(6, source.width)
        val smallH = (source.height * smallW / source.width).coerceAtLeast(6)
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val grown = Bitmap.createScaledBitmap(small, source.width, source.height, true)
        if (grown !== small && grown !== source) small.recycle()
        val secondW = (smallW * (1f - amt / 220f)).toInt().coerceAtLeast(4)
        val secondH = (smallH * (1f - amt / 220f)).toInt().coerceAtLeast(4)
        val softer = Bitmap.createScaledBitmap(grown, secondW, secondH, true)
        val out = Bitmap.createScaledBitmap(softer, source.width, source.height, true)
        if (softer !== grown && softer !== out) softer.recycle()
        if (grown !== out) grown.recycle()
        return out
    }

    // Apply a bitmap to the chosen areas, blurring each ticked area's own
    // copy. The source stays the caller's to recycle. Setting a wallpaper
    // of your own turns weather auto off (unless asked not to — the
    // weather applies themselves pass false): what you picked stays put
    // instead of changing with the weather.
    fun applyBitmap(
        context: Context, bitmap: Bitmap, choice: WallpaperChoice,
        turnOffWeatherAuto: Boolean = true
    ): Boolean {
        var ok = true
        val homeBmp = if (choice.home && choice.homeBlur) blurBitmap(bitmap, choice.homeBlurAmount) else bitmap
        val lockBmp = if (choice.lock && choice.lockBlur) blurBitmap(bitmap, choice.lockBlurAmount) else bitmap
        val drawerBmp = if (choice.drawer && choice.drawerBlur) blurBitmap(bitmap, choice.drawerBlurAmount) else bitmap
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
        if (ok && choice.any()) {
            FeatureStore.markOurWallpaperSet(context)
        }
        if (ok && choice.any() && turnOffWeatherAuto) {
            FeatureStore.setWeatherWpMode(context, "off")
            FeatureStore.setLiveWallpaperOn(context, false)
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
                    "Each place blurs on its own: its slider appears under it when you tick Blur."
            }, 13f))
        // One area's row (where it goes, its Blur tick) and, right below it,
        // that area's own blur slider - shown only while its Blur is ticked,
        // so home, lock and drawer each keep their own level.
        class AreaControls(
            val area: CheckBox,
            val blur: CheckBox,
            val slider: android.widget.SeekBar
        )
        fun areaRow(label: String, checked: Boolean, blur: Boolean, amount: Int): AreaControls {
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
            }
            val amountNow = amount.coerceIn(0, BLUR_MAX)
            val blurLabel = NovaUi.body(context, "Blur amount: $amountNow%", 13f)
            val slider = android.widget.SeekBar(context).apply {
                max = BLUR_MAX
                progress = amountNow
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                        blurLabel.text = "Blur amount: $progress%"
                    }
                    override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
                })
            }
            val sliderBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(blurLabel)
                addView(slider)
                visibility = if (blur) android.view.View.VISIBLE else android.view.View.GONE
            }
            blurBox.setOnCheckedChangeListener { _, on ->
                if (on && !area.isChecked) area.isChecked = true
                sliderBox.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            }
            area.setOnCheckedChangeListener { _, on ->
                blurBox.isEnabled = on
                if (!on) blurBox.isChecked = false
            }
            row.addView(area, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(blurBox)
            column.addView(row)
            column.addView(sliderBox)
            return AreaControls(area, blurBox, slider)
        }
        val homeControls = areaRow("Home screen", initial.home, initial.homeBlur, initial.homeBlurAmount)
        val lockControls = areaRow("Lock screen", initial.lock, initial.lockBlur, initial.lockBlurAmount)
        val drawerControls = areaRow("App drawer", initial.drawer, initial.drawerBlur, initial.drawerBlurAmount)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(context, "Set wallpaper") {
            val choice = WallpaperChoice(
                homeControls.area.isChecked, lockControls.area.isChecked, drawerControls.area.isChecked,
                homeControls.blur.isChecked, lockControls.blur.isChecked, drawerControls.blur.isChecked,
                // The shared field is the strongest level picked (a live
                // wallpaper uses it); each area keeps its own.
                maxOf(homeControls.slider.progress, lockControls.slider.progress, drawerControls.slider.progress),
                homeControls.slider.progress, lockControls.slider.progress, drawerControls.slider.progress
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
    fun applyLiveWeather(context: Context, blurAmount: Int): Boolean {
        FeatureStore.markOurWallpaperSet(context)
        FeatureStore.setLiveWeatherEffects(context, true)
        FeatureStore.setLiveWallpaperBlur(context, blurAmount > 0)
        FeatureStore.setLiveWallpaperBlurAmount(context, blurAmount)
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
