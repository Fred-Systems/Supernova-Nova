package com.supernova.launcher.features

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

// The admin-locked area. Before the code it reveals nothing — no count, no
// hint whether anything is locked. With the code it opens as a drawer of
// the locked apps (icons and names, like the regular drawer); leaving the
// screen closes it, and coming back needs the code again.
class LockedAppsActivity : AppCompatActivity() {

    private var unlocked: Boolean = false

    private data class LockedRow(val key: String, val pkg: String, val cls: String, val label: String, val icon: Drawable?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onDestroy() {
        // Leaving the drawer closes the area for good.
        unlocked = false
        super.onDestroy()
    }

    private fun render() {
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Locked apps"))
        root.addView(NovaUi.body(this,
            "These apps are hidden by the admin due to kashris reasons. " +
            "Please go to the admin with the filtered phone to open this restricted area.", 15f))
        if (!unlocked) {
            val code = NovaUi.input(this, "Admin code")
            code.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            root.addView(code)
            root.addView(NovaUi.button(this, "Open restricted area") {
                if (FeatureStore.checkAdminCode(this, code.text.toString())) {
                    unlocked = true
                    render()
                } else {
                    toast("That code is not right.")
                }
            })
            setContentView(root)
            return
        }
        // Unlocked: the visible-mode toggle, then the drawer of locked apps.
        val graph = (application as SupernovaApp).graph
        val visibleBox = android.widget.CheckBox(this).apply {
            text = "Keep locked apps visible (tapping one asks for the code)"
            setTextColor(NovaUi.primaryText(this@LockedAppsActivity))
            isChecked = false
            setOnCheckedChangeListener { _, checked ->
                lifecycleScope.launch { graph.preferences.set(Pref.lockedAppsVisible, checked) }
            }
        }
        root.addView(visibleBox)
        lifecycleScope.launch(Dispatchers.IO) {
            val nowVisible = runCatching { graph.preferences.snapshot().lockedAppsVisible }.getOrDefault(false)
            withContext(Dispatchers.Main) { visibleBox.isChecked = nowVisible }
        }
        root.addView(NovaUi.body(this, "Locked apps"))
        val grid = GridLayout(this).apply { columnCount = 4 }
        val scroll = ScrollView(this).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        setContentView(root)
        loadGrid(grid)
    }

    private fun loadGrid(grid: GridLayout) {
        lifecycleScope.launch(Dispatchers.IO) {
            val locked = FeatureStore.lockedApps(this@LockedAppsActivity)
            val pm = packageManager
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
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
                .distinctBy { it.key }
                .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.label })
            withContext(Dispatchers.Main) {
                if (rows.isEmpty()) {
                    grid.addView(NovaUi.body(this@LockedAppsActivity, "No apps are locked right now."))
                    return@withContext
                }
                rows.forEach { row ->
                    val cell = LinearLayout(this@LockedAppsActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = android.view.Gravity.CENTER_HORIZONTAL
                        setPadding(NovaUi.dp(this@LockedAppsActivity, 6), NovaUi.dp(this@LockedAppsActivity, 8),
                            NovaUi.dp(this@LockedAppsActivity, 6), NovaUi.dp(this@LockedAppsActivity, 8))
                    }
                    val icon = ImageView(this@LockedAppsActivity).apply {
                        setImageDrawable(row.icon)
                        layoutParams = LinearLayout.LayoutParams(
                            NovaUi.dp(this@LockedAppsActivity, 52), NovaUi.dp(this@LockedAppsActivity, 52)
                        )
                    }
                    val label = NovaUi.body(this@LockedAppsActivity, row.label, 12f, NovaUi.primaryText(this@LockedAppsActivity)).apply {
                        maxLines = 1
                        gravity = android.view.Gravity.CENTER
                    }
                    cell.addView(icon); cell.addView(label)
                    cell.setOnClickListener { showLockedAppMenu(row) }
                    grid.addView(cell, GridLayout.LayoutParams().apply {
                        width = resources.displayMetrics.widthPixels / 4
                    })
                }
            }
        }
    }

    private fun showLockedAppMenu(row: LockedRow) {
        MaterialAlertDialogBuilder(this)
            .setTitle(row.label)
            .setItems(arrayOf("Open app", "Unlock app")) { _, which ->
                if (which == 0) {
                    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                        .setComponent(android.content.ComponentName(row.pkg, row.cls))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { startActivity(intent) }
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
}
