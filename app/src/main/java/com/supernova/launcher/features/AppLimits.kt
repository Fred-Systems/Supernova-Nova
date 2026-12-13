package com.supernova.launcher.features

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import java.util.Calendar

// App-limit rules: focus schedules (e.g. Mon–Thu 09:00–17:00), daily or
// weekly minute allowances, and bedtime windows. Enforced at launch time
// in the launcher and by the accessibility service while an app is open.
// A blocked app shows "this app has limits"; a notification is sent only
// when that limit's own notify toggle is on.
object AppLimits {

    const val TYPE_SCHEDULE = "SCHEDULE"
    const val TYPE_DAILY = "DAILY"
    const val TYPE_WEEKLY = "WEEKLY"
    const val TYPE_BEDTIME = "BEDTIME"

    fun typeLabel(type: String): String = when (type) {
        TYPE_SCHEDULE -> "Focus schedule"
        TYPE_DAILY -> "Daily limit"
        TYPE_WEEKLY -> "Weekly limit"
        TYPE_BEDTIME -> "Bedtime"
        else -> type
    }

    fun describe(limit: FeatureStore.AppLimit): String {
        fun time(min: Int) = "%02d:%02d".format(min / 60, min % 60)
        val days = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        return when (limit.type) {
            TYPE_SCHEDULE -> limit.days.sorted().joinToString(", ") { days.getOrNull(it - 1) ?: "" } +
                " ${time(limit.startMinuteOfDay)}–${time(limit.endMinuteOfDay)}"
            TYPE_DAILY -> "Up to ${limit.minutes} min per day"
            TYPE_WEEKLY -> "Up to ${limit.minutes} min per week"
            TYPE_BEDTIME -> "Off ${time(limit.startMinuteOfDay)}–${time(limit.endMinuteOfDay)}"
            else -> limit.type
        }
    }

    // The limit blocking this app right now, or null. usageMinutesToday /
    // usageMinutesWeek supply foreground minutes when usage access is
    // granted; without them the minute-based limits cannot block.
    fun blockingLimit(
        limits: List<FeatureStore.AppLimit>,
        appKey: String,
        packageName: String,
        now: Calendar = Calendar.getInstance(),
        usageMinutesToday: Int? = null,
        usageMinutesWeek: Int? = null
    ): FeatureStore.AppLimit? = limits.firstOrNull { limit ->
        val mine = limit.appKey == appKey || limit.packageName == packageName
        if (!mine) return@firstOrNull false
        val minuteOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        when (limit.type) {
            TYPE_SCHEDULE -> now.get(Calendar.DAY_OF_WEEK) in limit.days &&
                inWindow(minuteOfDay, limit.startMinuteOfDay, limit.endMinuteOfDay)
            TYPE_BEDTIME -> inWindow(minuteOfDay, limit.startMinuteOfDay, limit.endMinuteOfDay)
            TYPE_DAILY -> usageMinutesToday != null && usageMinutesToday >= limit.minutes
            TYPE_WEEKLY -> usageMinutesWeek != null && usageMinutesWeek >= limit.minutes
            else -> false
        }
    }

    fun inWindow(minuteOfDay: Int, start: Int, end: Int): Boolean =
        if (end <= start) minuteOfDay >= start || minuteOfDay < end
        else minuteOfDay in start until end

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        // Literal op name: the constant field is a hidden API (see UsageStatsActivity).
        val op = "android:get_usage_stats"
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(op, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(op, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    // Foreground minutes for a package since the given epoch, via usage
    // stats. Null without usage access.
    fun foregroundMinutes(context: Context, packageName: String, sinceMs: Long): Int? {
        if (!hasUsageAccess(context)) return null
        val manager = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val stats = runCatching {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_BEST, sinceMs, now)
        }.getOrNull() ?: return null
        var total = 0L
        stats.forEach { s -> if (s.packageName == packageName) total += s.totalTimeInForeground }
        return (total / 60_000L).toInt()
    }

    fun minutesToday(context: Context, packageName: String): Int? {
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return foregroundMinutes(context, packageName, start)
    }

    fun minutesThisWeek(context: Context, packageName: String): Int? {
        val start = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return foregroundMinutes(context, packageName, start)
    }

    // Convenience for the launch guard and the accessibility service.
    fun blockingNow(context: Context, appKey: String, packageName: String): FeatureStore.AppLimit? {
        val limits = FeatureStore.appLimits(context)
        if (limits.none { it.appKey == appKey || it.packageName == packageName }) return null
        val needsUsage = limits.any {
            (it.appKey == appKey || it.packageName == packageName) &&
                (it.type == TYPE_DAILY || it.type == TYPE_WEEKLY)
        }
        return blockingLimit(
            limits, appKey, packageName,
            usageMinutesToday = if (needsUsage) minutesToday(context, packageName) else null,
            usageMinutesWeek = if (needsUsage) minutesThisWeek(context, packageName) else null
        )
    }
}
