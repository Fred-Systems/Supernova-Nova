package com.supernova.launcher.features

import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The Apps list inside Phone Settings: only apps that are not hidden, not
// admin-locked, and (in Safe Mode) allowed inside. Long-press an app for
// its App settings page — the full system Apps screen is never opened,
// so hidden apps cannot be discovered through it.
class PhoneAppsActivity : AppCompatActivity() {

    private data class Row(val label: String, val pkg: String, val cls: String, val key: String, val icon: Drawable?)

    private lateinit var listColumn: LinearLayout
    private var allRows: List<Row> = emptyList()
    private lateinit var filter: android.widget.EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Apps"))
        root.addView(NovaUi.body(this, "Long-press an app for its options."))
        filter = android.widget.EditText(this)
        filter.hint = "Search apps..."
        filter.setSingleLine(true)
        filter.setTextColor(NovaUi.primaryText(this))
        filter.setBackgroundResource(com.supernova.launcher.R.drawable.bg_search_card)
        filter.setPadding(NovaUi.dp(this, 14), NovaUi.dp(this, 10), NovaUi.dp(this, 14), NovaUi.dp(this, 10))
        filter.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = fillList(s?.toString().orEmpty())
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        root.addView(filter)
        listColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(listColumn)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        setContentView(root)
        load()
    }

    private fun load() {
        lifecycleScope.launch(Dispatchers.IO) {
            val prefs = runCatching { (application as SupernovaApp).graph.preferences.snapshot() }.getOrNull()
            val hidden = prefs?.hiddenApps.orEmpty()
            val locked = FeatureStore.lockedApps(this@PhoneAppsActivity)
            val safeLocked = FeatureStore.safeLocked(this@PhoneAppsActivity)
            val allowed = if (safeLocked) FeatureStore.safeAllowedApps(this@PhoneAppsActivity) else emptySet()
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val rows = pm.queryIntentActivities(intent, 0)
                .mapNotNull { resolve ->
                    val info = resolve.activityInfo
                    val key = "0/${info.packageName}/${info.name}"
                    if (key in hidden || key in locked) return@mapNotNull null
                    if (safeLocked && key !in allowed) return@mapNotNull null
                    Row(
                        label = resolve.loadLabel(pm).toString(),
                        pkg = info.packageName,
                        cls = info.name,
                        key = key,
                        icon = runCatching { resolve.loadIcon(pm) }.getOrNull()
                    )
                }
                .distinctBy { it.key }
                .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.label })
            withContext(Dispatchers.Main) {
                allRows = rows
                fillList(filter.text.toString())
            }
        }
    }

    private fun fillList(query: String) {
        if (!::listColumn.isInitialized) return
        listColumn.removeAllViews()
        val q = query.trim().lowercase()
        val shown = if (q.isEmpty()) allRows else allRows.filter { it.label.lowercase().contains(q) }
        if (shown.isEmpty()) {
            listColumn.addView(NovaUi.body(this, "No apps match."))
            return
        }
        shown.forEach { row ->
            val line = NovaUi.row(this)
            val iconView = ImageView(this).apply {
                setImageDrawable(row.icon)
                layoutParams = LinearLayout.LayoutParams(NovaUi.dp(this@PhoneAppsActivity, 36), NovaUi.dp(this@PhoneAppsActivity, 36))
            }
            line.addView(iconView)
            line.addView(NovaUi.body(this, row.label, 15f, NovaUi.primaryText(this)),
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = NovaUi.dp(this@PhoneAppsActivity, 10)
                })
            line.setPadding(0, NovaUi.dp(this, 6), 0, NovaUi.dp(this, 6))
            // Tapping an app in phone settings opens its App info page;
            // opening the app itself stays in the long-press menu.
            line.setOnClickListener { openAppSettings(row.pkg) }
            line.setOnLongClickListener {
                showAppMenu(row)
                true
            }
            listColumn.addView(line)
        }
    }

    private fun showAppMenu(row: Row) {
        NovaUi.menu(
            this, row.label,
            listOf("Open app", "App info", "App limits", "Uninstall app")
        ) { which ->
            when (which) {
                0 -> openApp(row)
                1 -> openAppSettings(row.pkg)
                2 -> startActivity(
                    Intent(this, AppLimitsActivity::class.java)
                        .putExtra(AppLimitsActivity.EXTRA_APP_KEY, row.key)
                        .putExtra(AppLimitsActivity.EXTRA_PACKAGE, row.pkg)
                        .putExtra(AppLimitsActivity.EXTRA_LABEL, row.label)
                )
                else -> runCatching {
                    startActivity(
                        Intent(Intent.ACTION_DELETE).setData(Uri.parse("package:${row.pkg}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }

    private fun openAppSettings(pkg: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$pkg"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }

    private fun openApp(row: Row) {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(android.content.ComponentName(row.pkg, row.cls))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }
}
