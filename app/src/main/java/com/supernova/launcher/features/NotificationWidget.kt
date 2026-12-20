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
import android.net.Uri
import android.provider.Settings
import android.widget.RemoteViews
import com.supernova.launcher.R
import com.supernova.launcher.notification.SupernovaNotificationListener

// The Notifications widget: every active notification in a scrollable list,
// newest first, each row opening its app. Needs notification access (the
// listener the launcher already hosts); the empty row offers it.
class NotificationWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_notifications)
            val listIntent = Intent(context, NotificationWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.widget_notifications_list, listIntent)
            views.setEmptyView(R.id.widget_notifications_list, R.id.widget_notifications_empty)
            if (SupernovaNotificationListener.isEnabled(context)) {
                views.setTextViewText(
                    R.id.widget_notifications_empty,
                    context.getString(R.string.widget_notifications_empty)
                )
            } else {
                views.setTextViewText(
                    R.id.widget_notifications_empty,
                    context.getString(R.string.widget_notifications_access)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_notifications_empty,
                    PendingIntent.getActivity(
                        context, 9401,
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            // Rows fill this template in with their notification's key.
            val template = Intent(context, NotificationWidgetProvider::class.java)
                .setAction(ACTION_ROW_CLICK)
            views.setPendingIntentTemplate(
                R.id.widget_notifications_list,
                PendingIntent.getBroadcast(
                    context, 9402, template,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
            )
            // A tap on the widget's own background refreshes it, so it never
            // falls through to the launcher behind.
            runCatching {
                views.setOnClickPendingIntent(
                    R.id.widget_notifications_root,
                    PendingIntent.getBroadcast(
                        context, 9403,
                        Intent(context, NotificationWidgetProvider::class.java).setAction(ACTION_REFRESH),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            manager.updateAppWidget(id, views)
            runCatching { manager.notifyAppWidgetViewDataChanged(id, R.id.widget_notifications_list) }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val manager = AppWidgetManager.getInstance(context)
            onUpdate(context, manager, manager.getAppWidgetIds(
                ComponentName(context, NotificationWidgetProvider::class.java)
            ))
            return
        }
        if (intent.action != ACTION_ROW_CLICK) return
        val key = intent.getStringExtra(EXTRA_ROW_KEY) ?: return
        val row = SupernovaNotificationListener.notificationRows().firstOrNull { it.key == key } ?: return
        runCatching { row.contentIntent?.send() }
    }

    companion object {
        const val ACTION_ROW_CLICK = "com.supernova.launcher.features.NOTIFICATION_ROW_CLICK"
        const val EXTRA_ROW_KEY = "nova_notification_row_key"
        const val ACTION_REFRESH = "com.supernova.launcher.features.NOTIFICATION_WIDGET_REFRESH"
    }
}

// The list's contents for one widget: the listener's live rows.
class NotificationWidgetService : android.widget.RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        Factory(applicationContext, intent.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 0))

    private class Factory(
        private val context: Context,
        private val widgetId: Int = 0
    ) : RemoteViewsFactory {
        private var rows: List<com.supernova.launcher.notification.NotificationRow> = emptyList()

        override fun onCreate() = Unit
        override fun onDataSetChanged() {
            rows = SupernovaNotificationListener.notificationRows()
        }
        override fun onDestroy() {
            rows = emptyList()
        }
        override fun getCount(): Int = rows.size
        override fun getViewTypeCount(): Int = 1
        override fun getLoadingView(): RemoteViews? = null
        override fun getItemId(position: Int): Long = rows.getOrNull(position)?.postTime ?: 0L
        override fun hasStableIds(): Boolean = false

        override fun getViewAt(position: Int): RemoteViews? {
            val row = rows.getOrNull(position) ?: return null
            val views = RemoteViews(context.packageName, R.layout.widget_notification_row)
            views.setTextViewText(R.id.widget_notification_app, row.appLabel)
            views.setTextViewText(R.id.widget_notification_title, row.title)
            views.setTextViewText(R.id.widget_notification_text, row.text)
            views.setTextViewText(
                R.id.widget_notification_time,
                com.supernova.launcher.AppFormat.time(context, row.postTime)
            )
            applyTextScale(
                views, context, widgetId,
                mapOf(
                    R.id.widget_notification_app to 10f,
                    R.id.widget_notification_title to 13f,
                    R.id.widget_notification_text to 12f,
                    R.id.widget_notification_time to 10f
                )
            )
            row.icon?.let { icon ->
                runCatching { icon.loadDrawable(context) }.getOrNull()?.let { drawable ->
                    bitmapOf(drawable)?.let { views.setImageViewBitmap(R.id.widget_notification_icon, it) }
                }
            }
            views.setOnClickFillInIntent(
                R.id.widget_notification_root,
                Intent().putExtra(NotificationWidgetProvider.EXTRA_ROW_KEY, row.key)
            )
            return views
        }

        private fun bitmapOf(drawable: Drawable): Bitmap? {
            val size = (48 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
                Bitmap.createScaledBitmap(drawable.bitmap, size, size, true)
            } else {
                Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
                    val canvas = Canvas(it)
                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                    drawable.draw(canvas)
                }
            }
            return bitmap
        }
    }
}
