package com.supernova.launcher.features

import android.Manifest
import android.app.WallpaperManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.location.Location
import android.location.LocationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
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

// On-device wallpapers matched to the weather and the hour: no downloads,
// drawn fresh each time so a daily rotation always looks new.
object DynamicWallpaper {

    suspend fun applyForNow(
        context: Context,
        home: Boolean = true,
        lock: Boolean = false,
        drawer: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        val weather = GeoWeather.weather(context).getOrNull()
        apply(
            context, weather?.condition ?: GeoWeather.Condition.UNKNOWN,
            weather?.isDay ?: isDaytime(), home, lock, drawer
        )
    }

    fun isDaytime(): Boolean = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6..18

    fun apply(
        context: Context,
        condition: GeoWeather.Condition,
        isDay: Boolean,
        home: Boolean = true,
        lock: Boolean = false,
        drawer: Boolean = false
    ): Result<String> {
        val (top, bottom, label) = palette(condition, isDay)
        val bitmap = render(condition, isDay, top, bottom)
        return runCatching {
            val manager = WallpaperManager.getInstance(context)
            var flags = 0
            if (home) flags = flags or WallpaperManager.FLAG_SYSTEM
            if (lock) flags = flags or WallpaperManager.FLAG_LOCK
            if (flags != 0) manager.setBitmap(bitmap, null, true, flags)
            if (drawer) FeatureStore.setDrawerWallpaper(context, bitmap)
            val dir = FeatureStore.wallpaperOptionsDir(context)
            val file = File(dir, "dynamic_${GeoWeather.todayKey()}_${condition.name}.jpg")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            bitmap.recycle()
            "$label wallpaper applied"
        }
    }

    // Daily rotation hook: call on launcher start; applies when the day changed.
    suspend fun applyIfDailyDue(context: Context): Boolean {
        val today = GeoWeather.todayKey()
        if (FeatureStore.dynamicLastDay(context) == today) return false
        val result = applyForNow(context).getOrNull() ?: return false
        FeatureStore.setDynamicLastDay(context, today)
        return result.isNotBlank()
    }

    private fun palette(condition: GeoWeather.Condition, isDay: Boolean): Triple<Int, Int, String> {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val sunsetHour = hour in 17..19
        return when (condition) {
            GeoWeather.Condition.SUNNY -> if (sunsetHour) Triple(0xFF2D1B4E.toInt(), 0xFFFF8C42.toInt(), "Sunset")
                else Triple(0xFF3A7BD5.toInt(), 0xFFBFE3FF.toInt(), "Sunny day")
            GeoWeather.Condition.CLEAR_NIGHT -> Triple(0xFF05081C.toInt(), 0xFF1B2A52.toInt(), "Clear night")
            GeoWeather.Condition.THUNDER -> Triple(0xFF232433.toInt(), 0xFF4A4E69.toInt(), "Storm")
            GeoWeather.Condition.RAIN -> if (isDay) Triple(0xFF35586C.toInt(), 0xFF7FA8B8.toInt(), "Rainy day")
                else Triple(0xFF101A24.toInt(), 0xFF2C4356.toInt(), "Rainy night")
            GeoWeather.Condition.DRIZZLE -> Triple(0xFF46606E.toInt(), 0xFF9DB8C4.toInt(), "Drizzle")
            GeoWeather.Condition.SNOW -> Triple(0xFF6E87A3.toInt(), 0xFFE8F1F8.toInt(), "Snow")
            GeoWeather.Condition.FOG -> Triple(0xFF5A6468.toInt(), 0xFFB9C2C4.toInt(), "Foggy")
            GeoWeather.Condition.CLOUDY, GeoWeather.Condition.OVERCAST ->
                if (isDay) Triple(0xFF54677D.toInt(), 0xFFA7B8C6.toInt(), "Cloudy") else Triple(0xFF141C26.toInt(), 0xFF33414F.toInt(), "Cloudy night")
            GeoWeather.Condition.SUNSET_GLOW -> Triple(0xFF2D1B4E.toInt(), 0xFFFF8C42.toInt(), "Sunset")
            GeoWeather.Condition.UNKNOWN -> when (dayPartName()) {
                "sunset" -> Triple(0xFF2D1B4E.toInt(), 0xFFFF8C42.toInt(), "Sunset")
                "night", "late night" -> Triple(0xFF05081C.toInt(), 0xFF1B2A52.toInt(), "Night")
                "morning" -> Triple(0xFF2E6B8A.toInt(), 0xFFFFD9A0.toInt(), "Morning")
                else -> Triple(0xFF3A7BD5.toInt(), 0xFFBFE3FF.toInt(), "Daytime")
            }
        }
    }

    private fun dayPartName(): String = GeoWeather.dayPart()

