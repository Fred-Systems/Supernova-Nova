package com.supernova.launcher.features

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaApp
import com.supernova.launcher.data.Pref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// Usage statistics over 1, 7, 30, 90 days, a year, or all time: minutes per
// app, minutes per category, launches, and totals. Only with the user's
// permission (asked once here, and in Settings).
class UsageStatsActivity : AppCompatActivity() {

    private var rangeDays: Int = 1
    private lateinit var listColumn: LinearLayout
    private lateinit var header: android.widget.TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Usage statistics"))
        header = NovaUi.body(this, "Loading...")
        root.addView(header)
        val chips = NovaUi.row(this)
        val scrollChips = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chips)
        }
        listOf(1 to "1 day", 7 to "7 days", 30 to "30 days", 90 to "90 days", 365 to "1 year", 0 to "All time")
            .forEach { (days, label) ->
                chips.addView(NovaUi.smallButton(this, label) {
                    rangeDays = days; load()
                })
            }
        root.addView(scrollChips)
        listColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(listColumn)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        // No shortcut offer inside Safe Mode, like the tiles widget.
        if (!FeatureStore.safeLocked(this)) {
            root.addView(NovaUi.smallButton(this, "Put a shortcut on the home screen") { pinShortcut() })
        }
        setContentView(root)
        maybeAskOptIn()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    // A pinned shortcut that opens this screen, through the launcher's own
    // pin request (it is the home app).
    private fun pinShortcut() {
        val manager = getSystemService(android.content.pm.ShortcutManager::class.java)
        if (manager == null || !manager.isRequestPinShortcutSupported) {
            toast("This launcher cannot pin shortcuts.")
            return
        }
        runCatching {
            val shortcut = android.content.pm.ShortcutInfo.Builder(this, "usage_stats")
                .setShortLabel("Usage")
                .setLongLabel("Usage statistics")
                .setIcon(android.graphics.drawable.Icon.createWithResource(this, com.supernova.launcher.R.drawable.ic_feat_stats))
                .setIntent(Intent(this, UsageStatsActivity::class.java).setAction(Intent.ACTION_VIEW))
                .build()
            val callback = PendingIntent.getBroadcast(
                this, 0, Intent(this, UsageStatsActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.requestPinShortcut(shortcut, callback.intentSender)
        }.onFailure { toast("Could not ask for the shortcut: ${it.message ?: ""}") }
    }

    private fun hasAccess(): Boolean {
        val ops = getSystemService(AppOpsManager::class.java) ?: return false
        // Literal op name: the OPSTR_GET_USAGE_STATS constant is a hidden
        // API field, and referencing it directly crashes on modern Android.
        val op = "android:get_usage_stats"
        val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(op, android.os.Process.myUid(), packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(op, android.os.Process.myUid(), packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun maybeAskOptIn() {
        val graph = (application as SupernovaApp).graph
        lifecycleScope.launch(Dispatchers.IO) {
            val prefs = runCatching { graph.preferences.snapshot() }.getOrNull() ?: return@launch
            if (!prefs.usageStatsAsked) {
                withContext(Dispatchers.Main) {
                    runCatching { askOptIn(graph) }
                }
            }
        }
    }

    private fun askOptIn(graph: com.supernova.launcher.AppGraph) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this,
            "With your permission, Supernova can read Android's usage statistics: minutes per app, " +
                "minutes per category, launches and totals, over 1 day to all time. It stays on this phone " +
                "and powers the smart dock. You can say no and nothing is read."))
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Allow statistics") {
            lifecycleScope.launch {
                graph.preferences.set(Pref.usageStatsOptIn, true)
                graph.preferences.set(Pref.usageStatsAsked, true)
            }
            dlg?.dismiss()
            openAccessSettings()
        })
        column.addView(NovaUi.smallButton(this, "No thanks") {
            lifecycleScope.launch {
                graph.preferences.set(Pref.usageStatsOptIn, false)
                graph.preferences.set(Pref.usageStatsAsked, true)
            }
            dlg?.dismiss()
            load()
        })
        dlg = NovaUi.dialog(this, "Share app usage statistics?", column)
    }

    private fun openAccessSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            .onFailure { toast("Open Settings > Apps > Special access > Usage access.") }
    }

    private fun categoryName(category: Int): String = when (category) {
        ApplicationInfo.CATEGORY_VIDEO -> "Video"
        ApplicationInfo.CATEGORY_AUDIO -> "Music and audio"
        ApplicationInfo.CATEGORY_SOCIAL -> "Social"
        ApplicationInfo.CATEGORY_NEWS -> "News"
        ApplicationInfo.CATEGORY_IMAGE -> "Images"
        ApplicationInfo.CATEGORY_GAME -> "Games"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity"
        else -> "Other"
    }

    private fun load() {
        if (!::listColumn.isInitialized) return
        if (!hasAccess()) {
            header.text = "Usage access is off. Android keeps the numbers; allow Supernova in Usage access to see them."
            listColumn.removeAllViews()
            listColumn.addView(NovaUi.button(this, "Allow usage access") { openAccessSettings() })
            return
        }
        header.text = "Reading..."
        lifecycleScope.launch(Dispatchers.Default) {
          runCatching { loadBody() }.onFailure { error ->
            withContext(Dispatchers.Main) {
                header.text = "Could not read usage statistics: ${error.message ?: "unknown error"}"
            }
          }
        }
    }

    private data class UsageRow(
        val label: String,
        val pkg: String,
        val ms: Long,
        val count: Int,
        val category: String
    )

    private suspend fun loadBody() {
        val now = System.currentTimeMillis()
        val begin = if (rangeDays == 0) now - 366L * 24 * 3600 * 1000 * 10 else now - rangeDays * 86_400_000L
        val manager = getSystemService(UsageStatsManager::class.java)
        val stats = runCatching {
            manager?.queryUsageStats(UsageStatsManager.INTERVAL_BEST, begin, now)
        }.getOrNull().orEmpty()
        val perPackage = HashMap<String, Long>()
        stats.forEach { s ->
            if (s.totalTimeInForeground > 0) {
                perPackage[s.packageName] = (perPackage[s.packageName] ?: 0L) + s.totalTimeInForeground
            }
        }
        // Inside Safe Mode only statistics of apps allowed there show:
        // every number below (launches, unlocks, rows, categories,
        // totals) follows the same filter.
        val allowedPkgs = if (FeatureStore.safeLocked(this@UsageStatsActivity)) {
            FeatureStore.safeAllowedPackages(this@UsageStatsActivity)
        } else null
        // Launch counts from events (resumed activities).
        val launches = HashMap<String, Int>()
        val events = runCatching { manager?.queryEvents(begin, now) }.getOrNull()
        val event = UsageEvents.Event()
        var unlocks = 0
        while (events != null && events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    val pkg = event.packageName
                    if (pkg != null && (allowedPkgs == null || pkg in allowedPkgs)) {
                        launches[pkg] = (launches[pkg] ?: 0) + 1
                    }
                }
                UsageEvents.Event.KEYGUARD_HIDDEN -> if (allowedPkgs == null) unlocks++
            }
        }
        val pm = packageManager
        val rows = perPackage.entries
            .filter { allowedPkgs == null || it.key in allowedPkgs }
            .map { (pkg, ms) ->
            val label = runCatching {
                val info = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(info).toString()
            }.getOrDefault(pkg)
            val category = runCatching {
                categoryName(pm.getApplicationInfo(pkg, 0).category)
            }.getOrDefault("Other")
            UsageRow(label, pkg, ms, launches[pkg] ?: 0, category)
        }.sortedByDescending { it.ms }
        val totalMs = rows.sumOf { it.ms }
        val totalLaunches = rows.sumOf { it.count }
        val byCategory = rows.groupBy({ it.category }, { it.ms })
            .mapValues { (_, values) -> values.sum() }
            .entries.sortedByDescending { it.value }
        val topCategory = byCategory.firstOrNull()?.key ?: "Other"

        withContext(Dispatchers.Main) {
            header.text = buildString {
                append("Range: ").append(if (rangeDays == 0) "All time" else "$rangeDays day(s)").append("\n")
                append("Total screen time: ").append(formatMinutes(totalMs)).append("\n")
                append("Most used: ").append(rows.firstOrNull()?.label ?: "nothing yet")
                append(" · ").append(topCategory).append("\n")
                append("Launches: ").append(totalLaunches).append("   Unlocks: ").append(unlocks)
            }
            listColumn.removeAllViews()
            if (rows.isEmpty()) {
                listColumn.addView(NovaUi.body(this@UsageStatsActivity, "No usage recorded in this range yet."))
                return@withContext
            }
            listColumn.addView(NovaUi.title(this@UsageStatsActivity, "By app", 16f))
            rows.take(40).forEach { row -> listColumn.addView(appRow(row, totalMs)) }
            listColumn.addView(NovaUi.title(this@UsageStatsActivity, "By category", 16f))
            byCategory.forEach { (category, ms) -> listColumn.addView(categoryRow(category, ms, totalMs)) }
        }
    }

    private fun accentColor(): Int = runCatching {
        val prefs = (application as SupernovaApp).graph.preferences.latest
        com.supernova.launcher.ui.theme.ThemeEngine.accentColor(
            this, prefs?.accentColor ?: com.supernova.launcher.ui.theme.AccentColor.BLUE
        )
    }.getOrDefault(getColor(com.supernova.launcher.R.color.accent))

    // A share bar: the filled part in the accent, the rest faint.
    private fun shareBar(share: Long, color: Int): LinearLayout = NovaUi.row(this).apply {
        val height = NovaUi.dp(this@UsageStatsActivity, 6)
        addView(android.view.View(this@UsageStatsActivity).apply { setBackgroundColor(color) },
            LinearLayout.LayoutParams(0, height, share.coerceAtLeast(1).toFloat()))
        if (share < 100) {
            addView(android.view.View(this@UsageStatsActivity),
                LinearLayout.LayoutParams(0, height, (100 - share).toFloat()))
        }
    }

    private fun appRow(row: UsageRow, totalMs: Long): LinearLayout {
        val share = if (totalMs > 0) row.ms * 100 / totalMs else 0L
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, NovaUi.dp(this@UsageStatsActivity, 6), 0, NovaUi.dp(this@UsageStatsActivity, 6))
        }
        val line = NovaUi.row(this)
        line.addView(NovaUi.body(this, row.label, 15f, NovaUi.primaryText(this)),
            LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(NovaUi.body(this, "${formatMinutes(row.ms)} · $share%", 13f))
        column.addView(line)
        column.addView(shareBar(share, accentColor()))
        column.addView(NovaUi.body(this, "${row.count} launches · ${row.category}", 11f))
        return column
    }

    private fun categoryRow(category: String, ms: Long, totalMs: Long): LinearLayout {
        val share = if (totalMs > 0) ms * 100 / totalMs else 0L
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, NovaUi.dp(this@UsageStatsActivity, 6), 0, NovaUi.dp(this@UsageStatsActivity, 6))
        }
        val line = NovaUi.row(this)
        line.addView(NovaUi.body(this, category, 14f, NovaUi.primaryText(this)),
            LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(NovaUi.body(this, "${formatMinutes(ms)} · $share%", 12f))
        column.addView(line)
        column.addView(shareBar(share, accentColor()))
        return column
    }

    private fun formatMinutes(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes >= 60) String.format(Locale.getDefault(), "%dh %02dm", minutes / 60, minutes % 60)
        else "$minutes min"
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
