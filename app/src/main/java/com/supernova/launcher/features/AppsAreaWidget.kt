package com.supernova.launcher.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.supernova.launcher.R
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt

// The apps area widget: the apps picked for this instance, laid out to
// fit whatever area the widget is dragged to — icons grow and shrink
// with the area on every resize (onAppWidgetOptionsChanged redraws).
// The plate behind them is frosted glass.
class AppsAreaWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> render(context, manager, id) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle?
    ) {
        super.onAppWidgetOptionsChanged(context, manager, id, newOptions)
        render(context, manager, id)
    }

    private fun render(context: Context, manager: AppWidgetManager, id: Int) {
        val views = RemoteViews(context.packageName, R.layout.widget_apps_area)
        views.removeAllViews(R.id.widget_apps_area_rows)
        val locked = FeatureStore.lockedApps(context)
        val reveal = FeatureStore.widgetRevealStage(context)
        val revealedLocked = FeatureStore.adminUnlockedRecently(context) || reveal >= 2
        val safe = FeatureStore.safeLocked(context)
        val allowedPkgs = if (safe) {
            FeatureStore.safeAllowedApps(context)
                .mapNotNull { it.split('/').getOrNull(1) }.toSet()
        } else emptySet()
        val apps = FeatureStore.appsAreaApps(context, id).filter { app ->
            val key = "0/${app.packageName}/${app.className}"
            when {
                key in locked && !revealedLocked -> false
                safe && reveal == 0 -> app.packageName == context.packageName ||
                    app.packageName in allowedPkgs
                reveal == 1 && key in locked -> false
                else -> true
            }
        }
        views.setViewVisibility(
            R.id.widget_apps_area_empty,
            if (apps.isEmpty()) View.VISIBLE else View.GONE
        )
        if (apps.isNotEmpty()) {
            val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull()
            val wDp = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
                ?: options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 240)
                .coerceAtLeast(80)
            val hDp = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                ?: options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) ?: 240)
                .coerceAtLeast(80)
            val density = context.resources.displayMetrics.density
            // A square-ish grid for the area's shape, icons at 62% of a cell.
            val aspect = wDp.toFloat() / hDp
            val cols = ceil(sqrt(apps.size * aspect)).toInt().coerceIn(1, 6)
            val rows = ceil(apps.size.toFloat() / cols).toInt().coerceAtLeast(1)
            val cellDp = min(wDp.toFloat() / cols, hDp.toFloat() / rows)
            val iconPx = (cellDp * density * 0.62f).toInt().coerceIn(24, 320)
            apps.chunked(cols).forEach { rowApps ->
                val row = RemoteViews(context.packageName, R.layout.widget_apps_area_row)
                rowApps.forEach { app ->
                    val cell = RemoteViews(context.packageName, R.layout.widget_apps_area_cell)
                    val label = runCatching {
                        context.packageManager.getActivityInfo(
                            ComponentName(app.packageName, app.className), 0
                        ).loadLabel(context.packageManager).toString()
                    }.getOrDefault(app.packageName)
                    cell.setTextViewText(R.id.widget_apps_area_label, label)
                    iconBitmap(context, app, iconPx)?.let {
                        cell.setImageViewBitmap(R.id.widget_apps_area_icon, it)
                    }
                    runCatching {
                        cell.setOnClickPendingIntent(
                            R.id.widget_apps_area_cell,
                            PendingIntent.getBroadcast(
                                context, 9750 + id * 31 + app.className.hashCode().mod(997),
                                Intent(context, CarouselOpenReceiver::class.java)
                                    .putExtra(CarouselOpenReceiver.EXTRA_PACKAGE, app.packageName)
                                    .putExtra(CarouselOpenReceiver.EXTRA_CLASS, app.className),
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                        )
                    }
                    row.addView(R.id.widget_apps_area_row_root, cell)
                }
                views.addView(R.id.widget_apps_area_rows, row)
            }
        }
        runCatching {
            views.setOnClickPendingIntent(
                R.id.widget_apps_area_empty,
                PendingIntent.getActivity(
                    context, 9760 + id,
                    Intent(context, AppsAreaConfigActivity::class.java)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        }
        manager.updateAppWidget(id, views)
    }

    private fun iconBitmap(context: Context, app: CarouselApp, sizePx: Int): Bitmap? =
        runCatching {
            context.packageManager.getActivityIcon(
                ComponentName(app.packageName, app.className)
            )
        }.getOrNull()?.let { drawable ->
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
            } else {
                Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).also {
                    val canvas = Canvas(it)
                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                    drawable.draw(canvas)
                }
            }
        }
}
