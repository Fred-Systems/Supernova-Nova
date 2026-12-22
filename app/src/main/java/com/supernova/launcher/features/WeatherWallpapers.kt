package com.supernova.launcher.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

// The weather wallpaper set: 33 lake-scene images (11 conditions x
// day/sunset/night) bundled in assets/weather_wallpapers/, used by the
// "weather and time based" option. Auto mode picks the image for the
// current condition and time bucket and updates it silently whenever the
// phone is opened; every image is also in the built-in collection for
// manual picking (which turns auto off). Conditions map from Open-Meteo
// WMO codes, the app's existing weather source; sunrise/sunset come from
// the app's own Zmanim calculation for the weather location.
object WeatherWallpapers {

    enum class Condition(val fileName: String, val label: String) {
        CLEAR("clear", "Clear"),
        PARTLY_CLOUDY("partly_cloudy", "Partly cloudy"),
        OVERCAST("overcast", "Overcast"),
        DRIZZLE("drizzle", "Drizzle"),
        RAIN("rain", "Rain"),
        HEAVY_RAIN_THUNDERSTORM("heavy_rain_thunderstorm", "Heavy rain / thunderstorm"),
        SNOW("snow", "Snow"),
        HEAVY_SNOW_BLIZZARD("heavy_snow_blizzard", "Heavy snow / blizzard"),
        SLEET_WINTRY_MIX("sleet_wintry_mix", "Sleet / wintry mix"),
        FOG_MIST("fog_mist", "Fog / mist"),
        STORMY_DRAMATIC("stormy_dramatic", "Stormy / dramatic skies")
    }

    enum class Bucket(val suffix: String, val label: String) {
        DAY("day", "Day"),
        SUNSET("sunset", "Sunset"),
        NIGHT("night", "Night")
    }

    val ALL_FILES: List<String> = Condition.values().flatMap { c ->
        Bucket.values().map { b -> fileOf(c, b) }
    }

    fun fileOf(condition: Condition, bucket: Bucket): String =
        "${condition.fileName}_${bucket.suffix}.webp"

    fun labelOf(file: String): String {
        val condition = Condition.values().firstOrNull { file.startsWith(it.fileName + "_") }
            ?: return file
        val bucket = Bucket.values().firstOrNull { file.contains("_${it.suffix}.webp") }
        return if (bucket == null) condition.label
        else "${condition.label} — ${bucket.label}"
    }

    fun conditionOf(file: String): Condition? =
        Condition.values().firstOrNull { file.startsWith(it.fileName + "_") }

    // WMO weather codes (Open-Meteo) onto the 11 conditions.
    fun fromWmo(code: Int): Condition? = when (code) {
        0 -> Condition.CLEAR
        1, 2 -> Condition.PARTLY_CLOUDY
        3 -> Condition.OVERCAST
        45, 48 -> Condition.FOG_MIST
        51, 53, 55 -> Condition.DRIZZLE
        56, 57, 66, 67 -> Condition.SLEET_WINTRY_MIX
        61, 63, 80, 81 -> Condition.RAIN
        65, 82 -> Condition.HEAVY_RAIN_THUNDERSTORM
        71, 73, 77, 85 -> Condition.SNOW
        75, 86 -> Condition.HEAVY_SNOW_BLIZZARD
        95, 96, 99 -> Condition.HEAVY_RAIN_THUNDERSTORM
        else -> null
    }

    // GeoWeather's coarser condition, for callers that only have that.
    fun fromGeo(condition: GeoWeather.Condition, isDay: Boolean): Condition = when (condition) {
        GeoWeather.Condition.SUNNY -> Condition.CLEAR
        GeoWeather.Condition.CLEAR_NIGHT -> Condition.CLEAR
        GeoWeather.Condition.OVERCAST -> Condition.OVERCAST
        GeoWeather.Condition.CLOUDY -> Condition.PARTLY_CLOUDY
        GeoWeather.Condition.RAIN -> Condition.RAIN
        GeoWeather.Condition.DRIZZLE -> Condition.DRIZZLE
        GeoWeather.Condition.SNOW -> Condition.SNOW
        GeoWeather.Condition.THUNDER -> Condition.HEAVY_RAIN_THUNDERSTORM
        GeoWeather.Condition.FOG -> Condition.FOG_MIST
        GeoWeather.Condition.SUNSET_GLOW -> Condition.CLEAR
        GeoWeather.Condition.UNKNOWN -> if (isDay) Condition.CLEAR else Condition.CLEAR
    }

