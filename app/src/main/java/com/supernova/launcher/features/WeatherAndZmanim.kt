package com.supernova.launcher.features

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.location.Location
import android.location.LocationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

// Location (only with permission), free weather from Open-Meteo (no key, no
// sign-up), offline Zmanim from a solar-position calculation, and the
// on-device weather/time wallpapers drawn from the same two.
object GeoWeather {

    data class LatLon(val lat: Double, val lon: Double)

    fun hasLocationPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun lastLocation(context: Context): LatLon? {
        if (!hasLocationPermission(context)) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        var best: Location? = null
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            val loc = runCatching { manager.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) best = loc
        }
        return best?.let { LatLon(it.latitude, it.longitude) }
    }

    enum class Condition { SUNNY, CLEAR_NIGHT, SUNSET_GLOW, CLOUDY, OVERCAST, RAIN, DRIZZLE, SNOW, THUNDER, FOG, UNKNOWN }

    data class Weather(
        val tempC: Double,
        val code: Int,
        val isDay: Boolean,
        val condition: Condition,
        val label: String,
        val latLon: LatLon,
        val humidity: Int = 0,
        val feelsC: Double = tempC,
        val windKmh: Double = 0.0
    ) {
        val tempF: Double get() = tempC * 9.0 / 5.0 + 32.0
    }

    suspend fun weather(context: Context): Result<Weather> = withContext(Dispatchers.IO) {
        runCatching {
            // The last fix the launcher kept stands in when the phone has no
            // fresh one: the widgets keep working between fixes.
            val loc = lastLocation(context) ?: FeatureStore.cachedLocation(context)
                ?: throw IllegalStateException("Location permission or a location fix is missing")
            val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.lat}&longitude=${loc.lon}" +
                "&current=temperature_2m,weather_code,is_day,relative_humidity_2m," +
                "apparent_temperature,wind_speed_10m&timezone=auto"
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000; conn.readTimeout = 20_000
            try {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val current = JSONObject(text).getJSONObject("current")
                val code = current.optInt("weather_code")
                val isDay = current.optInt("is_day", 1) == 1
                val (condition, label) = describe(code, isDay)
                Weather(
                    current.optDouble("temperature_2m"), code, isDay, condition, label, loc,
                    humidity = current.optInt("relative_humidity_2m"),
                    feelsC = current.optDouble("apparent_temperature", current.optDouble("temperature_2m")),
                    windKmh = current.optDouble("wind_speed_10m")
                )
            } finally { conn.disconnect() }
        }
    }

    data class HourPoint(val label: String, val tempC: Double, val condition: Condition)

    // The next hours from Open-Meteo (free, no key): label HH:00 local.
    suspend fun hourly(context: Context): Result<List<HourPoint>> = withContext(Dispatchers.IO) {
        runCatching {
            val loc = lastLocation(context) ?: FeatureStore.cachedLocation(context)
                ?: throw IllegalStateException("No location")
            val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.lat}&longitude=${loc.lon}" +
                "&hourly=temperature_2m,weather_code&forecast_days=2&timezone=auto"
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000; conn.readTimeout = 20_000
            try {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val hourly = JSONObject(text).getJSONObject("hourly")
                val times = hourly.getJSONArray("time")
                val temps = hourly.getJSONArray("temperature_2m")
                val codes = hourly.optJSONArray("weather_code")
                val now = System.currentTimeMillis()
                val out = mutableListOf<HourPoint>()
                for (i in 0 until times.length()) {
                    val raw = times.optString(i)
                    val parsed = runCatching {
                        SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(raw)?.time
                    }.getOrNull() ?: continue
                    if (parsed < now - 900_000) continue
                    val label = raw.substringAfterLast('T').take(5)
                    val tempC = temps.optDouble(i)
                    val code = codes?.optInt(i) ?: 0
                    val (condition, _) = describe(code, true)
                    out += HourPoint(label, tempC, condition)
                    if (out.size >= 8) break
                }
                out
            } finally { conn.disconnect() }
        }
    }

    fun describe(code: Int, isDay: Boolean): Pair<Condition, String> = when {
        code == 0 -> if (isDay) Condition.SUNNY to "Clear" else Condition.CLEAR_NIGHT to "Clear night"
        code in 1..2 -> if (isDay) Condition.SUNNY to "Partly cloudy" else Condition.CLEAR_NIGHT to "Partly cloudy"
        code == 3 -> Condition.OVERCAST to "Overcast"
        code in 45..48 -> Condition.FOG to "Fog"
        code in 51..57 -> Condition.DRIZZLE to "Drizzle"
        code in 61..67 || code in 80..82 -> Condition.RAIN to "Rain"
        code in 71..77 || code in 85..86 -> Condition.SNOW to "Snow"
        code in 95..99 -> Condition.THUNDER to "Thunderstorm"
        else -> Condition.UNKNOWN to "Unknown"
    }

    fun dayPart(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 5..10 -> "morning"
            in 11..16 -> "daytime"
            in 17..19 -> "sunset"
            in 20..23 -> "night"
            else -> "late night"
        }
    }

    // Offline solar calculation (NOAA approximation): sunrise/sunset for a
    // solar depression angle, then the halachic times derived from them.
    data class Zmanim(
        val alos: Date, val misheyakir: Date, val sunrise: Date, val shemaLatest: Date,
        val tefillahLatest: Date, val chatzos: Date, val minchaGedola: Date,
        val minchaKetana: Date, val plagHamincha: Date, val sunset: Date, val tzeis: Date
    ) {
        // Every zman in day order, keyed by its storage key.
        fun all(): List<Pair<String, Pair<String, Date>>> = listOf(
            "alos" to ("Alos Hashachar" to alos),
            "misheyakir" to ("Misheyakir" to misheyakir),
            "sunrise" to ("Sunrise" to sunrise),
            "shema" to ("Sof Zman Shema" to shemaLatest),
            "tefillah" to ("Sof Zman Tefillah" to tefillahLatest),
            "chatzos" to ("Chatzos" to chatzos),
            "mincha_gedola" to ("Mincha Gedola" to minchaGedola),
            "mincha_ketana" to ("Mincha Ketana" to minchaKetana),
            "plag" to ("Plag HaMincha" to plagHamincha),
            "sunset" to ("Sunset" to sunset),
            "tzeis" to ("Tzeis" to tzeis)
        )

        fun timeOf(key: String): Date? = all().firstOrNull { it.first == key }?.second?.second
        fun labelOf(key: String): String = all().firstOrNull { it.first == key }?.second?.first ?: key
    }

    fun zmanim(lat: Double, lon: Double, date: Date = Date()): Zmanim {
        val cal = Calendar.getInstance().apply { time = date }
        val sunrise = sunTime(lat, lon, cal, depression = -0.833, rising = true)
        val sunset = sunTime(lat, lon, cal, depression = -0.833, rising = false)
        val alos = sunTime(lat, lon, cal, depression = -16.1, rising = true) ?: sunrise
        val misheyakir = sunTime(lat, lon, cal, depression = -11.5, rising = true) ?: sunrise
        val tzeis = sunTime(lat, lon, cal, depression = -8.5, rising = false) ?: sunset
        val dayMs = (sunset.time - sunrise.time).coerceAtLeast(60_000)
        val seasonalHour = dayMs / 12.0
        fun plus(base: Date, seasonalHours: Double) = Date(base.time + (seasonalHour * seasonalHours).toLong())
        return Zmanim(
            alos = alos,
            misheyakir = misheyakir,
            sunrise = sunrise,
            shemaLatest = plus(sunrise, 3.0),
            tefillahLatest = plus(sunrise, 4.0),
            chatzos = plus(sunrise, 6.0),
            minchaGedola = plus(sunrise, 6.5),
            minchaKetana = plus(sunrise, 9.5),
            plagHamincha = plus(sunrise, 10.75),
            sunset = sunset,
            tzeis = tzeis
        )
    }

    private fun sunTime(lat: Double, lon: Double, cal: Calendar, depression: Double, rising: Boolean): Date {
        val tzOffsetHours = cal.timeZone.getOffset(cal.timeInMillis) / 3_600_000.0
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        val lngHour = lon / 15.0
        val t = if (rising) dayOfYear + (6.0 - lngHour) / 24.0 else dayOfYear + (18.0 - lngHour) / 24.0
        val meanAnomaly = 0.9856 * t - 3.289
        var trueLong = meanAnomaly + 1.916 * sin(deg2rad(meanAnomaly)) + 0.020 * sin(deg2rad(2 * meanAnomaly)) + 282.634
        trueLong = norm360(trueLong)
        var rightAscension = rad2deg(atan2(0.91764 * sin(deg2rad(trueLong)), cos(deg2rad(trueLong))))
        rightAscension = norm360(rightAscension)
        rightAscension += (floor(trueLong / 90.0) * 90.0 - floor(rightAscension / 90.0) * 90.0)
        rightAscension /= 15.0
        val sinDec = 0.39782 * sin(deg2rad(trueLong))
        val cosDec = cos(asin(sinDec))
        val cosH = (sin(deg2rad(depression)) - sinDec * sin(deg2rad(lat))) / (cosDec * cos(deg2rad(lat)))
        if (cosH > 1 || cosH < -1) return midnight(cal)
        var hourAngle = if (rising) 360.0 - rad2deg(acos(cosH)) else rad2deg(acos(cosH))
        hourAngle /= 15.0
        val localTime = hourAngle + rightAscension - 0.06571 * t - 6.622
        val utcHours = norm360((localTime - lngHour) * 15.0) / 15.0
        val localHours = utcHours + tzOffsetHours
        val result = (cal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        result.timeInMillis += (localHours * 3_600_000.0).toLong()
        return result.time
    }

    private fun midnight(cal: Calendar): Date =
        (cal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.time

    private fun deg2rad(d: Double) = d * PI / 180.0
    private fun rad2deg(r: Double) = r * 180.0 / PI
    private fun norm360(d: Double): Double {
        var v = d % 360.0
        if (v < 0) v += 360.0
        return v
    }
    private fun asin(x: Double) = kotlin.math.asin(x.coerceIn(-1.0, 1.0))
    private fun atan2(y: Double, x: Double) = kotlin.math.atan2(y, x)
    private fun floor(x: Double) = kotlin.math.floor(x)

    fun formatTime(date: Date): String =
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(date)

    fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
}

// The weather- and time-based wallpaper: the bundled 33-image set
// (WeatherWallpapers), auto-picked by condition and time of day. This
// object keeps the old entry points; the drawn gradient scenes it used
// to render are gone.
object DynamicWallpaper {

    suspend fun applyForNow(
        context: Context,
        choice: WallpaperChoice = FeatureStore.weatherWpChoice(context)
    ): Result<String> = WeatherWallpapers.enableAuto(context, choice)
        .map { file -> "Weather and time based — now: ${WeatherWallpapers.currentStateLabel(context)}" }

    fun isDaytime(): Boolean = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6..18

    fun apply(
        context: Context,
        condition: GeoWeather.Condition,
        isDay: Boolean,
        home: Boolean = true,
        lock: Boolean = false,
        drawer: Boolean = false
    ): Result<String> {
        val file = WeatherWallpapers.fileOf(
            WeatherWallpapers.fromGeo(condition, isDay),
            if (isDay) WeatherWallpapers.Bucket.DAY else WeatherWallpapers.Bucket.NIGHT
        )
        return kotlinx.coroutines.runBlocking {
            WeatherWallpapers.applyFile(
                context, file, WallpaperChoice(home, lock, drawer), manual = false
            )
        }
    }

    // Daily hook: call on launcher start; refreshes (once a day) when the
    // day changed, silently.
    suspend fun applyIfDailyDue(context: Context): Boolean {
        val today = GeoWeather.todayKey()
        if (FeatureStore.dynamicLastDay(context) == today) return false
        FeatureStore.setDynamicLastDay(context, today)
        WeatherWallpapers.refreshForUnlock(context)
        return true
    }
}
