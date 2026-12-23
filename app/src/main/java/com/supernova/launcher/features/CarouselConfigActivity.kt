package com.supernova.launcher.features

import android.appwidget.AppWidgetManager
import android.content.ComponentName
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

// The Carousel widget's setup: any visible (never locked) apps, with search.
// Runs when the widget is added, and again from Edit apps any time.
class CarouselConfigActivity : AppCompatActivity() {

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
        chosen += FeatureStore.carouselApps(this)

        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "App carousel"))
        root.addView(NovaUi.body(this,
            "Pick the apps that flip past in the widget. Locked and hidden apps are never offered."))
        val autoBox = CheckBox(this).apply {
            text = "Auto-switch apps every few seconds"
            isChecked = FeatureStore.carouselAutoSwitch(this@CarouselConfigActivity)
            setTextColor(NovaUi.primaryText(this@CarouselConfigActivity))
            setOnCheckedChangeListener { _, checked ->
                FeatureStore.setCarouselAutoSwitch(this@CarouselConfigActivity, checked)
                val manager = AppWidgetManager.getInstance(this@CarouselConfigActivity)
                val ids = manager.getAppWidgetIds(
                    ComponentName(this@CarouselConfigActivity, CarouselWidgetProvider::class.java)
                )
                if (checked) {
                    CarouselWidgetProvider.startFlipLoop(this@CarouselConfigActivity)
                    CarouselWidgetProvider.scheduleFlip(this@CarouselConfigActivity)
                } else {
                    CarouselWidgetProvider.stopFlipLoop()
                    CarouselWidgetProvider.cancelFlip(this@CarouselConfigActivity)
                }
                if (ids.isNotEmpty()) CarouselWidgetProvider().onUpdate(
                    this@CarouselConfigActivity, manager, ids
                )
            }
        }
        root.addView(autoBox)
        root.addView(NovaUi.body(this,
            "Off by default: swipe the carousel (a fast swipe flies through several apps) " +
                "or tap the peeking app on either side to switch. On, it changes by itself, sliding smoothly."))
        // How many apps peek on each side of the centre app.
        root.addView(NovaUi.body(this, "Apps peeking on each side", 13f,
            NovaUi.primaryText(this)))
        val peekRow = NovaUi.row(this)
        (0..5).forEach { count ->
            val current = FeatureStore.carouselPeekCount(this@CarouselConfigActivity)
            peekRow.addView(NovaUi.smallButton(
                this, if (count == current) "[$count]" else count.toString()
            ) {
                FeatureStore.setCarouselPeekCount(this@CarouselConfigActivity, count)
                val manager = AppWidgetManager.getInstance(this@CarouselConfigActivity)
                val ids = manager.getAppWidgetIds(
                    ComponentName(this@CarouselConfigActivity, CarouselWidgetProvider::class.java)
                )
                if (ids.isNotEmpty()) CarouselWidgetProvider().onUpdate(
                    this@CarouselConfigActivity, manager, ids
                )
                recreate()
            })
        }
        root.addView(peekRow)
        filter = EditText(this).apply {
            hint = "Search apps..."
            setSingleLine(true)
            setTextColor(NovaUi.primaryText(this@CarouselConfigActivity))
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
            val locked = FeatureStore.lockedApps(this@CarouselConfigActivity)
            // Inside Safe Mode only apps allowed there are offered.
            val safeAllowed = if (FeatureStore.safeLocked(this@CarouselConfigActivity)) {
                FeatureStore.safeAllowedApps(this@CarouselConfigActivity)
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
                if (built.compareAndSet(false, true)) fillAll(rows)
            }
        }
    }

    private fun fillAll(rows: List<Row>) {
        listColumn.removeAllViews()
        rows.forEach { row -> listColumn.addView(rowView(row)) }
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
        // Icons are read again for the filtered rows; the full list keeps its.
        shown.forEach { app ->
            val icon = runCatching {
                packageManager.getActivityIcon(android.content.ComponentName(app.packageName, app.className))
            }.getOrNull()
            listColumn.addView(rowView(Row(app, icon)))
        }
    }

    private fun rowView(row: Row): LinearLayout {
        val line = NovaUi.row(this)
        line.addView(ImageView(this).apply {
            setImageDrawable(row.icon)
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(this@CarouselConfigActivity, 36), NovaUi.dp(this@CarouselConfigActivity, 36)
            )
        })
        val box = CheckBox(this).apply {
            text = row.app.label
            isChecked = chosen.any {
                it.packageName == row.app.packageName && it.className == row.app.className
            }
            setTextColor(NovaUi.primaryText(this@CarouselConfigActivity))
            setOnCheckedChangeListener { _, checked ->
                val same = { a: CarouselApp -> a.packageName == row.app.packageName && a.className == row.app.className }
                if (checked) {
                    if (chosen.none(same)) chosen += row.app
                } else {
                    chosen.removeAll(same)
                }
                // Saved at once, so leaving without Save keeps the picks.
                FeatureStore.setCarouselApps(this@CarouselConfigActivity, chosen)
            }
        }
        line.addView(box, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = NovaUi.dp(this@CarouselConfigActivity, 10)
        })
        return line
    }

    private fun save() {
        if (chosen.isEmpty()) {
            Toast.makeText(this, "Pick at least one app.", Toast.LENGTH_SHORT).show()
            return
        }
        FeatureStore.setCarouselApps(this, chosen)
        FeatureStore.setCarouselIndex(this, 0)
        val manager = AppWidgetManager.getInstance(this)
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            CarouselWidgetProvider().onUpdate(this, manager, intArrayOf(widgetId))
        }
        setResult(
            RESULT_OK,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        )
        Toast.makeText(this, "Carousel saved. ${chosen.size} app(s).", Toast.LENGTH_SHORT).show()
        finish()
    }
}
