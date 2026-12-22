package com.supernova.launcher.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

// The live weather wallpaper: the same bundled weather image the static
// auto mode uses, with the weather drawn moving over it in real time
// (rain, snow, drifting fog and clouds, thunderstorm flashes). No videos
// are shipped; the image underneath stays pixel-identical. Frames draw
// only while the wallpaper is visible, at about 30 fps, and pause for
// reduced-motion settings.
class WeatherLiveWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = WeatherEngine()

    private inner class WeatherEngine : Engine() {
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var visible = false
        private var job: Job? = null
        private var running = false

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rnd = Random(4242)
        private var bitmap: Bitmap? = null
        private var bitmapFile: String = ""
        private var condition: WeatherWallpapers.Condition = WeatherWallpapers.Condition.CLEAR
        private var bucket: WeatherWallpapers.Bucket = WeatherWallpapers.Bucket.DAY
        private var effectsOn = true
        private var lastBlurAmount = -1
        private var blend = 1f
        private var lastFrameAt = 0L
        private var particlesBuilt = false

        // Particles (fractional positions; speeds in px/s at 1080 wide,
        // scaled by surface width).
        private var dropsX = FloatArray(0)
        private var dropsY = FloatArray(0)
        private var dropsSpeed = FloatArray(0)
        private var flakesX = FloatArray(0)
        private var flakesY = FloatArray(0)
        private var flakesR = FloatArray(0)
        private var flakesPhase = FloatArray(0)
        private var flakesLayer = FloatArray(0)
        private var cloudsX = FloatArray(0)
        private var cloudsY = FloatArray(0)
        private var cloudsScale = FloatArray(0)
        private var starsX = FloatArray(0)
        private var starsY = FloatArray(0)
        private var starsPhase = FloatArray(0)
        private var starsPeriod = FloatArray(0)
        private var nextLightningAt = System.currentTimeMillis() + 6000
        private var lightningStart = -1L

        private val drawFrame = object : Runnable {
            override fun run() {
                if (!visible) { running = false; return }
                // A hiccup in one frame (lost surface, canvas race) must
                // never kill the loop or freeze the wallpaper still:
                // catch, and keep posting while visible. With effects
                // off it polls slowly so turning them on takes hold.
                runCatching { draw() }
                handler.postDelayed(
                    this,
                    if (effectsActive()) FRAME_MS else IDLE_POLL_MS
                )
            }
        }

        // The live effects run whenever the user turned them on: drawn
        // weather is the wallpaper itself, not a window animation, so a
        // phone-wide animation scale of zero must not freeze it still.
        private fun effectsActive(): Boolean = effectsOn

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            if (v && !running) {
                running = true
                refreshWeather()
                handler.post(drawFrame)
            }
            if (!v) {
                running = false
                handler.removeCallbacks(drawFrame)
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            bitmapFile = ""
            refreshWeather()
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
            bitmap?.recycle()
            super.onDestroy()
        }

        private fun refreshWeather() {
            scope.launch {
                val ctx = this@WeatherLiveWallpaperService
                // First the cached condition, so the picture and its moving
                // weather are up at once; the network fetch below only
                // ever corrects them.
                applyState(null)
                val weather = GeoWeather.weather(ctx).getOrNull() ?: return@launch
                FeatureStore.setWeatherWpConditionCode(ctx, weather.code)
                FeatureStore.setWeatherWpFetchedAt(ctx, System.currentTimeMillis())
                FeatureStore.saveLastLocation(ctx, weather.latLon.lat, weather.latLon.lon)
                applyState(weather.code)
            }
        }

        private suspend fun applyState(codeOverride: Int?) {
                val ctx = this@WeatherLiveWallpaperService
                val frame = surfaceHolder.surfaceFrame
                val metrics = resources.displayMetrics
                val w = if (frame.width() > 0) frame.width() else metrics.widthPixels
                val h = if (frame.height() > 0) frame.height() else metrics.heightPixels
                val file = if (FeatureStore.weatherWpMode(ctx) == "manual" &&
                    FeatureStore.weatherWpManualFile(ctx).isNotBlank()
                ) {
                    FeatureStore.weatherWpManualFile(ctx)
                } else {
                    WeatherWallpapers.resolveFile(ctx, codeOverride)
                }
                val live = FeatureStore.liveWeatherEffects(ctx)
                val blurAmount = FeatureStore.liveWallpaperBlurAmount(ctx).takeIf { it > 0 }
                    ?: if (FeatureStore.liveWallpaperBlur(ctx)) 85 else 0
                val blur = blurAmount > 0
                val decoded = if (file == bitmapFile && bitmap != null && blurAmount == lastBlurAmount) null
                else WeatherWallpapers.weatherBitmap(ctx, file, w, h)
                val newBitmap = decoded?.let { bmp ->
                    if (blur) {
                        val soft = WallpaperTargets.blurBitmap(bmp, blurAmount)
                        if (soft !== bmp) bmp.recycle()
                        soft
                    } else bmp
                }
                lastBlurAmount = blurAmount
                val newCondition = WeatherWallpapers.conditionOf(file) ?: condition
                val newBucket = WeatherWallpapers.bucketNow(ctx)
                handler.post {
                    effectsOn = live
                    if (newBitmap != null) {
                        val old = bitmap
                        bitmap = newBitmap
                        bitmapFile = file
                        blend = 0f
                        handler.postDelayed({ old?.recycle() }, 900)
                    }
                    if (!particlesBuilt || newCondition != condition || newBucket != bucket) {
                        condition = newCondition
                        bucket = newBucket
                        val fw = surfaceHolder.surfaceFrame.width().takeIf { it > 0 }
                            ?: resources.displayMetrics.widthPixels
                        val fh = surfaceHolder.surfaceFrame.height().takeIf { it > 0 }
                            ?: resources.displayMetrics.heightPixels
                        buildParticles(fw, fh)
                        particlesBuilt = true
                    }
                    if (visible && !running) {
                        running = true
                        handler.post(drawFrame)
                    }
                }
        }

        private fun buildParticles(w: Int, h: Int) {
            val megapixels = (w * h / 1_000_000f).coerceAtLeast(0.1f)
            fun count(perMp: Int): Int = (perMp * megapixels).toInt().coerceIn(0, MAX_PARTICLES)
            fun fractions(n: Int) = FloatArray(n) { rnd.nextFloat() }
            when (condition) {
                WeatherWallpapers.Condition.RAIN -> {
                    val n = count(650); dropsX = fractions(n); dropsY = fractions(n)
                    dropsSpeed = FloatArray(n) { 0.7f + rnd.nextFloat() * 0.6f }
                }
                WeatherWallpapers.Condition.DRIZZLE -> {
                    val n = count(260); dropsX = fractions(n); dropsY = fractions(n)
                    dropsSpeed = FloatArray(n) { 0.7f + rnd.nextFloat() * 0.6f }
                }
                WeatherWallpapers.Condition.HEAVY_RAIN_THUNDERSTORM -> {
                    val n = count(1000); dropsX = fractions(n); dropsY = fractions(n)
                    dropsSpeed = FloatArray(n) { 0.7f + rnd.nextFloat() * 0.6f }
                    nextLightningAt = System.currentTimeMillis() + 5000 + rnd.nextLong(7000)
                }
                WeatherWallpapers.Condition.SLEET_WINTRY_MIX -> {
                    val nd = count(130); dropsX = fractions(nd); dropsY = fractions(nd)
                    dropsSpeed = FloatArray(nd) { 0.8f + rnd.nextFloat() * 0.4f }
                    val ns = count(295); flakesX = fractions(ns); flakesY = fractions(ns)
                    flakesR = FloatArray(ns) { 1.5f + rnd.nextFloat() * 3f }
                    flakesPhase = FloatArray(ns) { rnd.nextFloat() * 6.28f }
                    flakesLayer = FloatArray(ns) { 400f }
                }
                WeatherWallpapers.Condition.SNOW -> {
                    val n = count(590); flakesX = fractions(n); flakesY = fractions(n)
                    flakesR = FloatArray(n) { 2f + rnd.nextFloat() * 4f }
                    flakesPhase = FloatArray(n) { rnd.nextFloat() * 6.28f }
                    flakesLayer = FloatArray(n) { if (rnd.nextFloat() < 0.5f) 165f else 330f }
                }
                WeatherWallpapers.Condition.HEAVY_SNOW_BLIZZARD -> {
                    val n = count(1400); flakesX = fractions(n); flakesY = fractions(n)
                    flakesR = FloatArray(n) { 2f + rnd.nextFloat() * 5f }
                    flakesPhase = FloatArray(n) { rnd.nextFloat() * 6.28f }
                    flakesLayer = FloatArray(n) { 400f + rnd.nextFloat() * 300f }
                }
                else -> {
                    dropsX = FloatArray(0); dropsY = FloatArray(0); dropsSpeed = FloatArray(0)
                    flakesX = FloatArray(0); flakesY = FloatArray(0)
                    flakesR = FloatArray(0); flakesPhase = FloatArray(0); flakesLayer = FloatArray(0)
                }
            }
            // Every condition gets moving clouds (fog banks cover their
            // own sky separately, so they need fewer).
            val cloudCount = when (condition) {
                WeatherWallpapers.Condition.PARTLY_CLOUDY,
                WeatherWallpapers.Condition.STORMY_DRAMATIC -> 10
                WeatherWallpapers.Condition.OVERCAST -> 12
                WeatherWallpapers.Condition.CLEAR -> 6
                WeatherWallpapers.Condition.FOG_MIST -> 6
                WeatherWallpapers.Condition.HEAVY_RAIN_THUNDERSTORM,
                WeatherWallpapers.Condition.HEAVY_SNOW_BLIZZARD -> 10
                else -> 8
            }
            cloudsX = fractions(cloudCount)
            cloudsY = FloatArray(cloudCount) { rnd.nextFloat() * 0.45f }
            cloudsScale = FloatArray(cloudCount) { 0.25f + rnd.nextFloat() * 0.4f }
            val starCount = if (condition == WeatherWallpapers.Condition.CLEAR &&
                bucket == WeatherWallpapers.Bucket.NIGHT
            ) count(120) else 0
            starsX = fractions(starCount)
            starsY = FloatArray(starCount) { rnd.nextFloat() * 0.7f }
            starsPhase = FloatArray(starCount) { rnd.nextFloat() * 6.28f }
            starsPeriod = FloatArray(starCount) { 2f + rnd.nextFloat() * 3f }
        }

        private fun draw() {
            val holder = surfaceHolder
            val frame = holder.surfaceFrame
            val w = frame.width()
            val h = frame.height()
            if (w <= 0 || h <= 0) return
            val now = System.currentTimeMillis()
            val dt = if (lastFrameAt == 0L) 0.033f
            else ((now - lastFrameAt).coerceIn(1, 50) / 1000f)
            lastFrameAt = now
            val canvas: Canvas = holder.lockCanvas() ?: return
            try {
                if (blend < 1f) blend = min(1f, blend + dt / 0.65f)
                val bmp = bitmap
                if (bmp != null) {
                    paint.alpha = (255 * blend).toInt().coerceIn(0, 255)
                    canvas.drawBitmap(bmp, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
                    paint.alpha = 255
                } else {
                    canvas.drawColor(Color.DKGRAY)
                }
                if (effectsActive()) {
                    val scaleW = w / 1080f
                    when (condition) {
                        WeatherWallpapers.Condition.CLEAR -> {
                            drawStars(canvas, w, h, now)
                            if (bucket != WeatherWallpapers.Bucket.NIGHT) drawSunGlow(canvas, w, h, now)
                            drawClouds(canvas, w, h, 0.012f, 0.16f, dt)
                        }
                        WeatherWallpapers.Condition.PARTLY_CLOUDY ->
                            drawClouds(canvas, w, h, 0.015f, 0.22f, dt)
                        WeatherWallpapers.Condition.OVERCAST ->
                            drawClouds(canvas, w, h, 0.010f, 0.16f, dt)
                        WeatherWallpapers.Condition.STORMY_DRAMATIC ->
                            drawClouds(canvas, w, h, 0.040f, 0.28f, dt, gust = true)
                        WeatherWallpapers.Condition.DRIZZLE -> {
                            drawClouds(canvas, w, h, 0.020f, 0.14f, dt)
                            drawRain(canvas, w, h, 450f * scaleW, 30f * scaleW, 0.12f, 40, 80, dt)
                        }
                        WeatherWallpapers.Condition.RAIN -> {
                            drawClouds(canvas, w, h, 0.025f, 0.16f, dt)
                            drawRain(canvas, w, h, 900f * scaleW, 52f * scaleW, 0.18f, 60, 120, dt)
                        }
                        WeatherWallpapers.Condition.HEAVY_RAIN_THUNDERSTORM -> {
                            drawClouds(canvas, w, h, 0.040f, 0.20f, dt, gust = true)
                            drawRain(canvas, w, h, 1200f * scaleW, 68f * scaleW, 0.25f, 75, 150, dt)
                            drawLightning(canvas, w, h, now)
                        }
                        WeatherWallpapers.Condition.SNOW -> {
                            drawClouds(canvas, w, h, 0.014f, 0.12f, dt)
                            drawSnow(canvas, w, h, dt, scaleW)
                        }
                        WeatherWallpapers.Condition.HEAVY_SNOW_BLIZZARD -> {
                            drawClouds(canvas, w, h, 0.035f, 0.18f, dt, gust = true)
                            paint.color = Color.WHITE
                            paint.alpha = 35
                            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                            paint.alpha = 255
                            drawSnow(canvas, w, h, dt, scaleW, blizzard = true)
                        }
                        WeatherWallpapers.Condition.SLEET_WINTRY_MIX -> {
                            drawClouds(canvas, w, h, 0.025f, 0.16f, dt)
                            drawRain(canvas, w, h, 900f * scaleW, 40f * scaleW, 0.18f, 70, 130, dt)
                            drawSnow(canvas, w, h, dt, scaleW, sleet = true)
                        }
                        WeatherWallpapers.Condition.FOG_MIST -> drawFog(canvas, w, h, now)
                    }
                }
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }

        private fun drawRain(
            canvas: Canvas, w: Int, h: Int, speed: Float, length: Float,
            slant: Float, alphaMin: Int, alphaMax: Int, dt: Float
        ) {
            paint.strokeWidth = 1.6f * (w / 1080f).coerceAtLeast(0.5f)
            paint.color = Color.rgb(200, 220, 240)
            for (i in dropsX.indices) {
                val dy = speed * dropsSpeed[i] * dt
                dropsY[i] = (dropsY[i] + dy / h) % 1.05f
                dropsX[i] = (dropsX[i] + dy * slant / w + 1f) % 1.05f
                paint.alpha = alphaMin + ((i * 37) % (alphaMax - alphaMin + 1))
                val x = dropsX[i] * w
                val y = dropsY[i] * h
                canvas.drawLine(x, y, x - length * slant, y + length, paint)
            }
            paint.alpha = 255
        }

        private fun drawSnow(
            canvas: Canvas, w: Int, h: Int, dt: Float, scaleW: Float,
            blizzard: Boolean = false, sleet: Boolean = false
        ) {
            val gust = if (blizzard) {
                450f * scaleW * (0.6f + 0.4f * sin(System.currentTimeMillis() / 6000.0 * 6.28).toFloat())
            } else 0f
            paint.color = Color.WHITE
            for (i in flakesX.indices) {
                val fall = flakesLayer[i] * scaleW * dt
                flakesY[i] = (flakesY[i] + fall / h) % 1.02f
                val sway = if (blizzard || sleet) gust * dt / w
                else sin(System.currentTimeMillis() / 4000.0 * 6.28 + flakesPhase[i]).toFloat() *
                    (18f * scaleW * dt) / w
                flakesX[i] = (flakesX[i] + sway + 1.02f) % 1.02f - 0.01f
                val alpha = when {
                    blizzard -> 130 + (i * 29) % 126
                    sleet -> 140 + (i * 29) % 100
                    else -> 115 + (i * 29) % 126
                }
                paint.alpha = alpha.coerceIn(0, 255)
                canvas.drawCircle(
                    flakesX[i] * w, flakesY[i] * h,
                    flakesR[i] * scaleW.coerceAtLeast(0.4f), paint
                )
            }
            paint.alpha = 255
        }

        private fun drawClouds(
            canvas: Canvas, w: Int, h: Int, driftPerSec: Float, alpha: Float,
            dt: Float, gust: Boolean = false
        ) {
            // Soft light/dark blobs over the sky half; drift is a fraction
            // of the screen width per second.
            val now = System.currentTimeMillis()
            val gustFactor = if (gust) {
                0.7f + 0.5f * (0.5f + 0.5f * sin(now / 3000.0 * 6.28).toFloat())
            } else 1f
            paint.color = Color.WHITE
            for (i in cloudsX.indices) {
                cloudsX[i] = (cloudsX[i] + driftPerSec * gustFactor * dt + 1.4f) % 1.4f - 0.2f
                val r = cloudsScale[i] * w
                paint.alpha = (255 * alpha * (0.7f + 0.3f * sin(i * 1.7f))).toInt().coerceIn(0, 255)
                val cx = cloudsX[i] * w
                val cy = cloudsY[i] * h
                canvas.drawCircle(cx, cy, r * 0.4f, paint)
                canvas.drawCircle(cx + r * 0.35f, cy + r * 0.05f, r * 0.3f, paint)
                canvas.drawCircle(cx - r * 0.35f, cy + r * 0.06f, r * 0.28f, paint)
            }
            paint.alpha = 255
        }

        private fun drawFog(canvas: Canvas, w: Int, h: Int, now: Long) {
            paint.color = Color.rgb(235, 235, 235)
            // Two drifting soft bands, thicker toward the bottom.
            val layers = listOf(70 to 8000L, 55 to 4000L)
            layers.forEachIndexed { layer, (maxAlpha, period) ->
                val offset = ((now % period).toFloat() / period) * w
                for (band in 0..2) {
                    val y = h * (0.45f + band * 0.18f + layer * 0.05f)
                    val gradAlpha = (0.25f + 0.75f * (y / h))
                    paint.alpha = (maxAlpha * gradAlpha).toInt().coerceIn(0, 255)
                    var x = -w + (offset + band * w * 0.4f) % (w * 2)
                    while (x < w) {
                        canvas.drawOval(
                            RectF(x, y - h * 0.05f, x + w * 0.55f, y + h * 0.09f), paint
                        )
                        x += w * 0.5f
                    }
                }
            }
            paint.alpha = 255
        }

        // A warm breathing glow for clear day/sunset skies, upper right.
        private fun drawSunGlow(canvas: Canvas, w: Int, h: Int, now: Long) {
            val warm = bucket == WeatherWallpapers.Bucket.SUNSET
            paint.color = if (warm) Color.rgb(255, 190, 110) else Color.rgb(255, 236, 170)
            val pulse = 0.75f + 0.25f * sin(now / 5000.0 * 6.28).toFloat()
            val cx = w * 0.72f
            val cy = h * 0.16f
            val base = w * 0.16f
            paint.alpha = (46 * pulse).toInt()
            canvas.drawCircle(cx, cy, base * 1.9f, paint)
            paint.alpha = (70 * pulse).toInt()
            canvas.drawCircle(cx, cy, base * 1.15f, paint)
            paint.alpha = (110 * pulse).toInt()
            canvas.drawCircle(cx, cy, base * 0.55f, paint)
            paint.alpha = 255
        }

        private fun drawStars(canvas: Canvas, w: Int, h: Int, now: Long) {
            if (bucket != WeatherWallpapers.Bucket.NIGHT) return
            paint.color = Color.WHITE
            for (i in starsX.indices) {
                val tw = 0.5f + 0.5f * sin(
                    now / 1000.0 / starsPeriod[i] * 6.28 + starsPhase[i]
                ).toFloat()
                paint.alpha = (40 + 120 * tw).toInt().coerceIn(0, 255)
                canvas.drawCircle(
                    starsX[i] * w, starsY[i] * h,
                    (1f + (i % 3)) * (w / 1080f).coerceAtLeast(0.4f), paint
                )
            }
            paint.alpha = 255
        }

        private fun drawLightning(canvas: Canvas, w: Int, h: Int, now: Long) {
            if (lightningStart < 0 && now >= nextLightningAt) lightningStart = now
            if (lightningStart < 0) return
            val elapsed = now - lightningStart
            // Double pulse: main flash ~25 ms, echo ~70 ms later, never a strobe.
            val alpha = when {
                elapsed < 25L -> (115 * (1f - elapsed / 25f)).toInt()
                elapsed in 70L..95L -> (55 * (1f - (elapsed - 70L) / 25f)).toInt()
                elapsed > 400L -> {
                    lightningStart = -1
                    nextLightningAt = now + 5000 + rnd.nextLong(7000)
                    0
                }
                else -> 0
            }
            if (alpha > 0) {
                paint.color = Color.WHITE
                paint.alpha = alpha.coerceIn(0, 255)
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                paint.alpha = 255
            }
        }
    }

    private companion object {
        const val FRAME_MS = 33L
        const val IDLE_POLL_MS = 500L
        const val MAX_PARTICLES = 1600
    }
}
