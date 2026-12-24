package com.supernova.launcher.features

import android.content.Intent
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
// With the code it opens as the app drawer, identical in look, holding only
// the locked apps. Leaving closes it; coming back needs the code again.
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
        val icon: android.graphics.drawable.Drawable?
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_UNLOCKED, false)) unlocked = true
        // One render, after the prefs are in: two of them left the second
        // grid's load racing the first's.
        lifecycleScope.launch(Dispatchers.IO) {
            prefs = runCatching { (application as SupernovaApp).graph.preferences.snapshot() }
                .getOrDefault(LauncherPrefs())
            withContext(Dispatchers.Main) { render() }
        }
    }

    override fun onDestroy() {
        unlocked = false
        super.onDestroy()
    }

    private fun drawerSurface(): Int = runCatching {
        com.supernova.launcher.ui.theme.Styles.resolve(this, prefs)
            .of(com.supernova.launcher.ui.theme.SurfaceId.DRAWER).surface
    }.getOrDefault(0xFF1A1C22.toInt())

    private fun render() {
        val root = NovaUi.root(this)
        root.setBackgroundColor(drawerSurface())
        if (!unlocked) {
            renderGate(root)
        } else {
            renderDrawer(root)
        }
        setContentView(root)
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
        // The drawer's own search pill at the top.
        val pill = NovaUi.input(this, "Search locked apps")
        pill.setText(query)
        root.addView(pill)
        val grid = GridLayout(this).apply { columnCount = columns() }
        this.grid = grid
        val scroll = ScrollView(this).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        val footer = NovaUi.row(this)
        footer.addView(NovaUi.smallButton(this, "Change the admin code") {
            Codes.change(this, Codes.Kind.ADMIN)
        })
        footer.addView(NovaUi.smallButton(this, "Options") { showOptions() })
        root.addView(footer)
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

    private fun showOptions() {
        val prefs = (application as SupernovaApp).graph.preferences
        val visible = prefs.latest?.lockedAppsVisible ?: false
        val hiddenArea = prefs.latest?.restrictedHidden ?: false
        val lockHidden = FeatureStore.hideLockOption(this)
        val settingsLocked = FeatureStore.settingsLockedUnderCode(this)
        val browserForcedHidden = FeatureStore.browserSearchForcedHidden(this)
        NovaUi.menu(
            this, "Restricted area",
            listOf(
                if (visible) "Hide locked apps from the home screen"
                else "Keep locked apps visible on the home screen",
                "Open Strata Settings",
                if (hiddenArea) "Show the restricted area in Settings again"
                else "Hide the restricted area from Settings",
                if (lockHidden) "Show the Lock app option in every app's menu again"
                else "Hide the Lock app option in every app's menu",
                if (FeatureStore.searchEqualCodeOpensRestricted(this)) {
                    "Search with the shared code: open this area (not Safe Mode)"
                } else {
                    "Search with the shared code: lock into Safe Mode"
                },
                if (settingsLocked) "Let Settings open without the code again"
                else "Lock Settings under the restricted code",
                if (browserForcedHidden) "Let browser search show again"
                else "Force-hide browser search everywhere",
                if (FeatureStore.widgetSafeSecondRevealsRestricted(this)) {
                    "Widget search in Safe Mode: second code entry shows restricted widgets"
                } else {
                    "Widget search in Safe Mode: code shows non-locked widgets only"
                }
            )
        ) { which ->
            when (which) {
                0 -> {
                    lifecycleScope.launch { prefs.set(Pref.lockedAppsVisible, !visible) }
                    toast(if (visible) "Locked apps will be hidden." else "Locked apps stay visible behind the code.")
                }
                1 -> startActivity(
                    Intent(this, com.supernova.launcher.SettingsActivity::class.java)
                )
                2 -> {
                    lifecycleScope.launch { prefs.set(Pref.restrictedHidden, !hiddenArea) }
                    // Hiding the area hides the per-app Lock option with
                    // it (restored from this area's Options if wanted).
                    if (!hiddenArea) FeatureStore.setHideLockOption(this, true)
                    toast(
                        if (hiddenArea) "The restricted area is listed in Settings again."
                        else "Hidden from Settings. Type the restricted code in search any time to come back here."
                    )
                }
                3 -> {
                    FeatureStore.setHideLockOption(this, !lockHidden)
                    toast(
                        if (lockHidden) "The Lock app option is back in every app's menu."
                        else "The Lock app option is hidden from every app's menu."
                    )
                }
                4 -> {
                    val now = !FeatureStore.searchEqualCodeOpensRestricted(this)
                    FeatureStore.setSearchEqualCodeOpensRestricted(this, now)
                    toast(
                        if (now) "In regular search, the shared code opens this area."
                        else "In regular search, the shared code locks into Safe Mode."
                    )
                }
                SETTINGS_LOCK_OPTION -> {
                    val now = !settingsLocked
                    FeatureStore.setSettingsLockedUnderCode(this, now)
                    val a11y = com.supernova.launcher.SupernovaAccessibilityService.isEnabled(this)
                    toast(
                        when {
                            !now -> "Settings opens without the code again."
                            !a11y -> "Settings will ask for the code. Turn on Strata's " +
                                "accessibility service so it is caught from other launchers too."
                            else -> "Settings asks for the restricted code from now on " +
                                "(Safe Mode asks its own code as usual)."
                        }
                    )
                }
                BROWSER_SEARCH_OPTION -> {
                    val now = !browserForcedHidden
                    FeatureStore.setBrowserSearchForcedHidden(this, now)
                    toast(
                        if (now) {
                            "Browser search is hidden everywhere, and its setting with it. " +
                                "This option brings it back."
                        } else {
                            "Browser search can be turned on again in Settings > Search."
                        }
                    )
                }
                else -> {
                    val now = !FeatureStore.widgetSafeSecondRevealsRestricted(this)
                    FeatureStore.setWidgetSafeSecondRevealsRestricted(this, now)
                    toast(
                        if (now) "Second Safe-code entry in widget search shows restricted widgets."
                        else "Widget search in Safe Mode never shows restricted widgets."
                    )
                }
            }
        }
    }

    private fun columns(): Int = prefs.drawerColumns.takeIf { it > 0 } ?: 4

    private fun loadGrid() {
        val grid = grid ?: return
        val q = query.trim().lowercase()
        lifecycleScope.launch(Dispatchers.IO) {
            val rows = runCatching { lockedRows(q) }
            withContext(Dispatchers.Main) {
                if (grid !== this@LockedAppsActivity.grid) return@withContext
                rows.onSuccess { fillGrid(grid, it) }
                .onFailure {
                    grid.removeAllViews()
                    grid.addView(NovaUi.body(this@LockedAppsActivity,
                        "Could not read the locked apps: ${it.message ?: "unknown error"}", 14f,
                        NovaUi.primaryText(this@LockedAppsActivity)))
                }
            }
        }
    }

    private fun lockedRows(q: String): List<LockedRow> {
        renderer.reshapeLegacy = ReshapeLegacy.fromPrefs(prefs)
        renderer.normalizeSize = prefs.iconNormalization
        renderer.resolutionScale = prefs.iconScale.coerceIn(1f, 2f)
        val customShape = CustomShapeSpec.decode(prefs.iconShapeCustom)
        val glass = GlassPrefs.icons(prefs)
        val locked = FeatureStore.lockedApps(this)
        val pm = packageManager
        // From the locked keys themselves, so every locked app shows
        // whatever its activity is called (an alias, a retarget).
        return locked.mapNotNull { key ->
            val parts = key.split('/')
            val pkg = parts.getOrNull(1) ?: return@mapNotNull null
            val cls = parts.getOrNull(2).orEmpty()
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
                if (source == null) null
                else renderer.render(
                    source,
                    shape = prefs.iconShape,
                    customShape = customShape,
                    glass = glass
                )
            }.getOrNull()
            LockedRow(key, pkg, cls, label, icon)
        }
            .distinctBy { it.key }
            .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.label })
    }

    private fun iconBoxPx(cellW: Int): Int {
        val scale = if (prefs.drawerMatchDesktop) prefs.iconScale else prefs.drawerIconScale
        val base = (48 * resources.displayMetrics.density).toInt()
        return (base * scale).toInt().coerceIn(NovaUi.dp(this, 16), cellW - NovaUi.dp(this, 8))
    }

    private fun fillGrid(grid: GridLayout, rows: List<LockedRow>) {
        grid.removeAllViews()
        if (rows.isEmpty()) {
            grid.addView(NovaUi.body(this, "No locked apps match."))
            return
        }
        // The root's side padding is not part of the grid: without taking
        // it off, the last column runs off the screen.
        val cellW = (resources.displayMetrics.widthPixels - NovaUi.dp(this, 32)) / columns()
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
        // The Options row that locks the phone's Settings behind the code.
        private const val SETTINGS_LOCK_OPTION = 5
        // The Options row that force-hides browser search everywhere.
        private const val BROWSER_SEARCH_OPTION = 6
    }
}
