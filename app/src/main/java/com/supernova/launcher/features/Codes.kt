package com.supernova.launcher.features

import android.content.Context
import android.widget.LinearLayout
import android.widget.Toast

// Changing the codes that guard the restricted area (admin) and Safe Mode:
// the current code, then a new one twice. Offered inside each area and from
// Supernova settings.
object Codes {

    enum class Kind(val title: String) {
        ADMIN("Restricted area code"),
        SAFE("Safe Mode code")
    }

    fun hasCode(context: Context, kind: Kind): Boolean = when (kind) {
        Kind.ADMIN -> FeatureStore.adminHasCode(context)
        Kind.SAFE -> FeatureStore.safeHasCode(context)
    }

    private fun check(context: Context, kind: Kind, code: String): Boolean = when (kind) {
        Kind.ADMIN -> FeatureStore.checkAdminCode(context, code)
        Kind.SAFE -> FeatureStore.checkSafeCode(context, code)
    }

    private fun set(context: Context, kind: Kind, code: String) = when (kind) {
        Kind.ADMIN -> FeatureStore.setAdminCode(context, code)
        Kind.SAFE -> FeatureStore.setSafeCode(context, code)
    }

    private fun passwordField(context: Context, hint: String) =
        NovaUi.input(context, hint).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

    // Opens the change dialog. onDone(true) runs once the code is changed.
    fun change(context: Context, kind: Kind, onDone: (Boolean) -> Unit = {}) {
        val creating = !hasCode(context, kind)
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            NovaUi.body(
                context,
                if (creating) {
                    buildString {
                        append("Create the ${kind.title.lowercase()} that guards this area. Use at least 4 characters.")
                        if (kind == Kind.ADMIN) {
                            append("\n\nYou can hide the restricted area from Settings (a toggle there, once this code exists) and open it any time by typing this code into the search bar — or into widget search, which then shows the restricted apps' widgets. Inside the restricted area, its Options hold its settings.")
                        }
                    }
                } else {
                    "Enter the current ${kind.title.lowercase()}, then the new one twice."
                }
            )
        )
        val old = if (creating) null else passwordField(context, "Current code")
        val first = passwordField(context, "New code (at least 4 characters)")
        val second = passwordField(context, "New code again")
        old?.let { column.addView(it) }
        column.addView(first)
        column.addView(second)
        var dialog: android.app.Dialog? = null
        val submitButton = NovaUi.button(context, if (creating) "Create code" else "Change code") {
            runCatching {
                val oldText = old?.text?.toString().orEmpty()
                val a = first.text?.toString().orEmpty()
                val b = second.text?.toString().orEmpty()
                when {
                    !creating && !check(context, kind, oldText) -> toast(context, "The current code is not right.")
                    a.length < 4 -> toast(context, "Use at least 4 characters.")
                    a != b -> toast(context, "The new codes do not match.")
                    else -> {
                        set(context, kind, a)
                        toast(context, "Code changed.")
                        dialog?.dismiss()
                        onDone(true)
                    }
                }
            }.onFailure {
                toast(context, "Could not change the code: ${it.message ?: "unknown error"}")
            }
        }
        column.addView(submitButton)
        // The keyboard's Next/Done walks the fields instead of trapping
        // the user behind the keyboard: Next focuses the field below,
        // Done on the last one submits.
        fun chain(field: android.widget.EditText, next: android.widget.EditText?) {
            field.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
            field.setOnEditorActionListener { _, actionId, _ ->
                when (actionId) {
                    android.view.inputmethod.EditorInfo.IME_ACTION_NEXT,
                    android.view.inputmethod.EditorInfo.IME_ACTION_DONE -> {
                        if (next != null) {
                            next.requestFocus()
                            next.setSelection(next.text?.length ?: 0)
                        } else {
                            submitButton.performClick()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        old?.let { chain(it, first) }
        chain(first, second)
        chain(second, null)
        dialog = NovaUi.dialog(context, "Change ${kind.title.lowercase()}", column)
        // Both fields stay visible above the keyboard: the window resizes
        // for the IME instead of covering the confirm field.
        dialog?.window?.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        first.post { first.requestFocus() }
    }

    private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}
