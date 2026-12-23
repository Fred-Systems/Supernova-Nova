package com.supernova.launcher.features

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

// The Quick tiles widget's setup: which tiles it shows, and in what order.
// Runs when the widget is added, and again from Edit tiles (or the widget's
// own settings) at any time.
class QuickTilesConfigActivity : AppCompatActivity() {

    private var widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private val chosen = mutableListOf<String>()
    private lateinit var chosenColumn: LinearLayout
    private lateinit var availableColumn: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID
        )
        // Backing out removes a widget being added, and changes nothing for
        // one that is already there.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        chosen += QuickTiles.selected(this).map { it.id }

        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Quick tiles"))
        root.addView(NovaUi.body(this,
            "Pick the switches the widget shows, and put them in order. You can change them any time with Edit tiles on the widget or from its settings."))
        val scroll = android.widget.ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(column)
        root.addView(scroll, LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        column.addView(NovaUi.title(this, "Shown, in this order", 16f))
        chosenColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(chosenColumn)
        column.addView(NovaUi.title(this, "More tiles", 16f))
        availableColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(availableColumn)
        root.addView(NovaUi.button(this, "Save tiles") { save() })
        refresh()
        setContentView(root)
    }

    private fun refresh() {
        chosenColumn.removeAllViews()
        if (chosen.isEmpty()) {
            chosenColumn.addView(NovaUi.body(this, "None picked yet. Add some below."))
        }
        chosen.forEachIndexed { index, id ->
            val tile = QuickTiles.byId(id) ?: return@forEachIndexed
            val row = NovaUi.row(this)
            row.addView(NovaUi.body(this, tile.label, 15f, NovaUi.primaryText(this)),
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(NovaUi.smallButton(this, "Up") {
                if (index > 0) {
                    chosen[index] = chosen[index - 1]
                    chosen[index - 1] = id
                    refresh()
                }
            })
            row.addView(NovaUi.smallButton(this, "Down") {
                if (index < chosen.size - 1) {
                    chosen[index] = chosen[index + 1]
                    chosen[index + 1] = id
                    refresh()
                }
            })
            row.addView(NovaUi.smallButton(this, "Remove") {
                chosen.remove(id)
                refresh()
            })
            chosenColumn.addView(row)
        }

        availableColumn.removeAllViews()
        val spare = QuickTiles.available(this).filter { it.id !in chosen }
        if (spare.isEmpty()) availableColumn.addView(NovaUi.body(this, "Every tile is on the widget."))
        spare.forEach { tile ->
            val row = NovaUi.row(this)
            row.addView(NovaUi.body(this, tile.label, 15f, NovaUi.primaryText(this)),
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(NovaUi.smallButton(this, "Add") {
                chosen += tile.id
                refresh()
            })
            availableColumn.addView(row)
        }
    }

    private fun save() {
        if (chosen.isEmpty()) {
            Toast.makeText(this, "Pick at least one tile.", Toast.LENGTH_SHORT).show()
            return
        }
        FeatureStore.setQuickTiles(this, chosen)
        val manager = AppWidgetManager.getInstance(this)
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            QuickTilesWidgetProvider.update(this, manager, widgetId)
        }
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        setResult(RESULT_OK, result)
        Toast.makeText(this, "Tiles saved.", Toast.LENGTH_SHORT).show()
        finish()
    }
}