    private fun render(condition: GeoWeather.Condition, isDay: Boolean, top: Int, bottom: Int): Bitmap {
        val w = 1080; val h = 1920
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        val rnd = java.util.Random(System.currentTimeMillis() / 86_400_000)
        whenambient(condition, isDay, w, h, rnd, canvas, paint)
        return bitmap
    }

    private fun whenambient(condition: GeoWeather.Condition, isDay: Boolean, w: Int, h: Int, rnd: java.util.Random, canvas: Canvas, paint: Paint) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val sunsetHour = hour in 17..19
        // Sun or moon
        if (condition == GeoWeather.Condition.CLEAR_NIGHT || !isDay) {
            paint.color = 0xFFF4F1DE.toInt()
            canvas.drawCircle(w * 0.72f, h * 0.16f, 64f, paint)
            paint.color = 0xFFFFFFFF.toInt()
            repeat(120) {
                paint.alpha = 120 + rnd.nextInt(135)
                canvas.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h * 0.7f, 2.2f + rnd.nextFloat() * 2f, paint)
            }
            paint.alpha = 255
        } else if (condition == GeoWeather.Condition.SUNNY || condition == GeoWeather.Condition.UNKNOWN) {
            paint.color = if (sunsetHour) 0xFFFFB703.toInt() else 0xFFFFE29A.toInt()
            val cy = if (sunsetHour) h * 0.62f else h * 0.18f
            canvas.drawCircle(w * 0.5f, cy, if (sunsetHour) 130f else 95f, paint)
        }
        // Clouds
        val cloudiness = when (condition) {
            GeoWeather.Condition.OVERCAST, GeoWeather.Condition.CLOUDY, GeoWeather.Condition.RAIN,
            GeoWeather.Condition.THUNDER, GeoWeather.Condition.DRIZZLE, GeoWeather.Condition.FOG -> 8
            GeoWeather.Condition.SUNNY -> 2
            else -> 3
        }
        paint.color = if (isDay && condition != GeoWeather.Condition.THUNDER) 0xDDFFFFFF.toInt() else 0xB0C4D6DE.toInt()
        repeat(cloudiness) { i ->
            val cx = rnd.nextFloat() * w
            val cy = h * (0.08f + i * 0.07f) + rnd.nextFloat() * 60f
            val r = 90f + rnd.nextFloat() * 150f
            canvas.drawCircle(cx, cy, r, paint)
            canvas.drawCircle(cx + r * 0.7f, cy + r * 0.15f, r * 0.7f, paint)
            canvas.drawCircle(cx - r * 0.7f, cy + r * 0.2f, r * 0.6f, paint)
        }
        paint.color = Color.WHITE
        when (condition) {
            GeoWeather.Condition.RAIN, GeoWeather.Condition.THUNDER -> {
                paint.strokeWidth = 4f
                paint.color = 0xCCBFE3FF.toInt()
                repeat(180) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
                    canvas.drawLine(x, y, x - 14f, y + 46f, paint)
                }
                paint.color = Color.WHITE
            }
            GeoWeather.Condition.DRIZZLE -> {
                paint.strokeWidth = 3f
                paint.color = 0x99BFE3FF.toInt()
                repeat(120) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
                    canvas.drawLine(x, y, x - 10f, y + 32f, paint)
                }
                paint.color = Color.WHITE
            }
            GeoWeather.Condition.SNOW -> {
                repeat(220) {
                    paint.alpha = 150 + rnd.nextInt(105)
                    canvas.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, 2f + rnd.nextFloat() * 4f, paint)
                }
                paint.alpha = 255
            }
            GeoWeather.Condition.THUNDER -> {
                paint.color = 0xFFFFF3A3.toInt()
                // a simple bolt
                val path = android.graphics.Path().apply {
                    moveTo(w * 0.55f, h * 0.22f); lineTo(w * 0.44f, h * 0.42f); lineTo(w * 0.53f, h * 0.42f)
                    lineTo(w * 0.40f, h * 0.64f); lineTo(w * 0.62f, h * 0.40f); lineTo(w * 0.53f, h * 0.40f)
                    close()
                }
                canvas.drawPath(path, paint)
                paint.color = Color.WHITE
            }
            else -> Unit
        }
        // Soft hills along the bottom for depth on every scene.
        paint.color = 0x66000000
        val hill = android.graphics.Path().apply {
            moveTo(0f, h.toFloat())
            lineTo(0f, h * 0.88f)
            cubicTo(w * 0.3f, h * 0.80f, w * 0.55f, h * 0.94f, w.toFloat(), h * 0.86f)
            lineTo(w.toFloat(), h.toFloat()); close()
        }
        canvas.drawPath(hill, paint)
    }
}
