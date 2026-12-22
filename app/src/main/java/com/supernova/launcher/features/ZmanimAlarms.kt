package com.supernova.launcher.features

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import java.util.Calendar

// Zmanim alarms: "20 minutes before Sunset, every day" and friends. Each
// firing recomputes that day's zman from the current location, so daily
// and weekday alarms always track the real time.
object ZmanimAlarms {

    const val MODE_ONCE = "ONCE"
    const val MODE_DAILY = "DAILY"
    const val MODE_WEEKDAYS = "WEEKDAYS"

    fun location(context: Context): GeoWeather.LatLon? =
        GeoWeather.lastLocation(context) ?: FeatureStore.cachedLocation(context)

    // The next trigger epoch for an alarm at/after nowMs, or null when a
    // one-time alarm's moment has passed.
    fun nextTrigger(context: Context, alarm: FeatureStore.ZmanAlarm, nowMs: Long = System.currentTimeMillis()): Long? {
        val loc = location(context) ?: return null
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        repeat(400) { step ->
            val day = Calendar.getInstance().apply {
                timeInMillis = nowMs
                add(Calendar.DAY_OF_YEAR, step)
            }
            val dow = day.get(Calendar.DAY_OF_WEEK)
            val dayOk = when (alarm.mode) {
                MODE_ONCE -> epochDay(day) == alarm.onceEpochDay
                MODE_DAILY -> true
                MODE_WEEKDAYS -> dow in alarm.days
                else -> false
            }
            if (dayOk) {
                val zman = GeoWeather.zmanim(loc.lat, loc.lon, day.time).timeOf(alarm.zmanKey) ?: return null
                val fire = zman.time + alarm.offsetMinutes * 60_000L
                if (fire > nowMs) return fire
                if (alarm.mode == MODE_ONCE) return null
            }
            cal.add(Calendar.DAY_OF_YEAR, 0)
        }
        return null
    }

    private fun epochDay(cal: Calendar): Long =
        cal.timeInMillis / 86_400_000L

    fun todayEpochDay(): Long = System.currentTimeMillis() / 86_400_000L

    fun schedule(context: Context, alarm: FeatureStore.ZmanAlarm) {
        val fire = nextTrigger(context, alarm) ?: return
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = pendingIntent(context, alarm)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fire, pi)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fire, pi)
            }
        }.onFailure {
            runCatching { alarmManager.set(AlarmManager.RTC_WAKEUP, fire, pi) }
        }
    }

    fun cancel(context: Context, alarm: FeatureStore.ZmanAlarm) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarmManager.cancel(pendingIntent(context, alarm)) }
    }

    private fun pendingIntent(context: Context, alarm: FeatureStore.ZmanAlarm): PendingIntent {
        val intent = Intent(context, ZmanAlarmReceiver::class.java)
            .putExtra(ZmanAlarmReceiver.EXTRA_ID, alarm.id)
        return PendingIntent.getBroadcast(
            context, ("zman_" + alarm.id).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun describe(context: Context, alarm: FeatureStore.ZmanAlarm): String {
        val loc = location(context)
        val timeText = loc?.let {
            GeoWeather.zmanim(it.lat, it.lon).timeOf(alarm.zmanKey)
        }?.let { GeoWeather.formatTime(it) } ?: ""
        val label = GeoWeather.Zmanim::class.java.let {
            // Label from a fresh computation when we have a location.
            loc?.let { l -> GeoWeather.zmanim(l.lat, l.lon).labelOf(alarm.zmanKey) } ?: alarm.zmanKey
        }
        val offsetText = when {
            alarm.offsetMinutes == 0 -> "at $label"
            alarm.offsetMinutes < 0 -> "${-alarm.offsetMinutes} min before $label"
            else -> "${alarm.offsetMinutes} min after $label"
        }
        val repeat = when (alarm.mode) {
            MODE_DAILY -> "daily"
            MODE_WEEKDAYS -> alarm.days.sorted().joinToString(",") {
                listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").getOrNull(it - 1) ?: ""
            }
            else -> "once"
        }
        return "$offsetText${if (timeText.isNotBlank()) " (today $timeText)" else ""} · $repeat"
    }
}

// Fires a zman alarm: notifies, then reschedules (daily/weekday) or drops
// (one-time) the alarm.
class ZmanAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val app = context.applicationContext
        val alarm = FeatureStore.zmanAlarms(app).firstOrNull { it.id == id } ?: return
        val loc = ZmanimAlarms.location(app)
        val zman = loc?.let { GeoWeather.zmanim(it.lat, it.lon) }
        val label = zman?.labelOf(alarm.zmanKey) ?: alarm.zmanKey
        val offsetText = when {
            alarm.offsetMinutes == 0 -> label
            alarm.offsetMinutes < 0 -> "${label} in ${-alarm.offsetMinutes} minutes"
            else -> "$label +${alarm.offsetMinutes} minutes"
        }
        FeatureStore.notifyAi(app, "Zman coming up", offsetText, id.hashCode())
        if (alarm.mode == ZmanimAlarms.MODE_ONCE) {
            FeatureStore.removeZmanAlarm(app, id)
        } else {
            ZmanimAlarms.schedule(app, alarm)
        }
    }

    companion object { const val EXTRA_ID = "zman_alarm_id" }
}

