package com.supernova.launcher.features

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaApp
import com.supernova.launcher.data.Pref
import kotlinx.coroutines.launch

// The admin-locked area: apps locked per-app (long-press > Lock app) are
// hidden from the home screen, drawer, search, pickers and widget lists.
// Reaching this screen — from the home screen's long-press Locked apps
// chip or from Features settings — shows the admin message; the admin
// code opens the list so apps can be unlocked again.
class LockedAppsActivity : AppCompatActivity() {

    private var unlocked: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    private fun render() {
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Locked apps"))
        root.addView(NovaUi.body(this,
            "These apps are hidden by the admin due to kashris reasons. " +
            "Please go to the admin with the filtered phone to open this restricted area.", 15f))
        val locked = FeatureStore.lockedApps(this)
        if (locked.isEmpty()) {
            root.addView(NovaUi.body(this, "No apps are locked right now. Long-press any app and choose Lock app to hide it here."))
            setContentView(root)
            return
        }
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
            root.addView(NovaUi.body(this, "${locked.size} app(s) locked by the admin."))
        } else {
            root.addView(NovaUi.body(this, "Restricted area open. Unlock apps to make them visible again everywhere."))
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            locked.sorted().forEach { key ->
                val parts = key.split('/')
                val pkg = parts.getOrNull(1).orEmpty()
                val label = runCatching {
                    packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(pkg, 0)
                    ).toString()
                }.getOrDefault(pkg)
                val row = NovaUi.row(this)
                row.addView(NovaUi.body(this, label, 15f, NovaUi.primaryText(this)),
                    LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(NovaUi.smallButton(this, "Unlock") {
                    FeatureStore.unlockApp(this, key)
                    refreshLauncher()
                    render()
                })
                list.addView(row)
            }
            val scroll = ScrollView(this).apply {
                addView(list)
                layoutParams = LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                )
            }
            root.addView(scroll)
            root.addView(NovaUi.button(this, "Unlock all") {
                FeatureStore.setLockedApps(this, emptySet())
                refreshLauncher()
                render()
            })
        }
        setContentView(root)
    }

    private fun refreshLauncher() {
        val preferences = (application as SupernovaApp).graph.preferences
        lifecycleScope.launch {
            // Rewriting the same set re-emits state, and the view model
            // re-reads the lock lists when it rebuilds the shown model.
            preferences.set(Pref.hiddenApps, preferences.snapshot().hiddenApps)
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
