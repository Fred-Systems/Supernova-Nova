package com.supernova.launcher.features

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

// Built-in wallpapers drawn on the device: gradients with a few shapes,
// in sections the user can browse. Nothing is downloaded; each one renders
// at the screen's size when it is applied.
object BuiltInWallpapers {

    enum class Kind { NONE, ORBS, WAVES, PEAKS, SUN, STARS, CITY, ARCH, PHOTO }

    data class Entry(
        val id: String,
        val name: String,
        val theme: String,
        val top: Int,
        val bottom: Int,
        val accent: Int,
        val kind: Kind,
        // Bundled picture (assets/...webp|jpg) for PHOTO entries: the 33
        // weather images and the real photographs.
        val asset: String = "",
        // A picture from the user's own added folder (absolute path);
        // "" for everything bundled or drawn.
        val file: String = ""
    )

    private fun c(hex: String): Int = Color.parseColor(hex)

    val THEMES = listOf("Weather", "Photos", "Dark", "Abstract", "Nature", "Water", "Great views", "Landmarks")

    private val DRAWN: List<Entry> = listOf(
        // Dark
        Entry("midnight", "Midnight", "Dark", c("#050810"), c("#14233E"), c("#7FB8E8"), Kind.STARS),
        Entry("charcoal", "Charcoal glow", "Dark", c("#0D0D12"), c("#23232E"), c("#EF476F"), Kind.ORBS),
        Entry("violet_night", "Violet night", "Dark", c("#12082B"), c("#3B1470"), c("#B388FF"), Kind.STARS),
        Entry("ember_dark", "Ember dark", "Dark", c("#140A08"), c("#3A1512"), c("#FF8C42"), Kind.ORBS),
        Entry("deep_sea_dark", "Deep sea", "Dark", c("#02141C"), c("#0B3D4A"), c("#2EC4B6"), Kind.WAVES),
        // Abstract
        Entry("aurora", "Aurora", "Abstract", c("#06121F"), c("#11324A"), c("#2EC4B6"), Kind.WAVES),
        Entry("sunset_orbs", "Sunset orbs", "Abstract", c("#2D1B4E"), c("#FF8C42"), c("#FFD166"), Kind.ORBS),
        Entry("candy", "Candy", "Abstract", c("#3A1C5C"), c("#B5179E"), c("#F15BB5"), Kind.ORBS),
        Entry("mint", "Mint mist", "Abstract", c("#06302B"), c("#2EC4B6"), c("#8AC926"), Kind.WAVES),
        Entry("gold_lines", "Golden hour", "Abstract", c("#1C1206"), c("#8A5A2B"), c("#FFD166"), Kind.WAVES),
        // Nature
        Entry("meadow_morning", "Meadow morning", "Nature", c("#7FB8E8"), c("#DFF3C9"), c("#FFD166"), Kind.SUN),
        Entry("forest", "Forest dusk", "Nature", c("#0E2A1D"), c("#2E5A3E"), c("#FFD166"), Kind.PEAKS),
        Entry("alpine", "Alpine peaks", "Nature", c("#3A6EA5"), c("#DCEBF5"), c("#FFFFFF"), Kind.PEAKS),
        Entry("desert", "Desert dunes", "Nature", c("#E8A24A"), c("#F7D08A"), c("#B5179E"), Kind.WAVES),
        Entry("bloom", "Spring bloom", "Nature", c("#FDE8F3"), c("#F8BBD0"), c("#EF476F"), Kind.ORBS),
        // Water
        Entry("ocean", "Ocean", "Water", c("#0B3D91"), c("#4FC3E8"), c("#FFFFFF"), Kind.WAVES),
        Entry("lagoon", "Lagoon", "Water", c("#0E5A6D"), c("#7FE3D0"), c("#FFFFFF"), Kind.WAVES),
        Entry("rain", "Rainy day", "Water", c("#35586C"), c("#7FA8B8"), c("#FFFFFF"), Kind.WAVES),
        Entry("deep_blue", "Deep blue", "Water", c("#02182E"), c("#0B4F6C"), c("#7FB8E8"), Kind.ORBS),
        // Great views
        Entry("grand_vista", "Grand vista", "Great views", c("#2E4A7A"), c("#FFB36B"), c("#FFD166"), Kind.PEAKS),
        Entry("sunrise_vista", "Sunrise vista", "Great views", c("#35586C"), c("#FFD9A0"), c("#FF8C42"), Kind.SUN),
        Entry("starry_vista", "Starry vista", "Great views", c("#05081C"), c("#1B2A52"), c("#FFFFFF"), Kind.STARS),
        Entry("misty_vista", "Misty hills", "Great views", c("#54677D"), c("#D8E2EC"), c("#FFFFFF"), Kind.PEAKS),
        // Landmarks (drawn silhouettes)
        Entry("city_night", "City night", "Landmarks", c("#0B1026"), c("#3A2E5C"), c("#FFD166"), Kind.CITY),
        Entry("arches", "Old arches", "Landmarks", c("#E8A24A"), c("#8A4B2B"), c("#3A2415"), Kind.ARCH),
        Entry("skyline_sunset", "Skyline sunset", "Landmarks", c("#2D1B4E"), c("#FF7B54"), c("#FFD166"), Kind.CITY),
        Entry("towers", "Towers at dusk", "Landmarks", c("#14213D"), c("#4A3A6B"), c("#FCA311"), Kind.CITY)
    )

