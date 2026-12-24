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
        "ASSISTANT" to "Strata AI",
        "LAUNCH_APP" to "Launch an app"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Keyboard shortcuts"))
        root.addView(NovaUi.body(this,
            "A physical key doing an action: a tap, a double or triple tap, a hold, " +
                "or two keys together. Number keys are T9 keys. They run through the accessibility " +
                "service — the same one the AI agent uses to see and control the screen for tasks " +
                "you start — which has to be on. On the home screen they also work through the " +
                "launcher itself."))
        if (!SupernovaAccessibilityService.isEnabled(this)) {
            column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            root.addView(NovaUi.button(this, "Turn on the accessibility service") {
                com.supernova.launcher.ui.PermissionPrompts.explainAccessibility(this)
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
            val label = keyActions.firstOrNull { it.first == binding.action }?.second ?: binding.action
            val pkg = binding.payload.substringBefore('/')
            val cls = KeyShortcutEngine.expandClass(pkg, binding.payload.substringAfter('/', ""))
            val appLabel = if (binding.action == "LAUNCH_APP") {
                runCatching {
                    packageManager.getActivityInfo(
                        android.content.ComponentName(pkg, cls), 0
                    ).let { packageManager.getApplicationLabel(it.applicationInfo).toString() }
                }.getOrDefault(pkg)
            } else ""
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                NovaUi.cardBackground(this@KeyShortcutsActivity, this)
                setPadding(NovaUi.dp(this@KeyShortcutsActivity, 12), NovaUi.dp(this@KeyShortcutsActivity, 10),
                    NovaUi.dp(this@KeyShortcutsActivity, 12), NovaUi.dp(this@KeyShortcutsActivity, 10))
            }
            if (binding.action == "LAUNCH_APP") {
                val icon = runCatching {
                    packageManager.getActivityIcon(android.content.ComponentName(pkg, cls))
                }.getOrNull()
                card.addView(android.widget.ImageView(this).apply {
                    setImageDrawable(icon)
                    layoutParams = LinearLayout.LayoutParams(
                        NovaUi.dp(this@KeyShortcutsActivity, 40), NovaUi.dp(this@KeyShortcutsActivity, 40)
                    ).apply { marginEnd = NovaUi.dp(this@KeyShortcutsActivity, 10) }
                })
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(NovaUi.body(this, binding.describe(), 15f, NovaUi.primaryText(this)))
            texts.addView(NovaUi.body(
                this,
                if (appLabel.isNotBlank()) "$label · $appLabel" else label,
                13f
            ))
            card.addView(texts, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(NovaUi.smallButton(this, "Delete") {
                FeatureStore.setKeyBindings(this, FeatureStore.keyBindings(this) - binding)
                refresh()
            })
            card.layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = NovaUi.dp(this@KeyShortcutsActivity, 8) }
            column.addView(card)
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
        var captureDialog: android.app.Dialog? = null
        fun accept(code: Int, label: String) {
            if (done) return
            done = true
            // The capture dialog's job is done: close it (and the keyboard)
            // before the next step (how the key is used, what it does).
            field.text = null
            captureDialog?.dismiss()
            onKey(code, label)
        }
        field.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || done) return@setOnKeyListener false
            // Enter (and the on-screen keyboard's ✓/Done, which is how a
            // soft-keyboard tap confirms) is never the shortcut key: it
            // used to be captured as "Enter" and bound, so the shortcut
            // then did nothing useful anywhere.
            if (keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                keyCode == KeyEvent.KEYCODE_DPAD_CENTER
            ) return@setOnKeyListener false
            if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK) {
                done = true
                field.text = null
                return@setOnKeyListener true
            }
            val raw = KeyEvent.keyCodeToString(keyCode)
                .removePrefix("KEYCODE_")
                .split("_").joinToString(" ") { it.lowercase().replaceFirstChar { c -> c.uppercase() } }
            accept(keyCode, FeatureStore.KeyBinding.t9Label(keyCode, raw))
            true
        }
        // Soft keyboards type digits and letters as text, with no key
        // event for the listener above: the first typed character is
        // the key being asked for.
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val c = s?.firstOrNull { !it.isWhitespace() }
                if (!done && c != null) {
                    val code = keyCodeForChar(c)
                    if (code >= 0) accept(code, FeatureStore.KeyBinding.t9Label(code, c.toString()))
                }
            }
        })
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(NovaUi.body(this@KeyShortcutsActivity, hint))
            addView(field)
        }
        val dialog = NovaUi.dialog(this, "Keyboard shortcut", column)
        captureDialog = dialog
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
            // Inside Safe Mode only apps allowed there can be bound.
            val safeAllowed = if (FeatureStore.safeLocked(this@KeyShortcutsActivity)) {
                FeatureStore.safeAllowedApps(this@KeyShortcutsActivity)
            } else null
            val apps = pm.queryIntentActivities(intent, 0)
                .mapNotNull { resolve ->
                    val info = resolve.activityInfo
                    val key = "0/${info.packageName}/${info.name}"
                    if (key in locked) null
                    else if (safeAllowed != null && key !in safeAllowed &&
                        info.packageName != packageName
                    ) null
                    else Triple(
                        resolve.loadLabel(pm).toString(),
                        "${info.packageName}/${info.name}",
                        runCatching { resolve.loadIcon(pm) }.getOrNull()
                    )
                }
                .distinctBy { it.second }
                .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.first })
            withContext(Dispatchers.Main) {
                if (apps.isEmpty()) {
                    toast("No apps to launch.")
                    return@withContext
                }
                // Each app with its icon, so the choice reads at a glance.
                val listColumn = LinearLayout(this@KeyShortcutsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                }
                var dlg: android.app.Dialog? = null
                apps.forEach { (label, payload, icon) ->
                    val row = NovaUi.row(this@KeyShortcutsActivity)
                    row.addView(android.widget.ImageView(this@KeyShortcutsActivity).apply {
                        setImageDrawable(icon)
                        layoutParams = LinearLayout.LayoutParams(
                            NovaUi.dp(this@KeyShortcutsActivity, 36),
                            NovaUi.dp(this@KeyShortcutsActivity, 36)
                        ).apply { marginEnd = NovaUi.dp(this@KeyShortcutsActivity, 10) }
                    })
                    row.addView(NovaUi.body(
                        this@KeyShortcutsActivity, label, 15f, NovaUi.primaryText(this@KeyShortcutsActivity)
                    ), LinearLayout.LayoutParams(
                        0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ))
                    row.isClickable = true
                    row.setOnClickListener {
                        dlg?.dismiss()
                        saveBinding(action, payload)
                    }
                    listColumn.addView(row)
                }
                val scroll = ScrollView(this@KeyShortcutsActivity).apply { addView(listColumn) }
                dlg = NovaUi.dialog(this@KeyShortcutsActivity, "Launch which app?", scroll)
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

// A typed letter or number as a key code (soft keyboards send no key
// events for these — they commit text instead).
private fun keyCodeForChar(c: Char): Int = when {
    c in '0'..'9' -> KeyEvent.KEYCODE_0 + (c - '0')
    c in 'A'..'Z' -> KeyEvent.KEYCODE_A + (c - 'A')
    c in 'a'..'z' -> KeyEvent.KEYCODE_A + (c - 'a')
    else -> -1
}
