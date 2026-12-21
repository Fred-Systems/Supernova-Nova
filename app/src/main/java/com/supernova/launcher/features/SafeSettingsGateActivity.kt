package com.supernova.launcher.features

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

// The phone Settings app, asked for by its Safe Mode code: while Safe Mode
// is locked (and the setup option is on), opening Settings — from the home
// screen or the status bar — lands here first. A correct code opens
// Settings for that visit only: leaving Settings clears the unlock, so
// coming back inside Safe Mode asks again. A specific settings panel
// opened directly (a tile or shortcut to one setting) is not gated.
class SafeSettingsGateActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Settings are locked"))
        root.addView(NovaUi.body(this,
            "Settings are locked by admin due to kashris. " +
                "Please contact the admin to unlock with the Safe Mode code."))
        root.addView(NovaUi.body(this,
            "Every visit to Settings inside Safe Mode asks for the code again. " +
                "Once it is open, every setting inside works as usual."))
        val code = NovaUi.input(this, "Safe Mode code").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(code)
        root.addView(NovaUi.button(this, "Open Settings") {
            if (FeatureStore.checkSafeCode(this, code.text.toString())) {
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
        fun shouldGate(context: android.content.Context): Boolean =
            FeatureStore.safeLocked(context) &&
                FeatureStore.safeLockSettings(context) &&
                !FeatureStore.settingsUnlockedActive(context)

        fun gateIntent(context: android.content.Context): Intent =
            Intent(context, SafeSettingsGateActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