    // The weather set: all 33 bundled images, individually pickable.
    private val WEATHER_ENTRIES: List<Entry> = WeatherWallpapers.ALL_FILES.map { file ->
        Entry(
            id = "weather_" + file.removeSuffix(".webp"),
            name = "Weather · " + WeatherWallpapers.labelOf(file),
            theme = "Weather",
            top = 0, bottom = 0, accent = 0,
            kind = Kind.PHOTO,
            asset = "weather_wallpapers/$file"
        )
    }

    // Real photographs (Lorem Picsum/Unsplash, free to use), bundled.
    private val PHOTO_ENTRIES: List<Entry> = listOf(
        Triple("photo_1015", "Fjord cliffs", "photos/photo_1015.jpg"),
        Triple("photo_1016", "Red canyon at sunset", "photos/photo_1016.jpg"),
        Triple("photo_1018", "Green mountain road", "photos/photo_1018.jpg"),
        Triple("photo_1019", "Stormy sea", "photos/photo_1019.jpg"),
        Triple("photo_1025", "Pug in a blanket", "photos/photo_1025.jpg"),
        Triple("photo_1029", "City park from above", "photos/photo_1029.jpg"),
        Triple("photo_1036", "Snowy mountain camp", "photos/photo_1036.jpg"),
        Triple("photo_1039", "Forest waterfall valley", "photos/photo_1039.jpg"),
        Triple("photo_1043", "Cliff, pines and lake", "photos/photo_1043.jpg"),
        Triple("photo_1044", "Misty river forest", "photos/photo_1044.jpg"),
        Triple("photo_1047", "City alley", "photos/photo_1047.jpg"),
        Triple("photo_1048", "Glass tower from below", "photos/photo_1048.jpg"),
        Triple("photo_1053", "Ocean waves from above", "photos/photo_1053.jpg"),
        Triple("photo_1060", "Pour-over coffee", "photos/photo_1060.jpg"),
        Triple("photo_1067", "City skyline at dusk", "photos/photo_1067.jpg"),
        Triple("photo_1074", "Lioness close-up", "photos/photo_1074.jpg"),
        Triple("photo_1080", "Strawberries", "photos/photo_1080.jpg"),
        Triple("photo_1081", "White zigzag building", "photos/photo_1081.jpg"),
        Triple("photo_1082", "Piano keys", "photos/photo_1082.jpg"),
        Triple("photo_1084", "Walrus on the beach", "photos/photo_1084.jpg"),
        Triple("photo_212", "Street with bicycles", "photos/photo_212.jpg"),
        Triple("photo_292", "Onion, herbs and peppercorns", "photos/photo_292.jpg"),
        Triple("photo_360", "Orange flowers", "photos/photo_360.jpg"),
        Triple("photo_429", "Raspberries", "photos/photo_429.jpg")
    ).map { (id, name, asset) ->
        Entry(id, name, "Photos", 0, 0, 0, Kind.PHOTO, asset)
    }