    // Sunset bucket: 45 minutes either side of sunrise and of sunset
    // (sunset images double for sunrise). Day between the windows, night
    // otherwise. Minutes are minutes since local midnight.
    fun bucketAt(nowMin: Int, sunriseMin: Int?, sunsetMin: Int?): Bucket {
        if (sunriseMin == null || sunsetMin == null) {
            return when (nowMin) {
                in 6 * 60 until 6 * 60 + 60, in 18 * 60 until 19 * 60 + 30 -> Bucket.SUNSET
                in 7 * 60 until 18 * 60 -> Bucket.DAY
                else -> Bucket.NIGHT
            }
        }
        val near = { center: Int -> kotlin.math.abs(nowMin - center) <= 45 }
        return when {
            near(sunriseMin) || near(sunsetMin) -> Bucket.SUNSET
            nowMin > sunriseMin + 45 && nowMin < sunsetMin - 45 -> Bucket.DAY
            else -> Bucket.NIGHT
        }
    }

    fun nowMinutes(): Int {
        val c = Calendar.getInstance()
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    // Sunrise/sunset minutes for the weather location, from Zmanim; null
    // when no location is known yet (the clock fallback then applies).
    fun sunMinutes(context: Context): Pair<Int, Int>? {
        val loc = GeoWeather.lastLocation(context) ?: FeatureStore.cachedLocation(context)
            ?: return null
        val z = GeoWeather.zmanim(loc.lat, loc.lon)
        fun minutes(d: java.util.Date): Int {
            val c = Calendar.getInstance().apply { time = d }
            return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        }
        return minutes(z.sunrise) to minutes(z.sunset)
    }

    fun bucketNow(context: Context): Bucket {
        val (rise, set) = sunMinutes(context) ?: (null to null)
        return bucketAt(nowMinutes(), rise, set)
    }

    // The file auto mode wants now, from a condition code (WMO) — the last
    // known condition when the code is unknown or none has been fetched.
    fun resolveFile(context: Context, wmoCode: Int?): String {
        val condition = fromWmo(wmoCode ?: -1)
            ?: fromWmo(FeatureStore.weatherWpConditionCode(context))
            ?: Condition.CLEAR
        return fileOf(condition, bucketNow(context))
    }

    fun currentStateLabel(context: Context): String {
        val file = if (FeatureStore.weatherWpMode(context) == "manual") {
            FeatureStore.weatherWpManualFile(context)
        } else {
            resolveFile(context, null)
        }
        val condition = conditionOf(file)?.label ?: "Weather"
        val bucket = bucketNow(context).label
        return "$condition, $bucket"
    }

    // Decode a bundled image centre-cropped to the target size, downsampled
    // so a 1080x2400 source cannot OOM a low-end phone.
    fun decodeAsset(context: Context, assetPath: String, width: Int, height: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width &&
            bounds.outHeight / (sample * 2) >= height
        ) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = context.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        if (decoded.width == width && decoded.height == height) return decoded
        val scale = maxOf(width.toFloat() / decoded.width, height.toFloat() / decoded.height)
        val scaledW = (decoded.width * scale).toInt().coerceAtLeast(width)
        val scaledH = (decoded.height * scale).toInt().coerceAtLeast(height)
        val scaled = Bitmap.createScaledBitmap(decoded, scaledW, scaledH, true)
        if (scaled !== decoded) decoded.recycle()
        val left = ((scaledW - width) / 2).coerceAtLeast(0)
        val top = ((scaledH - height) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(scaled, left, top, width, height)
        if (cropped !== scaled) scaled.recycle()
        return cropped
    }

    fun weatherBitmap(context: Context, file: String, width: Int, height: Int): Bitmap? =
        decodeAsset(context, "weather_wallpapers/$file", width, height)

    // Applies one file as a normal static wallpaper, to the chosen areas
    // with each ticked area's own blur. Manual picks turn auto mode off so
    // the unlock updater never overrides them. A static apply always
    // replaces any live wallpaper, so the live flag clears here.
    suspend fun applyFile(
        context: Context,
        file: String,
        choice: WallpaperChoice = FeatureStore.weatherWpChoice(context),
        manual: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val metrics = context.resources.displayMetrics
            val bitmap = weatherBitmap(context, file, metrics.widthPixels, metrics.heightPixels)
                ?: error("Could not read $file")
            try {
                WallpaperTargets.applyBitmap(context, bitmap, choice, turnOffWeatherAuto = false)
            } finally {
                bitmap.recycle()
            }
            FeatureStore.setWeatherWpChoice(context, choice)
            FeatureStore.setWeatherWpAppliedChoice(context, choice)
            FeatureStore.setLiveWallpaperOn(context, false)
            FeatureStore.setWeatherWpApplied(context, file)
            if (manual) {
                FeatureStore.setWeatherWpMode(context, "manual")
                FeatureStore.setWeatherWpManualFile(context, file)
            } else {
                FeatureStore.setWeatherWpMode(context, "auto")
            }
            labelOf(file)
        }
    }

