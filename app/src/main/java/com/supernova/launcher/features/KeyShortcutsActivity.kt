package com.supernova.launcher.features

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaAccessibilityService
import com.supernova.launcher.gesture.GestureAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

// Keyboard shortcuts: a physical key (or two together) doing a launcher
// action — single tap, double tap, triple tap, hold, or a chord. Run by the
// accessibility service; needs it switched on.
class KeyShortcutsActivity : AppCompatActivity() {

    private lateinit var column: LinearLayout

    private val keyActions = listOf(
        "LOCK_SCREEN" to "Lock the screen",
        "RECENTS" to "Recents",
        "EXPAND_NOTIFICATIONS" to "Notifications",
        "QUICK_SETTINGS" to "Quick settings",
        "HOME" to "Home",
        "BACK" to "Back",
        "OPEN_DRAWER" to "Open the drawer",
        "OPEN_SEARCH" to "Open search",
        "OPEN_FEED" to "Open the feed",
        "OPEN_SETTINGS" to "Settings",
        "ASSISTANT" to "Nova AI",
        "LAUNCH_APP" to "Launch an app"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Keyboard shortcuts"))
        root.addView(NovaUi.body(this,
            "A physical key doing an action: a tap, a double or triple tap, a hold, " +
                "or two keys together. They run through the accessibility service, which has to be on " +
                "(the same consent as the agent and gestures)."))
        if (!SupernovaAccessibilityService.isEnabled(this)) {
            column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            root.addView(NovaUi.button(this, "Turn on the accessibility service") {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            })
        } else {
            column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        }
        val scroll = ScrollView(this).apply {
            addView(column)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        root.addView(NovaUi.button(this, "Add a shortcut") { startCapture() })
        setContentView(root)
        refresh()
    }

    private fun refresh() {
        column.removeAllViews()
        val bindings = FeatureStore.keyBindings(this)
        if (bindings.isEmpty()) {
            column.addView(NovaUi.body(this, "No shortcuts yet. Add one below."))
            return
        }
        bindings.forEach { binding ->
            val row = NovaUi.row(this)
            val label = keyActions.firstOrNull { it.first == binding.action }?.second ?: binding.action
            val extra = if (binding.payload.isNotBlank()) " (${binding.payload.substringBefore('/')})" else ""
            row.addView(NovaUi.body(this, "${binding.describe()}  →  $label$extra", 14f,
                NovaUi.primaryText(this)),
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(NovaUi.smallButton(this, "Delete") {
                FeatureStore.setKeyBindings(this, FeatureStore.keyBindings(this) - binding)
                refresh()
            })
            column.addView(row)
        }
    }

    // -- Adding ------------------------------------------------------------------

    private var capturedKey: Int = -1
    private var capturedLabel: String = ""
    private var secondKey: Int = -1
    private var secondLabel: String = ""
    private var mode: String = "SINGLE"
    private var holdSeconds: Float = 1f

    private fun startCapture() {
        capturedKey = -1
        promptKey("Press a key for the shortcut (Esc cancels)") { code, label ->
            capturedKey = code
            capturedLabel = label
            chooseMode()
        }
    }

    private fun promptKey(hint: String, onKey: (Int, String) -> Unit) {
        val field = android.widget.EditText(this).apply {
            this.hint = hint
            setSingleLine(true)
            setTextColor(NovaUi.primaryText(this@KeyShortcutsActivity))
            isFocusable = true
        }
        var done = false
        field.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || done) return@setOnKeyListener false
            done = true
            if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK) {
                field.text = null
                return@setOnKeyListener true
            }
            onKey(keyCode, KeyEvent.keyCodeToString(keyCode)
                .removePrefix("KEYCODE_")
                .split("_").joinToString(" ") { it.lowercase().replaceFirstChar { c -> c.uppercase() } })
            true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(NovaUi.body(this@KeyShortcutsActivity, hint))
            addView(field)
        }
        val dialog = NovaUi.dialog(this, "Keyboard shortcut", column)
        field.requestFocus()
        dialog.setOnDismissListener { column.removeView(field) }
    }

    private fun chooseMode() {
        NovaUi.menu(
            this, "How is $capturedLabel used?",
            listOf("Single tap", "Double tap", "Triple tap", "Hold it down", "Together with another key")
        ) { which ->
            mode = listOf("SINGLE", "DOUBLE", "TRIPLE", "HOLD", "CHORD")[which]
            when (mode) {
                "HOLD" -> chooseHold()
                "CHORD" -> promptKey("Press the second key (held together with $capturedLabel)") { code, label ->
                    secondKey = code
                    secondLabel = label
                    chooseAction()
                }
                else -> chooseAction()
            }
        }
    }

    private fun chooseHold() {
        val field = NovaUi.input(this, "Seconds to hold (0.5 to 5)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText("1")
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(field)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Continue") {
            holdSeconds = field.text?.toString()?.toFloatOrNull()?.coerceIn(0.5f, 5f) ?: 1f
            dlg?.dismiss()
            chooseAction()
        })
        dlg = NovaUi.dialog(this, "Hold for", column)
    }

    private fun chooseAction() {
        NovaUi.menu(this, "What should it do?", keyActions.map { it.second }) { which ->
            val (action, _) = keyActions[which]
            if (action == "LAUNCH_APP") {
                chooseApp(action)
            } else {
                saveBinding(action, "")
            }
        }
    }

    private fun chooseApp(action: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val locked = FeatureStore.lockedApps(this@KeyShortcutsActivity)
            val apps = pm.queryIntentActivities(intent, 0)
                .mapNotNull { resolve ->
                    val info = resolve.activityInfo
                    val key = "0/${info.packageName}/${info.name}"
                    if (key in locked) null
                    else resolve.loadLabel(pm).toString() to "${info.packageName}/${info.name}"
                }
                .distinctBy { it.second }
                .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.first })
            withContext(Dispatchers.Main) {
                if (apps.isEmpty()) {
                    toast("No apps to launch.")
                    return@withContext
                }
                NovaUi.menu(this@KeyShortcutsActivity, "Launch which app?", apps.map { it.first }) { which ->
                    saveBinding(action, apps[which].second)
                }
            }
        }
    }

    private fun saveBinding(action: String, payload: String) {
        if (capturedKey < 0) return
        val binding = FeatureStore.KeyBinding(
            id = "key-" + UUID.randomUUID().toString().take(8),
            keyCode = capturedKey,
            keyLabel = capturedLabel,
            mode = mode,
            holdMs = (holdSeconds * 1000).toInt(),
            secondKeyCode = secondKey,
            secondKeyLabel = secondLabel,
            action = action,
            payload = payload
        )
        FeatureStore.setKeyBindings(this, FeatureStore.keyBindings(this) + binding)
        refresh()
        toast("Shortcut saved: ${binding.describe()}.")
        capturedKey = -1
        secondKey = -1
        mode = "SINGLE"
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
