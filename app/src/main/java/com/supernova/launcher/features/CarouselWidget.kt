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

// The app carousel widget: the apps the user chose flip past one by one,
// each opening on a tap. Configure (or Edit apps) changes them any time.
//
// Flipping is a single redrawn page advanced by an alarm every few
// seconds: the previous AdapterViewFlipper/RemoteViewsService page never
// rendered anything in this host, leaving the widget blank however many
// apps were picked.
class CarouselWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val apps = FeatureStore.carouselApps(context).filter {
            !FeatureStore.isAppLocked(context, "0/${it.packageName}/${it.className}")
        }
        val index = if (apps.isEmpty()) 0 else
            ((FeatureStore.carouselIndex(context) % apps.size) + apps.size) % apps.size
        val current = apps.getOrNull(index)
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_carousel)
            views.setViewVisibility(R.id.carousel_empty, if (current == null) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.carousel_icon, if (current == null) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.carousel_label, if (current == null) View.GONE else View.VISIBLE)
            if (current != null) {
                views.setTextViewText(R.id.carousel_label, current.label)
                runCatching {
                    context.packageManager.getActivityIcon(
                        ComponentName(current.packageName, current.className)
                    )
                }.getOrNull()?.let { drawable ->
                    bitmapOf(context, drawable)?.let {
                        views.setImageViewBitmap(R.id.carousel_icon, it)
                    }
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
        if (apps.size > 1) scheduleFlip(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_FLIP) return
        val apps = FeatureStore.carouselApps(context)
        if (apps.size > 1) {
            FeatureStore.setCarouselIndex(context, FeatureStore.carouselIndex(context) + 1)
        }
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, CarouselWidgetProvider::class.java)
        )
        if (ids.isNotEmpty()) onUpdate(context, manager, ids) else scheduleFlip(context)
    }

    override fun onDisabled(context: Context) {
        cancelFlip(context)
    }

    companion object {
        const val ACTION_FLIP = "com.supernova.launcher.features.CAROUSEL_FLIP"
        private const val FLIP_MS = 3000L
        private const val REQUEST_FLIP = 9604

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
