package com.supernova.launcher.features

import android.content.Intent
import android.os.Bundle
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.supernova.launcher.SupernovaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

// App limits: focus schedules, daily/weekly allowances and bedtime windows
// per app, enforced by the launcher and the accessibility service. Opened
// from Features settings, or prefilled for one app from its popup menu.
class AppLimitsActivity : AppCompatActivity() {

    // Limits are protected by the admin code: nobody else can change them.
    private var unlocked: Boolean = false
    private var presetKey: String = ""
    private var presetPkg: String = ""
    private var presetLabel: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        presetKey = intent.getStringExtra(EXTRA_APP_KEY).orEmpty()
        presetPkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        presetLabel = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        render()
    }

    private fun render() {
        if (!unlocked) {
            renderGate()
            return
        }
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "App limits"))
        root.addView(NovaUi.body(this,
            "Apps past their limits show \"This app has limits\" and will not open. " +
            "Daily and weekly allowances need Usage access (asked in Usage statistics)."))
        val limits = FeatureStore.appLimits(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (limits.isEmpty()) {
            column.addView(NovaUi.body(this, "No limits yet. Add one below."))
        }
        limits.forEach { limit ->
            val row = NovaUi.row(this).apply {
                NovaUi.cardBackground(this@AppLimitsActivity, this)
                layoutParams = LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = NovaUi.dp(this@AppLimitsActivity, 8) }
            }
            row.addView(NovaUi.body(this,
                "${limit.label}\n${AppLimits.typeLabel(limit.type)} · ${AppLimits.describe(limit)}" +
                    if (limit.notifyOnBlock) "\nNotifies when blocked" else "",
                14f, NovaUi.primaryText(this)),
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(NovaUi.smallButton(this, "Delete") {
                FeatureStore.removeAppLimit(this, limit.id)
                render()
            })
            column.addView(row)
        }
        val scroll = ScrollView(this).apply {
            addView(column)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        if (presetKey.isBlank() || FeatureStore.appLimits(this).any { it.appKey == presetKey }) {
            root.addView(NovaUi.button(this, "Add a limit") { pickAppThenForm() })
        }
        root.addView(NovaUi.button(this, "Allow usage access") {
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        })
        setContentView(root)
    }


    private fun renderGate() {
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "App limits"))
        root.addView(NovaUi.body(this,
            "App limits are protected by the admin code, so nobody else can change them."))
        if (!FeatureStore.adminHasCode(this)) {
            val first = NovaUi.input(this, "Create admin code")
            first.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            val confirm = NovaUi.input(this, "Confirm admin code")
            confirm.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            root.addView(first); root.addView(confirm)
            root.addView(NovaUi.button(this, "Create code and continue") {
                val a = first.text?.toString().orEmpty()
                if (a.length < 4) { toast("Use at least 4 characters."); return@button }
                if (a != confirm.text?.toString().orEmpty()) { toast("Codes do not match."); return@button }
                FeatureStore.setAdminCode(this, a)
                unlocked = true
                render()
                if (presetKey.isNotBlank()) showAddForm(presetKey, presetPkg, presetLabel)
            })
        } else {
            val code = NovaUi.input(this, "Admin code")
            code.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            root.addView(code)
            root.addView(NovaUi.button(this, "Open App limits") {
                if (FeatureStore.checkAdminCode(this, code.text?.toString().orEmpty())) {
                    unlocked = true
                    render()
                    if (presetKey.isNotBlank()) showAddForm(presetKey, presetPkg, presetLabel)
                } else toast("That code is not right.")
            })
        }
        setContentView(root)
    }

    private fun pickAppThenForm() {
        lifecycleScope.launch(Dispatchers.IO) {
            val prefs = runCatching { (application as SupernovaApp).graph.preferences.snapshot() }.getOrNull()
            val hidden = prefs?.hiddenApps.orEmpty()
            val locked = FeatureStore.lockedApps(this@AppLimitsActivity)
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(intent, 0)
                .mapNotNull { resolve ->
                    val info = resolve.activityInfo
                    val key = "0/${info.packageName}/${info.name}"
                    if (key in hidden || key in locked) null else
                        Triple(key, info.packageName, resolve.loadLabel(pm).toString())
                }
                .distinctBy { it.first }
                .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.third })
            withContext(Dispatchers.Main) {
                if (apps.isEmpty()) { toast("No apps to limit."); return@withContext }
                val names = apps.map { it.third }.toTypedArray()
                MaterialAlertDialogBuilder(this@AppLimitsActivity)
                    .setTitle("Choose an app")
                    .setItems(names) { _, which ->
                        val (key, pkg, label) = apps[which]
                        showAddForm(key, pkg, label)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun showAddForm(appKey: String, pkg: String, label: String) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this, "Limit for $label"))
        var type = AppLimits.TYPE_SCHEDULE
        val typeRow = NovaUi.row(this)
        listOf(
            AppLimits.TYPE_SCHEDULE to "Focus schedule",
            AppLimits.TYPE_DAILY to "Daily limit",
            AppLimits.TYPE_WEEKLY to "Weekly limit",
            AppLimits.TYPE_BEDTIME to "Bedtime"
        ).forEach { (value, text) ->
            typeRow.addView(NovaUi.smallButton(this, text) {
                type = value
                toast("${AppLimits.typeLabel(value)} selected.")
            })
        }
        val typeScroll = android.widget.HorizontalScrollView(this).apply { addView(typeRow) }
        column.addView(typeScroll)

        val dayNames = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val dayChecks = dayNames.mapIndexed { index, name ->
            CheckBox(this).apply {
                text = name
                isChecked = index in 1..4 // Mon–Thu by default
                setTextColor(NovaUi.primaryText(this@AppLimitsActivity))
            }
        }
        val dayRow = NovaUi.row(this)
        dayChecks.forEach { dayRow.addView(it) }
        column.addView(dayRow)
        column.addView(NovaUi.body(this, "Focus schedule days (Mon–Thu selected by default)."))

        val start = NovaUi.input(this, "Start time, e.g. 09:00").apply { setText("09:00") }
        val end = NovaUi.input(this, "End time, e.g. 17:00").apply { setText("17:00") }
        val minutes = NovaUi.input(this, "Minutes allowed (Daily / Weekly)").apply { setText("60") }
        minutes.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        val notify = CheckBox(this).apply {
            text = "Show a notification when this app is blocked"
            setTextColor(NovaUi.primaryText(this@AppLimitsActivity))
        }
        column.addView(start); column.addView(end); column.addView(minutes); column.addView(notify)

        NovaUi.darkCard(this, column)
        MaterialAlertDialogBuilder(this)
            .setTitle("Add limit — $label")
            .setView(column)
            .setPositiveButton("Save limit") { _, _ ->
                val startMin = parseTime(start.text?.toString())
                val endMin = parseTime(end.text?.toString())
                val mins = minutes.text?.toString()?.toIntOrNull() ?: 60
                if ((type == AppLimits.TYPE_SCHEDULE || type == AppLimits.TYPE_BEDTIME) &&
                    (startMin == null || endMin == null)
                ) {
                    toast("Enter times like 09:00 and 17:00.")
                    return@setPositiveButton
                }
                val days = dayChecks.mapIndexedNotNull { index, box -> if (box.isChecked) index + 1 else null }.toSet()
                if (type == AppLimits.TYPE_SCHEDULE && days.isEmpty()) {
                    toast("Pick at least one day.")
                    return@setPositiveButton
                }
                FeatureStore.addAppLimit(
                    this,
                    FeatureStore.AppLimit(
                        id = "limit-" + UUID.randomUUID().toString().take(8),
                        appKey = appKey,
                        packageName = pkg,
                        label = label,
                        type = type,
                        days = days,
                        startMinuteOfDay = startMin ?: 0,
                        endMinuteOfDay = endMin ?: 0,
                        minutes = mins.coerceAtLeast(1),
                        notifyOnBlock = notify.isChecked
                    )
                )
                toast("Limit saved for $label.")
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun parseTime(text: String?): Int? {
        val parts = text?.trim()?.split(":") ?: return null
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_APP_KEY = "nova_limit_app_key"
        const val EXTRA_PACKAGE = "nova_limit_package"
        const val EXTRA_LABEL = "nova_limit_label"
    }
}
