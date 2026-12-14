package com.supernova.launcher.features

import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaApp
import com.supernova.launcher.data.CustomShapeSpec
import com.supernova.launcher.data.GlassPrefs
import com.supernova.launcher.data.IconRenderer
import com.supernova.launcher.data.LauncherPrefs
import com.supernova.launcher.data.Pref
import com.supernova.launcher.data.ReshapeLegacy
import com.supernova.launcher.ui.LabelContext
import com.supernova.launcher.ui.LabelStyler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The restricted area: before the admin code it shows the kashris message
// and a code field — nothing about what (or whether anything) is locked.
// With the code it opens as a drawer identical to the regular app drawer
// (same surface, icons, search pill and grid), holding only the locked
// apps. Leaving closes it; coming back needs the code again.
class LockedAppsActivity : AppCompatActivity() {

    private var unlocked: Boolean = false
    private var prefs: LauncherPrefs = LauncherPrefs()
    private val renderer by lazy { IconRenderer(this) }
    private var grid: GridLayout? = null
    private var query: String = ""

    private data class LockedRow(
        val key: String,
        val pkg: String,
        val cls: String,
        val label: String,
        val icon: Drawable?
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_UNLOCKED, false)) unlocked = true
        lifecycleScope.launch(Dispatchers.IO) {
            val latest = runCatching { (application as SupernovaApp).graph.preferences.snapshot() }.getOrNull()
            withContext(Dispatchers.Main) {
                if (latest != null) prefs = latest
                render()
            }
        }
        // Draw at once with the defaults, then again when prefs arrive.
        render()
    }

    override fun onDestroy() {
        unlocked = false
        super.onDestroy()
    }

    private fun drawerSurface(): Int = runCatching {
        com.supernova.launcher.ui.theme.Styles.resolve(
            this, prefs
        ).of(com.supernova.launcher.ui.theme.SurfaceId.DRAWER).surface
    }.getOrDefault(0xFF1A1C22.toInt())

    private fun render() {
        val root = NovaUi.root(this)
        root.setBackgroundColor(drawerSurface())
        if (!unlocked) {
            renderGate(root)
            setContentView(root)
            return
        }
        renderDrawer(root)
    }

    private fun renderGate(root: LinearLayout) {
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
        if (FeatureStore.adminHasCode(this)) {
            column.addView(NovaUi.smallButton(this, "Change the admin code") {
                Codes.change(this, Codes.Kind.ADMIN)
            })
        }
        root.addView(column)
    }

    private fun renderDrawer(root: LinearLayout) {
        // Search pill, like the drawer's own.
        val pill = NovaUi.input(this, "Search locked apps")
        pill.setText(query)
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
        root.addView(NovaUi.smallButton(this, "Change the admin code") {
            Codes.change(this, Codes.Kind.ADMIN)
        })
        val grid = GridLayout(this).apply { columnCount = columns() }
        this.grid = grid
        val scroll = ScrollView(this).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        pill.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                query = s?.toString().orEmpty()
                loadGrid()
            }
        })
        loadGrid()
    }

    private fun columns(): Int = prefs.drawerColumns.takeIf { it > 0 } ?: 4

    private fun loadGrid() {
        val grid = grid ?: return
        val q = query.trim().lowercase()
        lifecycleScope.launch(Dispatchers.IO) {
            renderer.reshapeLegacy = ReshapeLegacy.fromPrefs(prefs)
            renderer.normalizeSize = prefs.iconNormalization
            renderer.resolutionScale = prefs.iconScale.coerceIn(1f, 2f)
            val customShape = CustomShapeSpec.decode(prefs.iconShapeCustom)
            val glass = GlassPrefs.icons(prefs)
            val locked = FeatureStore.lockedApps(this@LockedAppsActivity)
            val pm = packageManager
            // From the locked keys themselves, so every locked app shows
            // whatever its activity is called (an alias, a retarget).
            val rows = locked.mapNotNull { key ->
                val parts = key.split('/')
                val pkg = parts.getOrNull(1) ?: return@mapNotNull null
                val cls = parts.getOrNull(2) ?: return@mapNotNull null
                val component = android.content.ComponentName(pkg, cls)
                val resolve = runCatching {
                    pm.resolveActivity(Intent().setComponent(component), 0)
                }.getOrNull()
                val label = resolve?.loadLabel(pm)?.toString()
                    ?: runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
                    ?: return@mapNotNull null
                if (q.isNotEmpty() && !label.lowercase().contains(q)) return@mapNotNull null
                val source = resolve?.loadIcon(pm)
                    ?: runCatching { pm.getApplicationIcon(pkg) }.getOrNull()
                val icon = runCatching {
                    renderer.render(
                        source ?: return@runCatching null,
                        shape = prefs.iconShape,
                        customShape = customShape,
                        glass = glass
                    )
                }.getOrNull()
                LockedRow(key, pkg, cls, label, icon)
            }
                .distinctBy { it.key }
                .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.label })
            withContext(Dispatchers.Main) {
                if (grid !== this@LockedAppsActivity.grid) return@withContext
                fillGrid(grid, rows)
            }
        }
    }

    private fun iconBoxPx(cellW: Int): Int {
        val scale = if (prefs.drawerMatchDesktop) prefs.iconScale else prefs.drawerIconScale
        val base = (48 * resources.displayMetrics.density).toInt()
        return (base * scale).toInt().coerceAtMost(cellW - NovaUi.dp(this, 8))
    }

    private fun fillGrid(grid: GridLayout, rows: List<LockedRow>) {
        grid.removeAllViews()
        if (rows.isEmpty()) {
            grid.addView(NovaUi.body(this, "No locked apps match."))
            return
        }
        val cellW = resources.displayMetrics.widthPixels / columns()
        val box = iconBoxPx(cellW)
        rows.forEach { row ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                setPadding(NovaUi.dp(this@LockedAppsActivity, 3), NovaUi.dp(this@LockedAppsActivity, 8),
                    NovaUi.dp(this@LockedAppsActivity, 3), NovaUi.dp(this@LockedAppsActivity, 8))
            }
            val icon = ImageView(this).apply {
                setImageDrawable(row.icon)
                layoutParams = LinearLayout.LayoutParams(box, box)
            }
            val label = TextView(this).apply {
                text = row.label
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = android.view.Gravity.CENTER
            }
            runCatching {
                LabelStyler.apply(
                    label, prefs, onWallpaper = false,
                    context = LabelContext.DRAWER, inGrid = true
                )
            }
            label.visibility = if (prefs.showLabels) android.view.View.VISIBLE else android.view.View.GONE
            cell.addView(icon); cell.addView(label)
            cell.setOnClickListener { openLockedApp(row) }
            cell.setOnLongClickListener {
                showLockedAppMenu(row)
                true
            }
            grid.addView(cell, GridLayout.LayoutParams().apply { width = cellW })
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

    // The regular app options the launcher offers, plus Unlock, which takes
    // the app out of the restricted area at once.
    private fun showLockedAppMenu(row: LockedRow) {
        NovaUi.menu(
            this, row.label,
            listOf("Open app", "App info", "Uninstall app", "Unlock app")
        ) { which ->
            when (which) {
                0 -> openLockedApp(row)
                1 -> runCatching {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${row.pkg}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                2 -> runCatching {
                    startActivity(
                        Intent(Intent.ACTION_DELETE)
                            .setData(Uri.parse("package:${row.pkg}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.onFailure { toast("Could not ask to uninstall ${row.label}.") }
                else -> {
                    FeatureStore.unlockApp(this, row.key)
                    refreshLauncher()
                    toast("${row.label} unlocked.")
                    loadGrid()
                }
            }
        }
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