    // The newest additions lead: weather first, then photographs, then drawn.
    val ALL: List<Entry> = WEATHER_ENTRIES + PHOTO_ENTRIES + DRAWN

    fun byId(id: String): Entry? = ALL.firstOrNull { it.id == id }

    fun ofTheme(theme: String): List<Entry> =
        if (theme.isBlank() || theme == "All") ALL else ALL.filter { it.theme == theme }

    // The user's own added pictures, as entries in the "Mine" section.
    // Never offered inside Safe Mode: there, only the bundled set shows.
    fun mineEntries(context: android.content.Context): List<Entry> =
        FeatureStore.myWallpaperFiles(context).map { file ->
            Entry(
                id = "mine_" + file.nameWithoutExtension,
                name = file.nameWithoutExtension,
                theme = "Mine",
                top = 0, bottom = 0, accent = 0,
                kind = Kind.PHOTO,
                file = file.absolutePath
            )
        }

    fun entriesWithMine(context: android.content.Context): List<Entry> =
        if (FeatureStore.safeLocked(context)) ALL else ALL + mineEntries(context)

    fun ofTheme(context: android.content.Context, theme: String): List<Entry> = when {
        theme.isBlank() || theme == "All" -> entriesWithMine(context)
        theme == "Mine" -> if (FeatureStore.safeLocked(context)) emptyList() else mineEntries(context)
        else -> ALL.filter { it.theme == theme }
    }

    // Deterministic choice for a day, so every phone shows the same daily
    // wallpaper and there is nothing to store but the day it ran.
    fun dailyFor(dayKey: String, theme: String): Entry {
        val pool = ofTheme(theme)
        val seed = (dayKey + theme).hashCode().toLong()
        return pool[(seed and 0x7FFFFFFFL).toInt() % pool.size]
    }

    // The daily choice with its picture source: the built-in collection
    // (theme-filtered), only the user's folder, or both. Inside Safe
    // Mode the folder never contributes, whatever the source says.
    fun dailyFor(
        context: android.content.Context, dayKey: String, theme: String, source: String
    ): Entry {
        val mine = if (FeatureStore.safeLocked(context)) emptyList() else mineEntries(context)
        val pool = when (source) {
            "folder" -> mine.ifEmpty { ofTheme(theme) }
            "both" -> ofTheme(context, theme)
            else -> ofTheme(theme)
        }.ifEmpty { ALL }
        val seed = (dayKey + theme + source).hashCode().toLong()
        return pool[(seed and 0x7FFFFFFFL).toInt() % pool.size]
    }

