package com.supernova.launcher.features

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

// The phone Settings app, asked for by a code: while Safe Mode is locked
// (and the setup option is on), or in regular mode when the restricted
// area's "Lock Settings" option is on. Opening Settings - from the home
// screen, the status bar, or any other launcher (the accessibility service
// watches for it) - lands here first. A correct code opens Settings for that
// visit only: leaving Settings clears the unlock, so coming back asks again.
// A specific settings panel opened directly (a tile or shortcut to one
// setting) is not gated.
class SafeSettingsGateActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val safe = FeatureStore.safeLocked(this)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Settings are locked"))
        root.addView(NovaUi.body(this,
            if (safe) {
                "Settings are locked by admin due to kashris. " +
                    "Please contact the admin to unlock with the Safe Mode code."
            } else {
                "Settings are locked by the restricted-apps code."
            }))
        root.addView(NovaUi.body(this,
            if (safe) {
                "Every visit to Settings inside Safe Mode asks for the code again. " +
                    "Once it is open, every setting inside works as usual."
            } else {
                "Every visit to Settings asks for the restricted code again. " +
                    "Once it is open, every setting inside works as usual."
            }))
        val code = NovaUi.input(this, if (safe) "Safe Mode code" else "Restricted code").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(code)
        root.addView(NovaUi.button(this, "Open Settings") {
            // The Safe code inside Safe Mode, the restricted one outside -
            // never the other way round.
            val ok = if (safe) {
                FeatureStore.checkSafeCode(this, code.text.toString())
            } else {
                FeatureStore.checkAdminCode(this, code.text.toString())
            }
            if (ok) {
                FeatureStore.markSettingsUnlocked(this)
                runCatching {
                    startActivity(
                        Intent(Settings.ACTION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                finish()
            } else {
                toast("That code is not right.")
            }
        })
        root.addView(NovaUi.smallButton(this, "Cancel") { goHome() })
        setContentView(root)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        goHome()
    }

    private fun goHome() {
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        finish()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        // Settings asks for a code: Safe Mode's own lock inside Safe Mode,
        // the restricted area's lock outside it. One visit unlock serves both
        // (it clears when Settings is left).
        fun shouldGate(context: android.content.Context): Boolean {
            if (FeatureStore.settingsUnlockedActive(context)) return false
            return if (FeatureStore.safeLocked(context)) {
                FeatureStore.safeLockSettings(context)
            } else {
                FeatureStore.settingsLockedUnderCode(context)
            }
        }

        fun gateIntent(context: android.content.Context): Intent =
            Intent(context, SafeSettingsGateActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