// Tap target for a widget zman row: opens the alarm setup for that zman.
class ZmanTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        val open = Intent(context, AlarmSetupActivity::class.java)
            .putExtra(AlarmSetupActivity.EXTRA_ZMAN_KEY, key)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(open) }
    }

    companion object { const val EXTRA_KEY = "zman_key" }
}

// Widget tap with no location yet: asks for it, then refreshes widgets.
// A plain Activity, not AppCompat: the manifest theme is the framework's
// translucent one, and AppCompatActivity under it crashes on create
// ("You need to use a Theme.AppCompat theme") — the weather widget's
// location tap died exactly there.
class LocationTrampolineActivity : android.app.Activity() {
    private var listener: android.location.LocationListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            if (!GeoWeather.hasLocationPermission(this)) {
                requestPermissions(
                    arrayOf(
                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION
                    ),
                    77
                )
            } else {
                requestFixOrFinish()
            }
        }.onFailure {
            com.supernova.launcher.Diagnostics.caught("ask for location from a widget", it)
            finishWithRefresh()
        }
    }

    // A permission is not a place: with none known yet, ask the phone for
    // one fix (20 seconds at most), keep it, then refresh the widgets.
    private fun requestFixOrFinish() {
        if (GeoWeather.lastLocation(this) != null) {
            finishWithRefresh()
            return
        }
        val manager = getSystemService(android.location.LocationManager::class.java)
        val provider = when {
            manager == null -> null
            manager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) ->
                android.location.LocationManager.GPS_PROVIDER
            manager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) ->
                android.location.LocationManager.NETWORK_PROVIDER
            else -> null
        }
        if (manager == null || provider == null) {
            finishWithRefresh()
            return
        }
        val message = android.widget.TextView(this).apply {
            text = "Finding your location..."
            gravity = android.view.Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            textSize = 16f
            setBackgroundColor(0xCC000000.toInt())
        }
        setContentView(message)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finishOnce() {
            if (!done.compareAndSet(false, true)) return
            listener?.let { runCatching { manager.removeUpdates(it) } }
            listener = null
            finishWithRefresh()
        }
        listener = object : android.location.LocationListener {
            override fun onLocationChanged(location: android.location.Location) {
                FeatureStore.saveLastLocation(this@LocationTrampolineActivity, location.latitude, location.longitude)
                finishOnce()
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        runCatching {
            // The classic overload (no Looper arg, API 31+ only): this is
            // called on the main thread, so its looper is the right one on
            // every API level this app runs on.
            manager.requestLocationUpdates(provider, 0L, 0f, listener!!)
        }.onFailure { finishWithRefresh(); return }
        android.os.Handler(mainLooper).postDelayed({ finishOnce() }, 20_000)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Granted: go fetch an actual fix (the widget would otherwise
        // refresh to the same "allow location" text). Denied: just finish.
        runCatching {
            if (GeoWeather.hasLocationPermission(this)) requestFixOrFinish()
            else finishWithRefresh()
        }.onFailure {
            com.supernova.launcher.Diagnostics.caught("finish the location ask", it)
            runCatching { finish() }
        }
    }

    private fun finishWithRefresh() {
        val loc = runCatching { GeoWeather.lastLocation(this) }.getOrNull()
        if (loc != null) FeatureStore.saveLastLocation(this, loc.lat, loc.lon)
        val manager = android.appwidget.AppWidgetManager.getInstance(this)
        listOf(
            NovaHomeWidgetProvider::class.java,
            ZmanimWidgetProvider::class.java,
            WeatherWidgetProvider::class.java
        ).forEach { provider ->
            val intent = Intent(this, provider)
                .setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(
                    android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_IDS,
                    manager.getAppWidgetIds(ComponentName(this, provider))
                )
            sendBroadcast(intent)
        }
        finish()
    }
}
