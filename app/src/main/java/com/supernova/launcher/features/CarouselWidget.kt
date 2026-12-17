package com.supernova.launcher.features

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
import android.net.Uri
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
class CarouselWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_carousel)
            val serviceIntent = Intent(context, CarouselWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.carousel_flipper, serviceIntent)
            views.setDisplayedChild(R.id.carousel_flipper, 0)
            views.setInt(R.id.carousel_flipper, "setFlipInterval", FLIP_MS)
            views.setBoolean(R.id.carousel_flipper, "setAutoStart", true)
            views.setEmptyView(R.id.carousel_flipper, R.id.carousel_empty)
            // A tapped app fills its component into this template.
            views.setPendingIntentTemplate(
                R.id.carousel_flipper,
                PendingIntent.getBroadcast(
                    context, 9602,
                    Intent(context, CarouselOpenReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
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
            runCatching { manager.notifyAppWidgetViewDataChanged(id, R.id.carousel_flipper) }
        }
    }

    companion object {
        private const val FLIP_MS = 3000
    }
}

// The carousel's flipping pages: one app per page.
class CarouselWidgetService : android.widget.RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(private val context: Context) : RemoteViewsFactory {
        private var apps: List<CarouselApp> = emptyList()

        override fun onCreate() = Unit

        override fun onDataSetChanged() {
            apps = FeatureStore.carouselApps(context).filter {
                !FeatureStore.isAppLocked(context, "0/${it.packageName}/${it.className}")
            }
        }

        override fun onDestroy() {
            apps = emptyList()
        }

        override fun getCount(): Int = apps.size
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = position.toLong()
        override fun hasStableIds(): Boolean = false
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews? {
            val app = apps.getOrNull(position) ?: return null
            val views = RemoteViews(context.packageName, R.layout.widget_carousel_item)
            views.setTextViewText(R.id.carousel_item_label, app.label)
            runCatching {
                context.packageManager.getActivityIcon(ComponentName(app.packageName, app.className))
            }.getOrNull()?.let { drawable ->
                bitmapOf(drawable)?.let { views.setImageViewBitmap(R.id.carousel_item_icon, it) }
            }
            views.setOnClickFillInIntent(
                R.id.carousel_item_root,
                Intent()
                    .putExtra(CarouselOpenReceiver.EXTRA_PACKAGE, app.packageName)
                    .putExtra(CarouselOpenReceiver.EXTRA_CLASS, app.className)
            )
            return views
        }

        private fun bitmapOf(drawable: Drawable): Bitmap? {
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
