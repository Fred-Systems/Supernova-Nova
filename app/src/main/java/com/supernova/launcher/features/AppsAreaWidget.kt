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
import com.supernova.launcher.appGraph
import com.supernova.launcher.data.LaunchableApp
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

    // A failure in here must never crash the launcher (or leave the widget
    // half-applied): the widget keeps what it last showed, and the failure
    // goes to Diagnostics.
    private fun render(context: Context, manager: AppWidgetManager, id: Int) {
        runCatching { draw(context, manager, id) }
            .onFailure { com.supernova.launcher.Diagnostics.caught("apps area widget", it) }
    }

    private fun draw(context: Context, manager: AppWidgetManager, id: Int) {
        val views = RemoteViews(context.packageName, R.layout.widget_apps_area)
        views.removeAllViews(R.id.widget_apps_area_rows)
        val apps = displayedApps(context, id)
        views.setViewVisibility(
            R.id.widget_apps_area_empty,
            if (apps.isEmpty()) View.VISIBLE else View.GONE
        )
        if (apps.isNotEmpty()) {
            drawRows(context, manager, views, apps, id)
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

    // The app rows of one update: a square-ish grid for the area's shape,
    // icons at 62% of a cell.
    private fun drawRows(
        context: Context,
        manager: AppWidgetManager,
        views: RemoteViews,
        apps: List<CarouselApp>,
        id: Int
    ) {
        val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull()
        val wDp = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
            ?: options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: DEFAULT_AREA_DP)
            .coerceAtLeast(MIN_AREA_DP)
        val hDp = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            ?: options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) ?: DEFAULT_AREA_DP)
            .coerceAtLeast(MIN_AREA_DP)
        val density = context.resources.displayMetrics.density
        val (cols, rows) = gridFor(apps.size, wDp.toFloat() / hDp)
        val cellDp = min(wDp.toFloat() / cols, hDp.toFloat() / rows)
        // Sized like a home-screen icon (the user's icon scale too).
        // Capped: a widget's RemoteViews travel through the binder, whose
        // budget is small, and a huge widget with many apps at full cell
        // size overflowed it (the update was dropped and the widget went
        // blank).
        val iconScale = runCatching { context.appGraph.preferences.latest?.iconScale }
            .getOrNull() ?: 1f
        // More apps, smaller icons: the grid (up to 8 across) and the view's
        // fitCenter scaling do the fitting, and the bitmap cap keeps one
        // update under the binder limit however many apps are picked.
        val iconCapPx = when {
            apps.size > MANY_APPS_HIGH -> SMALL_ICON_PX
            apps.size > MANY_APPS_LOW -> MEDIUM_ICON_PX
            else -> MAX_ICON_PX
        }
        val iconPx = (cellDp * density * ICON_CELL_FRACTION * iconScale).toInt()
            .coerceIn(MIN_ICON_PX, iconCapPx)
        val chunks = apps.chunked(cols)
        chunks.forEachIndexed { rowIndex, rowApps ->
            val row = RemoteViews(context.packageName, R.layout.widget_apps_area_row)
            // A short last row is centred among the full ones.
            val lastRowPad = if (rowIndex == chunks.lastIndex && rowApps.size < cols) {
                (cols - rowApps.size) / 2f
            } else 0f
            if (lastRowPad > 0f) addSpacer(context, row, lastRowPad)
            rowApps.forEach { app -> row.addView(R.id.widget_apps_area_row_root, appCell(context, app, id, iconPx)) }
            if (lastRowPad > 0f) {
                addSpacer(context, row, (cols - rowApps.size) - lastRowPad)
            }
            views.addView(R.id.widget_apps_area_rows, row)
        }
    }

    // One app's cell: its label, its icon, and the tap that opens it.
    private fun appCell(context: Context, app: CarouselApp, id: Int, iconPx: Int): RemoteViews {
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
        return cell
    }

    // Empty cells of a short last row, with the row's own weight: whole
    // spacers, plus one half when the count is odd (the spare cells split
    // evenly on each side, so the row centres under the full ones).
    private fun addSpacer(context: Context, row: RemoteViews, weight: Float) {
        var left = weight
        while (left >= 1f) {
            row.addView(
                R.id.widget_apps_area_row_root,
                RemoteViews(context.packageName, R.layout.widget_apps_area_spacer)
            )
            left -= 1f
        }
        // What is left is exactly half a cell when the spare count is odd.
        if (left > 0f) {
            row.addView(
                R.id.widget_apps_area_row_root,
                RemoteViews(context.packageName, R.layout.widget_apps_area_spacer_half)
            )
        }
    }

    private fun iconBitmap(context: Context, app: CarouselApp, sizePx: Int): Bitmap? {
        // The home screen's own rendering first — icon pack, themed
        // icons, shape and per-app custom icons included — the raw
        // package icon only as a fallback.
        val home = runCatching {
            context.appGraph.catalog.iconFor(
                LaunchableApp(app.packageName, app.className, app.label)
            )
        }.getOrNull()
        val drawable = home ?: runCatching {
            context.packageManager.getActivityIcon(
                ComponentName(app.packageName, app.className)
            )
        }.getOrNull()
        return drawable?.let { drawable ->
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

    companion object {

        // An app icon's share of its cell, and the pixel bounds it is drawn
        // between (a widget's RemoteViews have a small binder budget).
        private const val ICON_CELL_FRACTION = 0.62f
        private const val MIN_ICON_PX = 24
        private const val MAX_ICON_PX = 144
        // Past these counts the per-icon bitmap shrinks, so a crowded area
        // still fits one binder parcel (icons scale to their cells anyway).
        private const val MANY_APPS_LOW = 24
        private const val MANY_APPS_HIGH = 36
        private const val MEDIUM_ICON_PX = 96
        private const val SMALL_ICON_PX = 72
        // The flattest area aspect the grid is worked out for, and its most
        // columns.
        private const val MIN_AREA_ASPECT = 0.05f
        private const val MAX_AREA_COLS = 8
        // A widget's size when the system hasn't said yet.
        private const val DEFAULT_AREA_DP = 240
        private const val MIN_AREA_DP = 80

        // The apps this instance shows right now, in order: locked apps
        // out (unless just revealed by their code), and inside Safe Mode
        // only allowed apps (plus the launcher's own), whatever stage
        // the widget-search reveal has reached.
        fun displayedApps(context: Context, id: Int): List<CarouselApp> {
            val locked = FeatureStore.lockedApps(context)
            val revealedLocked = FeatureStore.adminUnlockedRecently(context) ||
                FeatureStore.widgetRevealStage(context) >= 2
            val safe = FeatureStore.safeLocked(context)
            val allowedPkgs = if (safe) FeatureStore.safeAllowedPackages(context) else emptySet()
            return FeatureStore.appsAreaApps(context, id).filter { app ->
                val key = "0/${app.packageName}/${app.className}"
                when {
                    key in locked && !revealedLocked -> false
                    safe -> app.packageName == context.packageName ||
                        app.packageName in allowedPkgs
                    else -> true
                }
            }
        }

        // The grid apps are laid out on for an area of this shape: columns
        // from the count and the area's aspect, rows to fit them. The same
        // for the provider drawing it and for a drop working out its cell.
        fun gridFor(count: Int, aspect: Float): Pair<Int, Int> {
            if (count <= 0) return 1 to 1
            val cols = ceil(sqrt(count * aspect.coerceAtLeast(MIN_AREA_ASPECT)))
                .toInt().coerceIn(1, MAX_AREA_COLS)
            val rows = ceil(count.toFloat() / cols).toInt().coerceAtLeast(1)
            return cols to rows
        }

        // Adds an app to the area (once), and redraws it.
        fun addApp(context: Context, widgetId: Int, app: CarouselApp) {
            val list = FeatureStore.appsAreaApps(context, widgetId)
            if (list.any { it.packageName == app.packageName && it.className == app.className }) return
            FeatureStore.setAppsAreaApps(context, widgetId, list + app)
            refresh(context, widgetId)
        }

        // Takes an app out of the area, and redraws it.
        fun removeApp(context: Context, widgetId: Int, app: CarouselApp) {
            val list = FeatureStore.appsAreaApps(context, widgetId)
            val kept = list.filterNot {
                it.packageName == app.packageName && it.className == app.className
            }
            if (kept.size == list.size) return
            FeatureStore.setAppsAreaApps(context, widgetId, kept)
            refresh(context, widgetId)
        }

        // A drag inside the widget (the launcher's widget host) lands
        // the app at `fromDisplayed` on `toDisplayed`: move it there in
        // the saved order, the apps in between keeping their places.
        fun moveDisplayedApp(context: Context, widgetId: Int, fromDisplayed: Int, toDisplayed: Int) {
            val displayed = displayedApps(context, widgetId)
            if (fromDisplayed !in displayed.indices || toDisplayed !in displayed.indices ||
                fromDisplayed == toDisplayed
            ) return
            val result = displayed.toMutableList()
            val moving = result.removeAt(fromDisplayed)
            result.add(toDisplayed, moving)
            val without = FeatureStore.appsAreaApps(context, widgetId)
                .filterNot { it.packageName == moving.packageName && it.className == moving.className }
                .toMutableList()
            val anchor = result.getOrNull(toDisplayed + 1)
            val insertAt = if (anchor != null) {
                without.indexOfFirst {
                    it.packageName == anchor.packageName && it.className == anchor.className
                }.coerceAtLeast(0)
            } else {
                without.size
            }
            without.add(insertAt, moving)
            FeatureStore.setAppsAreaApps(context, widgetId, without)
        }

        fun refresh(context: Context, widgetId: Int) {
            val manager = AppWidgetManager.getInstance(context)
            AppsAreaWidgetProvider().onUpdate(context, manager, intArrayOf(widgetId))
        }

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, AppsAreaWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) AppsAreaWidgetProvider().onUpdate(context, manager, ids)
        }
    }
}
