package com.supernova.launcher.features

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

// The animated weather wallpaper: a live service that draws the sky
// matching the current weather and hour — rain streaks, drifting snow,
// moving clouds, smooth lightning — blended without flicker when the
// weather changes. Frames only draw while the wallpaper is visible.
class WeatherLiveWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = WeatherEngine()

    private inner class WeatherEngine : Engine() {
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var visible = false
        private var job: Job? = null
        private var running = false

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var condition: GeoWeather.Condition = GeoWeather.Condition.SUNNY
        private var isDay = DynamicWallpaper.isDaytime()
        private var sunriseMin = 6 * 60
        private var sunsetMin = 19 * 60
        private var topColor = 0xFF3A7BD5.toInt()
        private var bottomColor = 0xFFBFE3FF.toInt()
        private var fromTop = topColor
        private var fromBottom = bottomColor
        private var blend = 1f
        private var gradient: LinearGradient? = null

        private val rnd = Random(1234)
        private val rainX = FloatArray(150) { rnd.nextFloat() }
        private val rainY = FloatArray(150) { rnd.nextFloat() }
        private val rainSpeed = FloatArray(150) { 0.010f + rnd.nextFloat() * 0.014f }
        private val snowX = FloatArray(190) { rnd.nextFloat() }
        private val snowY = FloatArray(190) { rnd.nextFloat() }
        private val snowR = FloatArray(190) { 2f + rnd.nextFloat() * 4f }
        private val snowPhase = FloatArray(190) { rnd.nextFloat() * 6.28f }
        private val cloudX = FloatArray(8) { rnd.nextFloat() }
        private val cloudY = FloatArray(8) { 0.05f + it * 0.09f }
        private val cloudSpeed = FloatArray(8) { 0.0006f + rnd.nextFloat() * 0.0012f }
        private val cloudScale = FloatArray(8) { 0.10f + rnd.nextFloat() * 0.16f }
        private val starX = FloatArray(130) { rnd.nextFloat() }
        private val starY = FloatArray(130) { rnd.nextFloat() * 0.75f }
        private val starR = FloatArray(130) { 1.2f + rnd.nextFloat() * 2.2f }
        private var tick = 0L
        private var nextLightningAt = System.currentTimeMillis() + 4000
        private var lightningStart = -1L

        private val drawFrame = object : Runnable {
            override fun run() {
                if (!visible) { running = false; return }
                draw()
                handler.postDelayed(this, FRAME_MS)
            }
        }

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            if (v && !running) {
                running = true
                handler.post(drawFrame)
            }
            if (!v) {
                running = false
                handler.removeCallbacks(drawFrame)
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            gradient = null
        }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            refreshWeather()
            job = scope.launch {
                while (isActive) {
                    delay(15 * 60_000L)
                    refreshWeather()
                }
            }
        }

        override fun onDestroy() {
            job?.cancel()
            handler.removeCallbacks(drawFrame)
            super.onDestroy()
        }

        private fun refreshWeather() {
            scope.launch {
                val weather = GeoWeather.weather(this@WeatherLiveWallpaperService).getOrNull()
                val newCondition = weather?.condition ?: GeoWeather.Condition.UNKNOWN
                val newIsDay = weather?.isDay ?: DynamicWallpaper.isDaytime()
                // The sun follows today's real sunrise and sunset.
                val loc = weather?.latLon ?: GeoWeather.lastLocation(this@WeatherLiveWallpaperService)
                    ?: GeoWeather.lastLocation(this@WeatherLiveWallpaperService)
                if (loc != null) {
                    val z = GeoWeather.zmanim(loc.lat, loc.lon)
                    fun minutes(d: java.util.Date): Int {
                        val c = Calendar.getInstance().apply { time = d }
                        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
                    }
                    sunriseMin = minutes(z.sunrise)
                    sunsetMin = minutes(z.sunset)
                }
                handler.post {
                    if (newCondition != condition || newIsDay != isDay) {
                        fromTop = topColor; fromBottom = bottomColor
                        condition = newCondition; isDay = newIsDay
                        val (top, bottom) = palette()
                        topColor = top; bottomColor = bottom
                        blend = 0f
                        gradient = null
                    }
                }
            }
        }

        private fun palette(): Pair<Int, Int> {
            val now = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val sunset = now in 17..19
            return when (condition) {
                GeoWeather.Condition.SUNNY ->
                    if (sunset) 0xFF2D1B4E.toInt() to 0xFFFF8C42.toInt()
                    else 0xFF3A7BD5.toInt() to 0xFFBFE3FF.toInt()
                GeoWeather.Condition.CLEAR_NIGHT -> 0xFF05081C.toInt() to 0xFF1B2A52.toInt()
                GeoWeather.Condition.THUNDER -> 0xFF232433.toInt() to 0xFF4A4E69.toInt()
                GeoWeather.Condition.RAIN ->
                    if (isDay) 0xFF35586C.toInt() to 0xFF7FA8B8.toInt()
                    else 0xFF101A24.toInt() to 0xFF2C4356.toInt()
                GeoWeather.Condition.DRIZZLE -> 0xFF46606E.toInt() to 0xFF9DB8C4.toInt()
                GeoWeather.Condition.SNOW -> 0xFF6E87A3.toInt() to 0xFFE8F1F8.toInt()
                GeoWeather.Condition.FOG -> 0xFF5A6468.toInt() to 0xFFB9C2C4.toInt()
                GeoWeather.Condition.CLOUDY, GeoWeather.Condition.OVERCAST ->
                    if (isDay) 0xFF54677D.toInt() to 0xFFA7B8C6.toInt()
                    else 0xFF141C26.toInt() to 0xFF33414F.toInt()
                GeoWeather.Condition.SUNSET_GLOW -> 0xFF2D1B4E.toInt() to 0xFFFF8C42.toInt()
                GeoWeather.Condition.UNKNOWN -> when (GeoWeather.dayPart()) {
                    "sunset" -> 0xFF2D1B4E.toInt() to 0xFFFF8C42.toInt()
                    "night", "late night" -> 0xFF05081C.toInt() to 0xFF1B2A52.toInt()
                    "morning" -> 0xFF2E6B8A.toInt() to 0xFFFFD9A0.toInt()
                    else -> 0xFF3A7BD5.toInt() to 0xFFBFE3FF.toInt()
                }
            }
        }

        private fun lerpColor(a: Int, b: Int, t: Float): Int {
            fun lerp(x: Int, y: Int) = (x + (y - x) * t).toInt()
            return Color.rgb(
                lerp(Color.red(a), Color.red(b)),
                lerp(Color.green(a), Color.green(b)),
                lerp(Color.blue(a), Color.blue(b))
            )
        }

        private fun draw() {
            val holder = surfaceHolder
            val frame = holder.surfaceFrame
            val w = frame.width()
            val h = frame.height()
            if (w <= 0 || h <= 0) return
            val canvas: Canvas = holder.lockCanvas() ?: return
            try {
                tick++
                if (blend < 1f) blend = min(1f, blend + 0.016f)
                val top = lerpColor(fromTop, topColor, blend)
                val bottom = lerpColor(fromBottom, bottomColor, blend)
                if (gradient == null || blend < 1f) {
                    gradient = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, Shader.TileMode.CLAMP)
                }
                paint.shader = gradient
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                paint.shader = null
                drawSkyBodies(canvas, w, h)
                drawClouds(canvas, w, h)
                when (condition) {
                    GeoWeather.Condition.RAIN, GeoWeather.Condition.THUNDER -> drawRain(canvas, w, h, 1f)
                    GeoWeather.Condition.DRIZZLE -> drawRain(canvas, w, h, 0.45f)
                    GeoWeather.Condition.SNOW -> drawSnow(canvas, w, h)
                    else -> Unit
                }
                if (condition == GeoWeather.Condition.THUNDER) drawLightning(canvas, w, h)
                drawHills(canvas, w, h)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }

        private fun drawSkyBodies(canvas: Canvas, w: Int, h: Int) {
            val sunset = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 17..19
            if (!isDay || condition == GeoWeather.Condition.CLEAR_NIGHT) {
                paint.color = 0xFFF4F1DE.toInt()
                canvas.drawCircle(w * 0.72f, h * 0.16f, w * 0.055f, paint)
                paint.color = Color.WHITE
                for (i in starX.indices) {
                    paint.alpha = (150 + 90 * sin(tick * 0.02 + i)).toInt().coerceIn(40, 255)
                    canvas.drawCircle(starX[i] * w, starY[i] * h, starR[i], paint)
                }
                paint.alpha = 255
            } else if (condition == GeoWeather.Condition.SUNNY || condition == GeoWeather.Condition.UNKNOWN) {
                // The sun arcs between today's sunrise and sunset.
                val nowCal = Calendar.getInstance()
                val nowMin = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)
                val span = (sunsetMin - sunriseMin).coerceAtLeast(1)
                val frac = ((nowMin - sunriseMin).toFloat() / span).coerceIn(0f, 1f)
                val nearHorizon = frac < 0.12f || frac > 0.88f
                paint.color = if (nearHorizon || sunset) 0xFFFFB703.toInt() else 0xFFFFE29A.toInt()
                val sx = w * (0.16f + 0.68f * frac)
                val sy = h * (0.58f - 0.42f * sin(frac * Math.PI.toFloat()))
                canvas.drawCircle(sx, sy, if (nearHorizon) w * 0.115f else w * 0.085f, paint)
            }
        }

        private fun drawClouds(canvas: Canvas, w: Int, h: Int) {
            val count = when (condition) {
                GeoWeather.Condition.OVERCAST, GeoWeather.Condition.CLOUDY,
                GeoWeather.Condition.RAIN, GeoWeather.Condition.THUNDER,
                GeoWeather.Condition.DRIZZLE, GeoWeather.Condition.FOG -> cloudX.size
                GeoWeather.Condition.SUNNY -> 2
                else -> 3
            }
            paint.color = if (condition == GeoWeather.Condition.THUNDER) 0xFF3A3F54.toInt()
                else if (isDay) 0xD9FFFFFF.toInt() else 0xA8B8C9D6.toInt()
            for (i in 0 until count) {
                cloudX[i] = (cloudX[i] + cloudSpeed[i] + 1f) % 1.3f - 0.15f
                val cx = cloudX[i] * w
                val cy = cloudY[i] * h
                val r = cloudScale[i] * w
                canvas.drawCircle(cx, cy, r * 0.55f, paint)
                canvas.drawCircle(cx + r * 0.45f, cy + r * 0.08f, r * 0.40f, paint)
                canvas.drawCircle(cx - r * 0.45f, cy + r * 0.10f, r * 0.35f, paint)
            }
            paint.color = Color.WHITE
        }

        private fun drawRain(canvas: Canvas, w: Int, h: Int, strength: Float) {
            paint.strokeWidth = 3.2f * strength + 0.8f
            paint.color = 0xB8D6EEFF.toInt()
            val drops = (rainX.size * strength).toInt().coerceAtLeast(1)
            for (i in 0 until drops) {
                rainY[i] = (rainY[i] + rainSpeed[i]) % 1.05f
                val x = rainX[i] * w
                val y = rainY[i] * h
                canvas.drawLine(x, y, x - w * 0.012f, y + h * 0.028f, paint)
            }
            paint.color = Color.WHITE
        }

        private fun drawSnow(canvas: Canvas, w: Int, h: Int) {
            paint.color = Color.WHITE
            for (i in snowX.indices) {
                snowY[i] = (snowY[i] + 0.0011f + snowR[i] * 0.00012f) % 1.02f
                val x = snowX[i] * w + sin(tick * 0.01 + snowPhase[i]).toFloat() * w * 0.012f
                paint.alpha = 170 + (sin(tick * 0.03 + snowPhase[i]) * 60).toInt().coerceIn(-60, 85)
                canvas.drawCircle(x, snowY[i] * h, snowR[i], paint)
            }
            paint.alpha = 255
        }

        private fun drawLightning(canvas: Canvas, w: Int, h: Int) {
            val now = System.currentTimeMillis()
            if (lightningStart < 0 && now >= nextLightningAt) {
                lightningStart = now
            }
            if (lightningStart < 0) return
            val elapsed = now - lightningStart
            val duration = 900L
            if (elapsed > duration) {
                lightningStart = -1
                nextLightningAt = now + 4000 + rnd.nextLong(6000)
                return
            }
            // One smooth pulse (soft attack, slow release) — never a strobe.
            val phase = elapsed.toFloat() / duration
            val env = sin(phase * Math.PI.toFloat())
            paint.color = Color.WHITE
            paint.alpha = (env * 140).toInt().coerceIn(0, 140)
            canvas.drawRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
            paint.alpha = 255
        }

        private fun drawHills(canvas: Canvas, w: Int, h: Int) {
            paint.color = 0x59000000
            val path = android.graphics.Path().apply {
                moveTo(0f, h.toFloat())
                lineTo(0f, h * 0.88f)
                cubicTo(w * 0.3f, h * 0.80f, w * 0.55f, h * 0.94f, w.toFloat(), h * 0.86f)
                lineTo(w.toFloat(), h.toFloat())
                close()
            }
            canvas.drawPath(path, paint)
            paint.color = Color.WHITE
        }
    }

    private companion object {
        const val FRAME_MS = 33L
    }
}