    // Auto mode, silently: apply the resolved file only when it differs
    // from the one already applied. No messages of any kind. A live
    // wallpaper stays live: nothing static is applied over it.
    suspend fun applyAuto(
        context: Context,
        choice: WallpaperChoice = FeatureStore.weatherWpChoice(context)
    ): Result<String> = withContext(Dispatchers.IO) {
        val file = resolveFile(context, null)
        // Skip only when the same picture went up with the same choice:
        // ticking the lock screen (or a blur) later must still apply.
        if (file == FeatureStore.weatherWpApplied(context) &&
            FeatureStore.weatherWpMode(context) == "auto" &&
            FeatureStore.weatherWpAppliedChoice(context) == FeatureStore.packedChoice(choice)
        ) {
            return@withContext Result.success(file)
        }
        FeatureStore.setWeatherWpMode(context, "auto")
        applyFile(context, file, choice, manual = false)
    }

    // Step 1 of every unlock/open check: the time bucket from the last
    // known condition, applied at once when it changed. Step 2 (below)
    // refreshes the weather in the background when it is stale.
    suspend fun refreshForUnlock(context: Context) {
        if (FeatureStore.weatherWpMode(context) != "auto") return
        // The live wallpaper engine tracks the weather itself; applying a
        // static still here would knock it out, so only refresh the
        // cached condition below and leave the live wallpaper alone.
        // The system check covers a live wallpaper set through the
        // system picker, where our own flag was never raised.
        val liveActive = FeatureStore.liveWallpaperOn(context) ||
            WallpaperTargets.liveActive(context)
        if (liveActive) {
            FeatureStore.setLiveWallpaperOn(context, true)
            val staleLive = System.currentTimeMillis() - FeatureStore.weatherWpFetchedAt(context) >
                WEATHER_STALE_MS
            if (staleLive) {
                val weather = GeoWeather.weather(context).getOrNull() ?: return
                FeatureStore.setWeatherWpConditionCode(context, weather.code)
                FeatureStore.setWeatherWpFetchedAt(context, System.currentTimeMillis())
                FeatureStore.saveLastLocation(context, weather.latLon.lat, weather.latLon.lon)
            }
            return
        }
        runCatching { applyAuto(context) }
        val stale = System.currentTimeMillis() - FeatureStore.weatherWpFetchedAt(context) >
            WEATHER_STALE_MS
        if (stale) {
            val weather = GeoWeather.weather(context).getOrNull() ?: return
            FeatureStore.setWeatherWpConditionCode(context, weather.code)
            FeatureStore.setWeatherWpFetchedAt(context, System.currentTimeMillis())
            FeatureStore.saveLastLocation(context, weather.latLon.lat, weather.latLon.lon)
            runCatching { applyAuto(context) }
        }
    }

    // Turning auto on (the existing "weather and time based" option):
    // applies the correct current image straight away.
    suspend fun enableAuto(
        context: Context,
        choice: WallpaperChoice = FeatureStore.weatherWpChoice(context)
    ): Result<String> = withContext(Dispatchers.IO) {
        FeatureStore.setWeatherWpMode(context, "auto")
        val weather = GeoWeather.weather(context).getOrNull()
        if (weather != null) {
            FeatureStore.setWeatherWpConditionCode(context, weather.code)
            FeatureStore.setWeatherWpFetchedAt(context, System.currentTimeMillis())
            FeatureStore.saveLastLocation(context, weather.latLon.lat, weather.latLon.lon)
        }
        // Force the apply even when the same file is already up (auto was
        // off, so nothing is tracking it consistently).
        FeatureStore.setWeatherWpChoice(context, choice)
        FeatureStore.setWeatherWpApplied(context, "")
        applyAuto(context, choice)
    }

    private const val WEATHER_STALE_MS = 30 * 60 * 1000L
}
