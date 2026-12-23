package com.supernova.launcher.features

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.LauncherActivity
import com.supernova.launcher.SupernovaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Safe Mode: a locked area that starts with no apps at all. The user sets a
// code, picks the few apps allowed inside, and locks. While locked, the
// launcher shows only those apps (no widgets for the rest); the layout
// lock stays whatever the user set it to, in or out of Safe Mode, and
// leaving needs the code again. Entry points: the top-corner
// Safe button, the "Safe Mode" app icon, and Settings.
class SafeModeActivity : AppCompatActivity() {

    private var mode: Mode = Mode.ENTER
    private enum class Mode { CREATE, ENTER, MANAGE }

    // Files the admin puts in Safe Mode during setup, picked from any folder.
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val dir = FeatureStore.safeFilesDir(this@SafeModeActivity)
            uris.forEach { uri ->
                runCatching {
                    val name = displayName(uri) ?: "file_${System.currentTimeMillis()}"
                    var target = File(dir, name)
                    var n = 1
                    while (target.exists()) target = File(dir, "${n++}_$name")
                    contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            withContext(Dispatchers.Main) { render() }
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = when {
            !FeatureStore.safeHasCode(this) -> Mode.CREATE
            FeatureStore.safeLocked(this) -> Mode.ENTER
            else -> Mode.MANAGE
        }
        // An explicit manage request still has to pass the code when locked.
        if (intent.getStringExtra(EXTRA_ACTION) == ACTION_MANAGE && FeatureStore.safeLocked(this)) {
            mode = Mode.ENTER
        }
        render()
    }

    // The Safe icon and corner button reuse this singleTop activity: a
    // fresh tap re-decides the screen (setup when unlocked, code when
    // locked) instead of leaving the last one up.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        mode = when {
            !FeatureStore.safeHasCode(this) -> Mode.CREATE
            FeatureStore.safeLocked(this) -> Mode.ENTER
            else -> Mode.MANAGE
        }
        render()
    }

    private fun render() {
        val root = NovaUi.root(this)
        when (mode) {
            Mode.CREATE -> {
                root.addView(NovaUi.title(this, "Set your Safe Mode code"))
                root.addView(NovaUi.body(this,
                    "Safe Mode starts with no apps. You will choose the few apps allowed inside, then lock it. " +
                        "Leaving Safe Mode always needs this code."))
                val code = NovaUi.input(this, "New code (at least 4 characters)")
                code.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                val confirm = NovaUi.input(this, "Confirm code")
                confirm.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                root.addView(code); root.addView(confirm)
                // Next on the keyboard moves to the confirm field instead
                // of leaving it hidden under the keyboard.
                code.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                code.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT ||
                        actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                    ) {
                        confirm.requestFocus()
                        confirm.setSelection(confirm.text?.length ?: 0)
                        true
                    } else false
                }
                root.addView(NovaUi.button(this, "Continue") {
                    val value = code.text.toString()
                    when {
                        value.length < 4 -> toast("Use at least 4 characters.")
                        value != confirm.text.toString() -> toast("Codes do not match.")
                        else -> {
                            FeatureStore.setSafeCode(this, value)
                            // The built-in Safe camera, gallery and files
                            // start inside Safe Mode (untick them to remove).
                            FeatureStore.setSafeAllowedApps(
                                this,
                                setOf(
                                    "0/$packageName/com.supernova.launcher.features.SafeCameraAlias",
                                    "0/$packageName/com.supernova.launcher.features.SafeGalleryAlias",
                                    "0/$packageName/com.supernova.launcher.features.SafeFilesAlias",
                                    "0/$packageName/com.supernova.launcher.features.NotesAlias"
                                )
                            )
                            mode = Mode.MANAGE
                            render()
                        }
                    }
                })
            }
            Mode.ENTER -> {
                root.addView(NovaUi.title(this, "Safe Mode is locked"))
                root.addView(NovaUi.body(this,
                    "Enter your code to leave Safe Mode.\nWhile locked, only your chosen apps show.\n" +
                        "You can also leave by typing the full code into the search bar Safe Mode " +
                        "shows (home screen and/or drawer, per setup)."))
                val code = NovaUi.input(this, "Your code")
                code.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                root.addView(code)
                root.addView(NovaUi.button(this, "Unlock and leave Safe Mode") {
                    if (FeatureStore.checkSafeCode(this, code.text.toString())) {
                        // Arrived here asking for setup (corner long-press):
                        // unlock into setup instead of leaving Safe Mode.
                        if (intent.getBooleanExtra(EXTRA_AFTER_MANAGE, false)) {
                            setLocked(false)
                            mode = Mode.MANAGE
                            render()
                        } else {
                            setLockedAndGo(false)
                        }
                    } else toast("That code is not right.")
                })
                root.addView(NovaUi.smallButton(this, "Change the Safe Mode code") {
                    Codes.change(this, Codes.Kind.SAFE)
                })
                // Hidden features come back here too, with the same code.
                if (FeatureStore.lockHidesAi(this) || FeatureStore.lockHidesAiImage(this)) {
                    root.addView(NovaUi.body(this, "Locked features: the AI and/or AI wallpapers are hidden behind this code."))
                    root.addView(NovaUi.button(this, "Unhide locked features") {
                        if (FeatureStore.checkSafeCode(this, code.text.toString())) {
                            FeatureStore.setLockHidesAi(this, false)
                            FeatureStore.setLockHidesAiImage(this, false)
                            toast("Locked features are visible again.")
                            render()
                        } else toast("That code is not right.")
                    })
                }
            }
            Mode.MANAGE -> renderManage(root)
        }
        // The whole screen scrolls: on smaller phones the setup sections
        // below the fold (toggles, files, the lock button) were cut off.
        root.layoutParams = LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun renderManage(root: LinearLayout) {
        val locked = FeatureStore.safeLocked(this)
        root.addView(NovaUi.title(this, if (locked) "Safe Mode" else "Safe Mode setup"))
        root.addView(NovaUi.body(this,
            if (locked) "Locked. Only the ticked apps are visible. Leave with your code."
            else "Pick the apps allowed inside Safe Mode. Blank means no apps at all while locked. Then lock it."))
        // Locking is also right at the top, not only at the bottom.
        if (!locked) {
            root.addView(NovaUi.button(this, "Lock Safe Mode now") { setLockedAndGo(true) })
        }
        renderHideToggles(root)
        renderSearchBarSection(root)
        renderAppChooser(root)
        renderFilesSection(root)
        root.addView(NovaUi.button(this, "Change Safe Mode code") {
            Codes.change(this, Codes.Kind.SAFE)
        })
        if (!locked) {
            root.addView(NovaUi.button(this, "Lock Safe Mode") { setLockedAndGo(true) })
        } else {
            root.addView(NovaUi.body(this, "To leave, use the code screen (Safe button, top corner) or the unlock button below."))
            root.addView(NovaUi.button(this, "Unlock Safe Mode") { promptUnlock() })
        }
    }

    private fun renderHideToggles(root: LinearLayout) {
        val hideAi = CheckBox(this).apply {
            text = "Hide the AI behind the code"
            isChecked = FeatureStore.lockHidesAi(this@SafeModeActivity)
            setTextColor(NovaUi.primaryText(this@SafeModeActivity))
            setOnCheckedChangeListener { _, checked -> FeatureStore.setLockHidesAi(this@SafeModeActivity, checked) }
        }
        val hideImage = CheckBox(this).apply {
            text = "Hide AI wallpapers behind the code"
            isChecked = FeatureStore.lockHidesAiImage(this@SafeModeActivity)
            setTextColor(NovaUi.primaryText(this@SafeModeActivity))
            setOnCheckedChangeListener { _, checked -> FeatureStore.setLockHidesAiImage(this@SafeModeActivity, checked) }
        }
        root.addView(hideAi); root.addView(hideImage)
        // The feed is not part of Safe Mode unless it is allowed here.
        val allowFeed = CheckBox(this).apply {
            text = "Allow the feed inside Safe Mode"
            isChecked = FeatureStore.safeFeedEnabled(this@SafeModeActivity)
            setTextColor(NovaUi.primaryText(this@SafeModeActivity))
            setOnCheckedChangeListener { _, checked ->
                FeatureStore.setSafeFeedEnabled(this@SafeModeActivity, checked)
            }
        }
        root.addView(allowFeed)
        // The system Settings app behind the Safe code (on unless unticked):
        // opening Settings from the home screen or the status bar asks for
        // the code that leaves Safe Mode. A specific setting panel opened
        // directly still opens straight away.
        val lockSettings = CheckBox(this).apply {
            text = "Lock the Settings app behind the Safe code"
            isChecked = FeatureStore.safeLockSettings(this@SafeModeActivity)
            setTextColor(NovaUi.primaryText(this@SafeModeActivity))
            setOnCheckedChangeListener { _, checked ->
                FeatureStore.setSafeLockSettings(this@SafeModeActivity, checked)
                // Re-render so the accessibility warning above appears or
                // clears with the toggle.
                render()
            }
        }
        root.addView(lockSettings)
        root.addView(NovaUi.body(this,
            "With this on, tapping Settings while Safe Mode is locked asks for the Safe Mode code first — " +
                "every visit asks again. Once Settings is open, every setting inside works as usual."))
        // The status-bar route to Settings is only seen while Supernova's
        // accessibility service is on; without it that route stays open.
        if (FeatureStore.safeLockSettings(this@SafeModeActivity) &&
            (!com.supernova.launcher.SupernovaAccessibilityService.isEnabled(this@SafeModeActivity) ||
                !com.supernova.launcher.SupernovaAccessibilityService.isConnected())
        ) {
            root.addView(NovaUi.body(this,
                "Your Settings lock is on, but Supernova's accessibility service is not working, so the " +
                    "status-bar gear can still open Settings without the code. Turn Supernova off and on " +
                    "there to lock Settings around the whole phone.", 13f,
                NovaUi.primaryText(this@SafeModeActivity)))
            root.addView(NovaUi.button(this, "Open Accessibility settings") {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }.onFailure { toast("Could not open Accessibility settings.") }
            })
        }
    }

    // Where Safe Mode's search bar shows: home screen, drawer, or both.
    // At least one always stays on — typing the code into it is a way out.
    // The drawer bar is on by default, the home bar off.
    private fun renderSearchBarSection(root: LinearLayout) {
        root.addView(NovaUi.title(this, "Search bar in Safe Mode", 17f))
        root.addView(NovaUi.body(this,
            "Choose where the search bar shows while Safe Mode is locked. At least one must stay on."))
        val home = CheckBox(this).apply {
            text = "Home screen search bar"
            isChecked = FeatureStore.safeBarOnHome(this@SafeModeActivity)
            setTextColor(NovaUi.primaryText(this@SafeModeActivity))
        }
        val drawer = CheckBox(this).apply {
            text = "App drawer search bar"
            isChecked = FeatureStore.safeBarOnDrawer(this@SafeModeActivity)
            setTextColor(NovaUi.primaryText(this@SafeModeActivity))
        }
        home.setOnCheckedChangeListener { _, checked ->
            if (!checked && !drawer.isChecked) {
                toast("At least one search bar must stay on in Safe Mode.")
                home.isChecked = true
                return@setOnCheckedChangeListener
            }
            FeatureStore.setSafeBars(this@SafeModeActivity, checked, drawer.isChecked)
        }
        drawer.setOnCheckedChangeListener { _, checked ->
            if (!checked && !home.isChecked) {
                toast("At least one search bar must stay on in Safe Mode.")
                drawer.isChecked = true
                return@setOnCheckedChangeListener
            }
            FeatureStore.setSafeBars(this@SafeModeActivity, home.isChecked, checked)
        }
        root.addView(home)
        root.addView(drawer)
    }

    private fun renderAppChooser(root: LinearLayout) {
        val allowed = FeatureStore.safeAllowedApps(this).toMutableSet()
        root.addView(NovaUi.body(this, "${allowed.size} app(s) allowed. Scroll to choose."))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Part of the screen's one scroll now (no nested scroller): the
        // list simply flows with everything else on small phones.
        root.addView(list, LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        // Loading every app's icon on the UI thread froze this screen for
        // seconds on smaller phones; enumerate off-thread, then fill.
        list.addView(NovaUi.body(this, "Loading apps…"))
        lifecycleScope.launch(Dispatchers.IO) {
            val apps = loadChooserApps()
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                list.removeAllViews()
                val current = FeatureStore.safeAllowedApps(this@SafeModeActivity).toMutableSet()
                apps.forEach { app ->
                    val row = NovaUi.row(this@SafeModeActivity)
                    val icon = android.widget.ImageView(this@SafeModeActivity).apply {
                        setImageDrawable(app.icon)
                        layoutParams = LinearLayout.LayoutParams(
                            NovaUi.dp(this@SafeModeActivity, 36), NovaUi.dp(this@SafeModeActivity, 36)
                        )
                    }
                    val box = CheckBox(this@SafeModeActivity).apply {
                        text = app.label
                        isChecked = app.key in current
                        setTextColor(NovaUi.primaryText(this@SafeModeActivity))
                        // Saved at once: unticking an app takes it out of Safe Mode.
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) current.add(app.key) else current.remove(app.key)
                            FeatureStore.setSafeAllowedApps(this@SafeModeActivity, current)
                        }
                    }
                    row.addView(icon)
                    row.addView(box, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    list.addView(row)
                }
            }
        }
        root.addView(NovaUi.button(this, "Save allowed apps") {
            FeatureStore.setSafeAllowedApps(
                this, FeatureStore.safeAllowedApps(this)
            )
            toast("Saved. ${FeatureStore.safeAllowedApps(this).size} app(s) allowed in Safe Mode.")
        })
    }

    private fun renderFilesSection(root: LinearLayout) {
        root.addView(NovaUi.title(this, "Files inside Safe Mode", 17f))
        val safeFiles = FeatureStore.safeFilesDir(this).listFiles()?.filter { it.isFile }
            ?.sortedWith(com.supernova.launcher.data.LabelOrder.by { it.name }) ?: emptyList()
        root.addView(NovaUi.body(this,
            if (safeFiles.isEmpty()) "No files yet. Add the files the admin allows inside."
            else "${safeFiles.size} file(s) inside."))
        safeFiles.take(12).forEach { file ->
            val row = NovaUi.row(this)
            row.addView(NovaUi.body(this, file.name, 13f, NovaUi.primaryText(this)),
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(NovaUi.smallButton(this, "Remove") {
                file.delete()
                render()
            })
            root.addView(row)
        }
        root.addView(NovaUi.button(this, "Add files") { pickFiles.launch(arrayOf("*/*")) })
    }

    private fun promptUnlock() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val code = NovaUi.input(this, "Your code")
        code.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        column.addView(code)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Unlock") {
            if (FeatureStore.checkSafeCode(this, code.text.toString())) {
                dlg?.dismiss()
                setLockedAndGo(false)
            } else toast("That code is not right.")
        })
        dlg = NovaUi.dialog(this, "Enter your code to leave Safe Mode", column)
    }

    private data class ChooserApp(val key: String, val label: String, val icon: android.graphics.drawable.Drawable? = null)

    // Apps the admin may allow inside. Apps locked by the admin (the
    // restricted area) are not offered at all.
    private fun loadChooserApps(): List<ChooserApp> {
        val pm = packageManager
        val locked = FeatureStore.lockedApps(this)
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { resolve ->
                val info = resolve.activityInfo
                ChooserApp(
                    key = "0/${info.packageName}/${info.name}",
                    label = resolve.loadLabel(pm).toString(),
                    icon = runCatching { resolve.loadIcon(pm) }.getOrNull()
                )
            }
            .filter { it.key !in locked }
            .distinctBy { it.key }
            .sortedWith(com.supernova.launcher.data.LabelOrder.by { it.label })
    }

    private fun setLocked(locked: Boolean) {
        // Entering or leaving Safe Mode no longer flips the user's own
        // layout lock: it stays whatever they set it to, in or out of
        // Safe Mode. (Safe Mode's own restrictions — only allowed apps,
        // filtered pickers — apply either way.)
        FeatureStore.setSafeLocked(this, locked)
    }

    // Locking or leaving swaps in that mode's own layout (see the
    // repository), then goes home, so the other mode's layout never shows.
    private fun setLockedAndGo(locked: Boolean) {
        setLocked(locked)
        lifecycleScope.launch(Dispatchers.IO) {
            val repository = (application as SupernovaApp).graph.repository
            if (locked) {
                repository.enterSafeModel(FeatureStore.safeAllowedApps(this@SafeModeActivity))
            } else {
                repository.exitSafeModel()
            }
            withContext(Dispatchers.Main) { goHome() }
        }
    }

    private fun goHome() {
        val intent = Intent(this, LauncherActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("nova_safe_changed", true)
        startActivity(intent)
        finish()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_ACTION = "nova_safe_action"
        const val ACTION_MANAGE = "manage"
        const val ACTION_ENTER = "enter"
        // After the code, land in setup (the corner button's long-press).
        const val EXTRA_AFTER_MANAGE = "nova_safe_after_manage"

        // Entry helper used by the corner button and Settings: locked goes
        // to the code screen, unlocked goes straight to management.
        fun enterIntent(context: android.content.Context): Intent =
            Intent(context, SafeModeActivity::class.java)
                .putExtra(EXTRA_ACTION, if (FeatureStore.safeLocked(context)) ACTION_ENTER else ACTION_MANAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
