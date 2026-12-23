package com.supernova.launcher.features

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.supernova.launcher.R

// One app of the carousel: its component and label.
data class CarouselApp(val packageName: String, val className: String, val label: String)

// Opens an app picked from the carousel, without the launcher's own guards
// (locked apps are never offered).
class CarouselOpenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return
        val cls = intent.getStringExtra(EXTRA_CLASS).orEmpty()
        val key = "0/$pkg/$cls"
        runCatching {
            if (FeatureStore.isAppLocked(context, key)) return
            val launch = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(pkg, cls))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
        }
    }

    companion object {
        const val EXTRA_PACKAGE = "nova_carousel_package"
        const val EXTRA_CLASS = "nova_carousel_class"
    }
}

// The app carousel widget: the apps the user chose flip past one by one —
// previous peeking left, current big in the middle, next peeking right —
// each opening on a tap. Configure (or Edit apps) changes them any time.
//
// Switching is by swiping (the launcher's widget host intercepts the
// fling and steps by its speed) or by tapping the peeking sides. Auto-
// switching every 2.5 seconds is an option in the carousel's setup, off
// by default; when on, it runs on a handler loop in this (the launcher's)
// process with an alarm as a process-death backstop. Every switch slides
// smoothly: intermediate redraws walk the page in over ~300 ms.
class CarouselWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // Inside Safe Mode the carousel only ever shows allowed apps,
        // whatever was picked before locking.
        val safeAllowed = if (FeatureStore.safeLocked(context)) {
            FeatureStore.safeAllowedApps(context)
        } else null
        val apps = FeatureStore.carouselApps(context).filter {
            !FeatureStore.isAppLocked(context, "0/${it.packageName}/${it.className}") &&
                (safeAllowed == null || it.packageName == context.packageName ||
                    "0/${it.packageName}/${it.className}" in safeAllowed)
        }
        val index = if (apps.isEmpty()) 0 else
            ((FeatureStore.carouselIndex(context) % apps.size) + apps.size) % apps.size
        val current = apps.getOrNull(index)
        val prev = if (apps.size > 1) apps[(index - 1 + apps.size) % apps.size] else null
        val next = if (apps.size > 1) apps[(index + 1) % apps.size] else null
        // How many apps peek on each side (0..5, from the carousel setup).
        val peek = FeatureStore.carouselPeekCount(context)
            .coerceAtMost(if (apps.size > 1) apps.size - 1 else 0)
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_carousel)
            views.setViewVisibility(R.id.carousel_empty, if (current == null) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.carousel_prev, if (prev == null || peek == 0) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.carousel_next, if (next == null || peek == 0) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.carousel_main, if (current == null) View.GONE else View.VISIBLE)
            views.removeAllViews(R.id.carousel_prev)
            views.removeAllViews(R.id.carousel_next)
            if (apps.size > 1 && peek > 0) {
                val density = context.resources.displayMetrics.density
                val textScale = FeatureStore.widgetTextScale(context, id)
                fun peekCell(app: CarouselApp, distance: Int, dir: Int): RemoteViews {
                    val cell = RemoteViews(context.packageName, R.layout.widget_carousel_cell)
                    val sizeDp = listOf(44f, 36f, 30f, 26f, 22f)[(distance - 1).coerceIn(0, 4)]
                    val alpha = listOf(0.55f, 0.42f, 0.32f, 0.24f, 0.18f)[(distance - 1).coerceIn(0, 4)]
                    peekIconBitmap(context, app, (sizeDp * density).toInt(), alpha)?.let {
                        cell.setImageViewBitmap(R.id.widget_carousel_cell_icon, it)
                    }
                    cell.setTextViewText(R.id.widget_carousel_cell_label, app.label)
                    cell.setTextViewTextSize(
                        R.id.widget_carousel_cell_label,
                        android.util.TypedValue.COMPLEX_UNIT_SP, 10f * textScale
                    )
                    cell.setViewVisibility(
                        R.id.widget_carousel_cell_label,
                        if (distance == 1) View.VISIBLE else View.GONE
                    )
                    // Tapping any peeking app slides straight to it, not
                    // just one step toward it.
                    runCatching {
                        cell.setOnClickPendingIntent(
                            R.id.widget_carousel_cell,
                            PendingIntent.getBroadcast(
                                context,
                                REQUEST_STEP + id * REQUEST_STEP_STRIDE +
                                    (if (dir < 0) REQUEST_STEP_PREV_OFFSET else REQUEST_STEP_NEXT_OFFSET) + distance,
                                Intent(context, CarouselWidgetProvider::class.java)
                                    .setAction(ACTION_STEP)
                                    .putExtra(EXTRA_DIR, dir)
                                    .putExtra(EXTRA_STEPS, distance),
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                        )
                    }
                    return cell
                }
                // Previous peeks stack far-to-near; next near-to-far.
                for (d in peek downTo 1) {
                    val app = apps[(index - d + apps.size * 6) % apps.size]
                    views.addView(R.id.carousel_prev, peekCell(app, d, -1))
                }
                for (d in 1..peek) {
                    val app = apps[(index + d) % apps.size]
                    views.addView(R.id.carousel_next, peekCell(app, d, 1))
                }
            }
            if (current != null) {
                views.setTextViewText(R.id.carousel_label, current.label)
                // Mid-slide frames draw the icon offset inside its tile,
                // walking it home — the public-API way to slide a widget.
                val shifted = slideIconBitmap(context, current)
                (shifted ?: iconBitmap(context, current))?.let {
                    views.setImageViewBitmap(R.id.carousel_icon, it)
                }
                runCatching {
                    views.setOnClickPendingIntent(
                        R.id.carousel_page,
                        PendingIntent.getBroadcast(
                            context, 9603 + id,
                            Intent(context, CarouselOpenReceiver::class.java)
                                .putExtra(CarouselOpenReceiver.EXTRA_PACKAGE, current.packageName)
                                .putExtra(CarouselOpenReceiver.EXTRA_CLASS, current.className),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                }
            }
            // The peeking sides switch pages on tap (any launcher); a
            // swipe on ours steps by fling speed in the widget host.
            if (prev != null) {
                runCatching {
                    views.setOnClickPendingIntent(
                        R.id.carousel_prev,
                        PendingIntent.getBroadcast(
                            context, 9611 + id,
                            Intent(context, CarouselWidgetProvider::class.java).setAction(ACTION_PREV),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                }
            }
            if (next != null) {
                runCatching {
                    views.setOnClickPendingIntent(
                        R.id.carousel_next,
                        PendingIntent.getBroadcast(
                            context, 9612 + id,
                            Intent(context, CarouselWidgetProvider::class.java).setAction(ACTION_NEXT),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                }
            }
            // (Slide frames ride on the main icon bitmap above.)
            // Text size from the widget's edit menu (letters only).
            applyTextScale(
                views, context, id,
                mapOf(
                    R.id.carousel_label to 14f,
                    R.id.carousel_empty to 12f,
                    R.id.carousel_edit to 11f
                )
            )
            runCatching {
                views.setOnClickPendingIntent(
                    R.id.carousel_edit,
                    PendingIntent.getActivity(
                        context, 9601 + id,
                        Intent(context, CarouselConfigActivity::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            manager.updateAppWidget(id, views)
        }
        if (apps.size > 1 && FeatureStore.carouselAutoSwitch(context)) {
            startFlipLoop(context)
            scheduleFlip(context)
        } else {
            stopFlipLoop()
            cancelFlip(context)
        }
    }

    // The main icon for this frame: while a slide runs it starts offset
    // toward the side it came from and walks home over the frames.
    private fun slideIconBitmap(context: Context, app: CarouselApp): Bitmap? {
        val dir = animDir
        val step = animStep
        if (dir == 0 || step !in 0 until ANIM_STEPS) return null
        val base = iconBitmap(context, app) ?: return null
        val frac = (step + 1).toFloat() / ANIM_STEPS
        val range = 44f * context.resources.displayMetrics.density
        val dx = (dir * (1f - frac) * range).toInt()
        if (dx == 0) return base
        val out = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(base, dx.toFloat(), 0f, null)
        return out
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_FLIP -> advance(context, fromAlarm = true)
            ACTION_PREV -> stepBy(context, -1)
            ACTION_NEXT -> stepBy(context, 1)
            ACTION_STEP -> stepBy(
                context,
                intent.getIntExtra(EXTRA_DIR, 1),
                intent.getIntExtra(EXTRA_STEPS, 1)
            )
        }
    }

    override fun onDisabled(context: Context) {
        stopFlipLoop()
        cancelFlip(context)
    }

    companion object {
        const val ACTION_FLIP = "com.supernova.launcher.features.CAROUSEL_FLIP"
        const val ACTION_PREV = "com.supernova.launcher.features.CAROUSEL_PREV"
        const val ACTION_NEXT = "com.supernova.launcher.features.CAROUSEL_NEXT"
        // Tap a peeking app: slide straight to it (EXTRA_DIR/EXTRA_STEPS).
        const val ACTION_STEP = "com.supernova.launcher.features.CAROUSEL_STEP"
        const val EXTRA_DIR = "nova_carousel_dir"
        const val EXTRA_STEPS = "nova_carousel_steps"
        // Per-peek tap request codes: base + widget id * stride + side
        // offset + distance (distances are 1..5, well inside a stride).
        private const val REQUEST_STEP = 9700
        private const val REQUEST_STEP_STRIDE = 64
        private const val REQUEST_STEP_PREV_OFFSET = 0
        private const val REQUEST_STEP_NEXT_OFFSET = 32
        private const val FLIP_MS = 2500L
        private const val REQUEST_FLIP = 9604
        private const val ANIM_STEPS = 6
        private const val ANIM_FRAME_MS = 50L

        private val flipHandler = android.os.Handler(android.os.Looper.getMainLooper())
        private var flipRunning = false

        // Slide-in animation state, walked by animRunnable after a step.
        @Volatile private var animDir = 0
        @Volatile private var animStep = ANIM_STEPS

        private val animRunnable = object : Runnable {
            override fun run() {
                val ctx = appContext ?: return
                animStep++
                refreshAll(ctx)
                if (animStep < ANIM_STEPS) {
                    flipHandler.postDelayed(this, ANIM_FRAME_MS)
                } else {
                    animDir = 0
                }
            }
        }

        private val flipRunnable = object : Runnable {
            override fun run() {
                val ctx = appContext ?: return
                advance(ctx, fromAlarm = false)
                if (flipRunning) flipHandler.postDelayed(this, FLIP_MS)
            }
        }

        @Volatile
        private var appContext: Context? = null

        fun startFlipLoop(context: Context) {
            appContext = context.applicationContext
            if (flipRunning) return
            flipRunning = true
            flipHandler.postDelayed(flipRunnable, FLIP_MS)
        }

        fun stopFlipLoop() {
            flipRunning = false
            flipHandler.removeCallbacks(flipRunnable)
        }

        // Advance one page unless a flip (handler or alarm) just did.
        // Only runs while auto-switching is on.
        fun advance(context: Context, fromAlarm: Boolean) {
            if (!FeatureStore.carouselAutoSwitch(context)) return
            val now = System.currentTimeMillis()
            if (now - FeatureStore.carouselLastFlipAt(context) < 2000L) return
            FeatureStore.setCarouselLastFlipAt(context, now)
            stepBy(context, 1)
        }

        // Move `steps` pages in `dir` (+1 next, -1 previous), sliding the
        // new page in. A fast fling steps several pages at once.
        fun stepBy(context: Context, dir: Int, steps: Int = 1) {
            val apps = FeatureStore.carouselApps(context)
            if (apps.size <= 1 || dir == 0) return
            appContext = context.applicationContext
            val count = steps.coerceIn(1, 12)
            FeatureStore.setCarouselIndex(
                context, FeatureStore.carouselIndex(context) + dir * count
            )
            FeatureStore.setCarouselLastFlipAt(context, System.currentTimeMillis())
            animDir = dir
            animStep = 0
            flipHandler.removeCallbacks(animRunnable)
            refreshAll(context)
            flipHandler.postDelayed(animRunnable, ANIM_FRAME_MS)
        }

        private fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, CarouselWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) {
                CarouselWidgetProvider().onUpdate(context, manager, ids)
            }
        }

        private fun flipIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context, REQUEST_FLIP,
                Intent(context, CarouselWidgetProvider::class.java).setAction(ACTION_FLIP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        fun scheduleFlip(context: Context) {
            runCatching {
                val alarms = context.getSystemService(AlarmManager::class.java) ?: return
                val pi = flipIntent(context)
                val at = SystemClock.elapsedRealtime() + FLIP_MS
                val canExact = android.os.Build.VERSION.SDK_INT >= 31 &&
                    alarms.canScheduleExactAlarms()
                if (canExact) {
                    alarms.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi
                    )
                } else {
                    alarms.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi
                    )
                }
            }
        }

        fun cancelFlip(context: Context) {
            runCatching {
                val alarms = context.getSystemService(AlarmManager::class.java) ?: return
                alarms.cancel(flipIntent(context))
            }
        }

        // A peek icon at an exact size with its fade baked in (RemoteViews
        // cannot set a child image's alpha per instance).
        private fun peekIconBitmap(
            context: Context, app: CarouselApp, sizePx: Int, alpha: Float
        ): Bitmap? {
            val base = iconBitmap(context, app) ?: return null
            val scaled = if (base.width == sizePx && base.height == sizePx) base
                else Bitmap.createScaledBitmap(base, sizePx, sizePx, true)
            if (alpha >= 0.99f) return scaled
            val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = android.graphics.Paint().apply {
                this.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
            }
            canvas.drawBitmap(scaled, 0f, 0f, paint)
            if (scaled !== base) scaled.recycle()
            return out
        }

        private fun iconBitmap(context: Context, app: CarouselApp): Bitmap? =
            runCatching {
                context.packageManager.getActivityIcon(
                    ComponentName(app.packageName, app.className)
                )
            }.getOrNull()?.let { bitmapOf(context, it) }

        private fun bitmapOf(context: Context, drawable: Drawable): Bitmap? {
            val size = (64 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            return if (drawable is BitmapDrawable && drawable.bitmap != null) {
                Bitmap.createScaledBitmap(drawable.bitmap, size, size, true)
            } else {
                Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
                    val canvas = Canvas(it)
                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                    drawable.draw(canvas)
                }
            }
        }
    }
}
