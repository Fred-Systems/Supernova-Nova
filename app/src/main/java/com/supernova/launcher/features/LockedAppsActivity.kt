package com.supernova.launcher.features

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.supernova.launcher.SupernovaApp
import com.supernova.launcher.data.Pref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The restricted area: before the admin code it shows the kashris message
// and a code field — nothing about what (or whether anything) is locked.
// With the code it opens as a drawer identical to the regular app drawer
// (same surface, search pill and icon grid), holding only the locked apps.
// Leaving closes it; coming back needs the code again.
class LockedAppsActivity : AppCompatActivity() {

    private var unlocked: Boolean = false

    private data class LockedRow(val key: String, val pkg: String, val cls: String, val label: String, val icon: Drawable?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_UNLOCKED, false)) unlocked = true
        render()
    }

    override fun onDestroy() {
        unlocked = false
        super.onDestroy()
    }

    private fun drawerSurface(): Int = runCatching {
        com.supernova.launcher.ui.theme.Styles.resolve(
            this, (application as SupernovaApp).graph.preferences.latest
                ?: com.supernova.launcher.data.LauncherPrefs()
        ).of(com.supernova.launcher.ui.theme.SurfaceId.DRAWER).surface
    }.getOrDefault(0xFF1A1C22.toInt())

    private fun render() {
        val root = NovaUi.root(this)
        root.setBackgroundColor(drawerSurface())
        if (!unlocked) {
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                NovaUi.cardBackground(this@LockedAppsActivity, this)
                setPadding(NovaUi.dp(this@LockedAppsActivity, 20), NovaUi.dp(this@LockedAppsActivity, 20),
                    NovaUi.dp(this@LockedAppsActivity, 20), NovaUi.dp(this@LockedAppsActivity, 20))
            }
            column.addView(NovaUi.title(this, "Locked apps"))
            column.addView(NovaUi.body(this,
                "These apps are hidden by the admin due to kashris reasons. " +
                "Please go to the admin with the filtered phone to open this restricted area.", 15f,
                NovaUi.primaryText(this)))
            val code = NovaUi.input(this, "Admin code")
            code.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            column.addView(code)
            column.addView(NovaUi.button(this, "Open restricted area") {
                if (FeatureStore.checkAdminCode(this, code.text?.toString().orEmpty())) {
                    unlocked = true
                    render()
                } else {
                    toast("That code is not right.")
                }
            })
            root.addView(column)
            setContentView(root)
            return
        }
        renderDrawer(root)
    }

    private fun renderDrawer(root: LinearLayout) {
        // Search pill, like the drawer's own.
        val pill = NovaUi.input(this, "Search locked apps")
        root.addView(pill)
        val graph = (application as SupernovaApp).graph
        val visibleBox = android.widget.CheckBox(this).apply {
            text = "Keep locked apps visible (tapping one asks for the code)"
            setTextColor(NovaUi.primaryText(this@LockedAppsActivity))
            setOnCheckedChangeListener { _, checked ->
                lifecycleScope.launch { graph.preferences.set(Pref.lockedAppsVisible, checked) }
            }
        }
        root.addView(visibleBox)
        lifecycleScope.launch(Dispatchers.IO) {
            val nowVisible = runCatching { graph.preferences.snapshot().lockedAppsVisible }.getOrDefault(false)
            withContext(Dispatchers.Main) { visibleBox.isChecked = nowVisible }
        }
        val grid = GridLayout(this).apply { columnCount = 4 }
        val scroll = ScrollView(this).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        setContentView(root)
        pill.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                loadGrid(grid, s?.toString().orEmpty())
            }
        })
        loadGrid(grid, "")
    }

    private fun loadGrid(grid: GridLayout, query: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val locked = FeatureStore.lockedApps(this@LockedAppsActivity)
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val q = query.trim().lowercase()
            val rows = pm.queryIntentActivities(intent, 0)
                .mapNotNull { resolve ->
                    val info = resolve.activityInfo
                    val key = "0/${info.packageName}/${info.name}"
                    if (key !in locked) null else LockedRow(
                        key = key, pkg = info.packageName, cls = info.name,
                        label = resolve.loadLabel(pm).toString(),
                        icon = runCatching { resolve.loadIcon(pm) }.getOrNull()
                    )
                }
                .filter { q.isEmpty() || it.label.lowercase().contains(q) }
                .distinctBy { it.key }
                .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.label })
            withContext(Dispatchers.Main) {
                grid.removeAllViews()
                if (rows.isEmpty()) {
                    grid.addView(NovaUi.body(this@LockedAppsActivity, "No locked apps match."))
                    return@withContext
                }
                val cellW = resources.displayMetrics.widthPixels / 4
                rows.forEach { row ->
                    val cell = LinearLayout(this@LockedAppsActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = android.view.Gravity.CENTER_HORIZONTAL
                        setPadding(NovaUi.dp(this@LockedAppsActivity, 4), NovaUi.dp(this@LockedAppsActivity, 8),
                            NovaUi.dp(this@LockedAppsActivity, 4), NovaUi.dp(this@LockedAppsActivity, 8))
                    }
                    val icon = ImageView(this@LockedAppsActivity).apply {
                        setImageDrawable(row.icon)
                        layoutParams = LinearLayout.LayoutParams(
                            NovaUi.dp(this@LockedAppsActivity, 54), NovaUi.dp(this@LockedAppsActivity, 54)
                        )
                    }
                    val label = NovaUi.body(
                        this@LockedAppsActivity, row.label, 12f,
                        NovaUi.primaryText(this@LockedAppsActivity)
                    ).apply {
                        maxLines = 1
                        gravity = android.view.Gravity.CENTER
                    }
                    cell.addView(icon); cell.addView(label)
                    cell.setOnClickListener { openLockedApp(row) }
                    cell.setOnLongClickListener {
                        showLockedAppMenu(row)
                        true
                    }
                    grid.addView(cell, GridLayout.LayoutParams().apply { width = cellW })
                }
            }
        }
    }

    private fun openLockedApp(row: LockedRow) {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(android.content.ComponentName(row.pkg, row.cls))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
            .onFailure { toast("Could not open ${row.label}.") }
    }

    private fun showLockedAppMenu(row: LockedRow) {
        MaterialAlertDialogBuilder(this)
            .setTitle(row.label)
            .setItems(arrayOf("Open app", "Unlock app")) { _, which ->
                if (which == 0) {
                    openLockedApp(row)
                } else {
                    FeatureStore.unlockApp(this, row.key)
                    refreshLauncher()
                    render()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshLauncher() {
        val preferences = (application as SupernovaApp).graph.preferences
        lifecycleScope.launch {
            preferences.set(Pref.hiddenApps, preferences.snapshot().hiddenApps)
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_UNLOCKED = "nova_locked_unlocked"
    }
}
