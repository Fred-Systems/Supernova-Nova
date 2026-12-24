package com.supernova.launcher.features

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

// The apps area widget's setup: tick the apps that live in this widget's
// area. Runs on adding, and again from the widget's own settings.
class AppsAreaConfigActivity : AppCompatActivity() {

    private var widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private val chosen = mutableListOf<CarouselApp>()
    private lateinit var listColumn: LinearLayout
    private lateinit var filter: EditText
    private var allApps: List<CarouselApp> = emptyList()
    private val built = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID
        )
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        chosen += FeatureStore.appsAreaApps(this, widgetId)

        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Apps area"))
        root.addView(NovaUi.body(this,
            "Tick the apps that live in this area. They resize to fit the widget at any size, and " +
                "draw with your home-screen icon look (shape, icon pack and each app's own Edit). " +
                "On the widget itself, hold an app and move it to rearrange them."))
        filter = EditText(this).apply {
            hint = "Search apps..."
            setSingleLine(true)
            setTextColor(NovaUi.primaryText(this@AppsAreaConfigActivity))
        }
        root.addView(filter)
        listColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(listColumn)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        root.addView(NovaUi.button(this, "Save apps") { save() })
        setContentView(root)
        filter.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = fill(s?.toString().orEmpty())
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        load()
    }

    private data class Row(val app: CarouselApp, val icon: Drawable?)

    private fun load() {
        lifecycleScope.launch(Dispatchers.IO) {
            val pm = packageManager
            val hidden = runCatching {
                (application as SupernovaApp).graph.preferences.snapshot().hiddenApps
            }.getOrDefault(emptySet())
            val locked = FeatureStore.lockedApps(this@AppsAreaConfigActivity)
            // Inside Safe Mode only apps allowed there are offered.
            val safeAllowed = if (FeatureStore.safeLocked(this@AppsAreaConfigActivity)) {
                FeatureStore.safeAllowedApps(this@AppsAreaConfigActivity)
            } else null
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val rows = pm.queryIntentActivities(intent, 0)
                .mapNotNull { resolve ->
                    val info = resolve.activityInfo
                    val key = "0/${info.packageName}/${info.name}"
                    if (key in hidden || key in locked) return@mapNotNull null
                    if (safeAllowed != null && key !in safeAllowed &&
                        info.packageName != packageName
                    ) return@mapNotNull null
                    Row(
                        CarouselApp(
                            info.packageName, info.name,
                            resolve.loadLabel(pm).toString()
                        ),
                        runCatching { resolve.loadIcon(pm) }.getOrNull()
                    )
                }
                .distinctBy { "${it.app.packageName}/${it.app.className}" }
                .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.app.label })
            withContext(Dispatchers.Main) {
                allApps = rows.map { it.app }
                if (built.compareAndSet(false, true)) {
                    listColumn.removeAllViews()
                    rows.forEach { row -> listColumn.addView(rowView(row)) }
                }
            }
        }
    }

    private fun fill(query: String) {
        if (!built.get()) return
        val q = query.trim().lowercase()
        val shown = allApps.filter {
            q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.contains(q)
        }
        listColumn.removeAllViews()
        if (shown.isEmpty()) {
            listColumn.addView(NovaUi.body(this, "No apps match."))
            return
        }
        val pm = packageManager
        shown.forEach { app ->
            val icon = runCatching {
                pm.getActivityIcon(android.content.ComponentName(app.packageName, app.className))
            }.getOrNull()
            listColumn.addView(rowView(Row(app, icon)))
        }
    }

    private fun rowView(row: Row): LinearLayout {
        val line = NovaUi.row(this)
        line.addView(ImageView(this).apply {
            setImageDrawable(row.icon)
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(this@AppsAreaConfigActivity, 36), NovaUi.dp(this@AppsAreaConfigActivity, 36)
            )
        })
        val box = CheckBox(this).apply {
            text = row.app.label
            isChecked = chosen.any {
                it.packageName == row.app.packageName && it.className == row.app.className
            }
            setTextColor(NovaUi.primaryText(this@AppsAreaConfigActivity))
            setOnCheckedChangeListener { _, checked ->
                val same = { a: CarouselApp ->
                    a.packageName == row.app.packageName && a.className == row.app.className
                }
                if (checked) {
                    if (chosen.none(same)) chosen += row.app
                } else {
                    chosen.removeAll(same)
                }
                FeatureStore.setAppsAreaApps(this@AppsAreaConfigActivity, widgetId, chosen)
            }
        }
        line.addView(box, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = NovaUi.dp(this@AppsAreaConfigActivity, 10)
        })
        return line
    }

    private fun save() {
        FeatureStore.setAppsAreaApps(this, widgetId, chosen)
        val manager = AppWidgetManager.getInstance(this)
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            AppsAreaWidgetProvider().onUpdate(this, manager, intArrayOf(widgetId))
        }
        setResult(
            RESULT_OK,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        )
        Toast.makeText(this, "Apps area saved. ${chosen.size} app(s).", Toast.LENGTH_SHORT).show()
        finish()
    }

    // Back is a save too: the ticks were already saved as they were made, and
    // backing out used to cancel the add (the launcher said "couldn't add the
    // widget" and threw it away) even though the picks stayed.
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        save()
    }
}