    // A folder picture centre-cropped to the size, like the bundled
    // photographs decode.
    private fun decodeFileCenterCrop(path: String, width: Int, height: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width &&
            bounds.outHeight / (sample * 2) >= height
        ) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(path, opts)?.let { decoded ->
            if (decoded.width == width && decoded.height == height) {
                decoded
            } else {
                val scale = maxOf(width.toFloat() / decoded.width, height.toFloat() / decoded.height)
                val scaledW = (decoded.width * scale).toInt().coerceAtLeast(width)
                val scaledH = (decoded.height * scale).toInt().coerceAtLeast(height)
                val scaled = Bitmap.createScaledBitmap(decoded, scaledW, scaledH, true)
                if (scaled !== decoded) decoded.recycle()
                val left = ((scaledW - width) / 2).coerceAtLeast(0)
                val top = ((scaledH - height) / 2).coerceAtLeast(0)
                val cropped = Bitmap.createBitmap(scaled, left, top, width, height)
                if (cropped !== scaled) scaled.recycle()
                cropped
            }
        }
    }

    // The wallpaper at width x height, with a context for photo entries
    // (bundled pictures decode centre-cropped to the size).
    fun render(context: android.content.Context, entry: Entry, width: Int, height: Int): Bitmap {
        val fromFile = if (entry.file.isNotBlank()) {
            decodeFileCenterCrop(entry.file, width, height)
        } else null
        val fromAsset = if (fromFile == null && entry.asset.isNotBlank()) {
            WeatherWallpapers.decodeAsset(context, entry.asset, width, height)
        } else null
        return fromFile ?: fromAsset ?: render(entry, width, height)
    }

    // The wallpaper at width x height (drawn entries; photo entries need
    // the context overload above).
    fun render(entry: Entry, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { isAntiAlias = true }
        paint.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(), entry.top, entry.bottom, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        val rnd = Random(entry.id.hashCode())
        when (entry.kind) {
            Kind.NONE -> Unit
            Kind.ORBS -> drawOrbs(canvas, paint, entry, width, height, rnd)
            Kind.WAVES -> drawWaves(canvas, paint, entry, width, height)
            Kind.PEAKS -> drawPeaks(canvas, paint, entry, width, height, rnd)
            Kind.SUN -> drawSun(canvas, paint, entry, width, height)
            Kind.STARS -> drawStars(canvas, paint, entry, width, height, rnd)
            Kind.CITY -> drawCity(canvas, paint, entry, width, height, rnd)
            Kind.ARCH -> drawArches(canvas, paint, entry, width, height)
            Kind.PHOTO -> Unit // decoded from assets by the context overload
        }
        return bitmap
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (alpha shl 24) or (color and 0xFFFFFF)

    private fun drawOrbs(canvas: Canvas, paint: Paint, entry: Entry, w: Int, h: Int, rnd: Random) {
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(entry.accent, 90)
        repeat(9) {
            val r = (w * (0.08f + rnd.nextFloat() * 0.22f))
            canvas.drawCircle(
                rnd.nextFloat() * w, rnd.nextFloat() * h, r, paint
            )
        }
        paint.color = withAlpha(entry.accent, 45)
        repeat(6) {
            val r = (w * (0.16f + rnd.nextFloat() * 0.3f))
            canvas.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, r, paint)
        }
    }

    private fun drawWaves(canvas: Canvas, paint: Paint, entry: Entry, w: Int, h: Int) {
        paint.style = Paint.Style.FILL
        val bands = 5
        for (b in 0 until bands) {
            val baseY = h * (0.55f + b * 0.09f)
            val amp = h * 0.03f * (1 + b)
            val path = Path()
            path.moveTo(0f, baseY)
            var x = 0f
            while (x <= w) {
                path.lineTo(x, baseY + sin(x / w.toFloat() * PI * 2 * (1 + b * 0.3)).toFloat() * amp)
                x += w / 40f
            }
            path.lineTo(w.toFloat(), h.toFloat())
            path.lineTo(0f, h.toFloat())
            path.close()
            paint.color = withAlpha(entry.accent, 34 + b * 16)
            canvas.drawPath(path, paint)
        }
    }

    private fun drawPeaks(canvas: Canvas, paint: Paint, entry: Entry, w: Int, h: Int, rnd: Random) {
        paint.style = Paint.Style.FILL
        // A soft sun first, so the peaks read against it.
        paint.color = withAlpha(entry.accent, 190)
        canvas.drawCircle(w * 0.72f, h * 0.26f, w * 0.09f, paint)
        val layers = listOf(0.52f to 70, 0.64f to 130, 0.78f to 200)
        layers.forEach { (baseFrac, alpha) ->
            val baseY = h * baseFrac
            val path = Path()
            path.moveTo(0f, h.toFloat())
            path.lineTo(0f, baseY + h * 0.05f)
            var x = 0f
            while (x < w) {
                val peakX = x + w * (0.08f + rnd.nextFloat() * 0.12f)
                val peakY = baseY - h * (0.05f + rnd.nextFloat() * 0.1f)
                val valleyX = peakX + w * (0.08f + rnd.nextFloat() * 0.12f)
                val valleyY = baseY + h * (0.01f + rnd.nextFloat() * 0.04f)
                path.lineTo(peakX, peakY)
                path.lineTo(valleyX.coerceAtMost(w.toFloat()), valleyY)
                x = valleyX
            }
            path.lineTo(w.toFloat(), h.toFloat())
            path.close()
            paint.color = withAlpha(Color.BLACK, alpha)
            canvas.drawPath(path, paint)
        }
    }

    private fun drawSun(canvas: Canvas, paint: Paint, entry: Entry, w: Int, h: Int) {
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(entry.accent, 200)
        canvas.drawCircle(w * 0.5f, h * 0.34f, w * 0.16f, paint)
        paint.color = withAlpha(entry.accent, 60)
        canvas.drawCircle(w * 0.5f, h * 0.34f, w * 0.24f, paint)
        paint.color = withAlpha(entry.bottom, 140)
        val path = Path().apply {
            moveTo(0f, h.toFloat())
            lineTo(0f, h * 0.68f)
            quadTo(w * 0.5f, h * 0.58f, w.toFloat(), h * 0.7f)
            lineTo(w.toFloat(), h.toFloat())
            close()
        }
        canvas.drawPath(path, paint)
    }

    private fun drawStars(canvas: Canvas, paint: Paint, entry: Entry, w: Int, h: Int, rnd: Random) {
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(entry.accent, 230)
        repeat(140) {
            val r = 1f + rnd.nextFloat() * 2.2f * (w / 1080f + 0.4f)
            canvas.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h * 0.75f, r, paint)
        }
        paint.color = withAlpha(entry.accent, 180)
        canvas.drawCircle(w * 0.78f, h * 0.16f, w * 0.045f, paint)
    }

    private fun drawCity(canvas: Canvas, paint: Paint, entry: Entry, w: Int, h: Int, rnd: Random) {
        paint.style = Paint.Style.FILL
        // Moon or low sun behind the towers.
        paint.color = withAlpha(entry.accent, 200)
        canvas.drawCircle(w * 0.5f, h * 0.3f, w * 0.07f, paint)
        paint.color = withAlpha(Color.BLACK, 215)
        var x = 0f
        while (x < w) {
            val bw = w * (0.07f + rnd.nextFloat() * 0.09f)
            val bh = h * (0.18f + rnd.nextFloat() * 0.3f)
            canvas.drawRect(x, h - bh, x + bw, h.toFloat(), paint)
            x += bw + w * 0.012f
        }
        // Lit windows.
        paint.color = withAlpha(entry.accent, 230)
        repeat(90) {
            val wx = rnd.nextFloat() * w
            val wy = h * (0.55f + rnd.nextFloat() * 0.42f)
            val s = w * 0.008f
            canvas.drawRect(wx, wy, wx + s, wy + s * 1.4f, paint)
        }
    }

    private fun drawArches(canvas: Canvas, paint: Paint, entry: Entry, w: Int, h: Int) {
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(entry.accent, 235)
        val baseY = h * 0.86f
        // A row of arches: piers and semicircular tops over a base band.
        val count = 4
        val archW = w / count.toFloat()
        for (i in 0 until count) {
            val left = i * archW + archW * 0.16f
            val right = (i + 1) * archW - archW * 0.16f
            val top = h * 0.34f
            val path = Path().apply {
                moveTo(left, baseY)
                lineTo(left, top + (right - left) / 2)
                arcTo(
                    android.graphics.RectF(left, top, right, top + (right - left)),
                    180f, 180f, true
                )
                lineTo(right, baseY)
                close()
            }
            canvas.drawPath(path, paint)
        }
        canvas.drawRect(0f, baseY, w.toFloat(), h.toFloat(), paint)
    }
}
