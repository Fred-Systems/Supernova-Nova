package com.supernova.launcher.features

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.supernova.launcher.LauncherActivity
import com.supernova.launcher.SupernovaAccessibilityService

// Physical-key shortcuts, run from two doors so a bound key works whether
// or not the accessibility service is the one that saw it: the service's
// key filter (system-wide) and the launcher's own key dispatch (on the
// home screen, even before a search field can type the key). One shared
// state in this process, so a key is never counted twice.
object KeyShortcutEngine {

    private val handler = Handler(Looper.getMainLooper())
    private val pressCounts = HashMap<Int, Int>()
    private val pressTimers = HashMap<Int, Runnable>()
    private val heldKeys = HashSet<Int>()
    private val holdTimers = HashMap<Int, Runnable>()

    fun onKeyEvent(context: Context, event: KeyEvent): Boolean {
        val bindings = runCatching { FeatureStore.keyBindings(context) }
            .getOrDefault(emptyList())
        if (bindings.isEmpty()) return false
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down && event.repeatCount > 0) {
            return bindings.any { it.keyCode == code || it.secondKeyCode == code }
        }
        val matched = bindings.filter { it.keyCode == code || it.secondKeyCode == code }
        if (matched.isEmpty()) return false
        if (down) heldKeys += code else heldKeys -= code

        var consumed = false
        matched.forEach { binding ->
            when (binding.mode) {
                "CHORD" -> {
                    consumed = true
                    if (binding.secondKeyCode in heldKeys && binding.keyCode in heldKeys) {
                        runKeyAction(context, binding)
                    }
                }
                "HOLD" -> {
                    consumed = true
                    if (down) {
                        cancelHold(binding.id.hashCode())
                        val timer = Runnable {
                            holdTimers.remove(binding.id.hashCode())
                            runKeyAction(context.applicationContext, binding)
                        }
                        holdTimers[binding.id.hashCode()] = timer
                        handler.postDelayed(timer, binding.holdMs.toLong())
                    } else {
                        cancelHold(binding.id.hashCode())
                    }
                }
                "DOUBLE", "TRIPLE" -> {
                    consumed = true
                    if (down) {
                        val wanted = if (binding.mode == "DOUBLE") 2 else 3
                        val count = (pressCounts[binding.id.hashCode()] ?: 0) + 1
                        pressCounts[binding.id.hashCode()] = count
                        pressTimers.remove(binding.id.hashCode())?.let { handler.removeCallbacks(it) }
                        if (count >= wanted) {
                            pressCounts.remove(binding.id.hashCode())
                            runKeyAction(context, binding)
                        } else {
                            val timer = Runnable {
                                pressTimers.remove(binding.id.hashCode())
                                pressCounts.remove(binding.id.hashCode())
                                runKeyAction(context.applicationContext, binding)
                            }
                            pressTimers[binding.id.hashCode()] = timer
                            handler.postDelayed(timer, 450)
                        }
                    }
                }
                else -> { // SINGLE
                    consumed = true
                    if (down) runKeyAction(context, binding)
                }
            }
        }
        return consumed
    }

    private fun cancelHold(key: Int) {
        holdTimers.remove(key)?.let { handler.removeCallbacks(it) }
    }

    // "pkg/cls" as stored may carry a relative class (".MainActivity" or a
    // bare name); expand it, or the launch silently finds nothing.
    fun expandClass(pkg: String, cls: String): String = when {
        cls.isBlank() -> cls
        cls.startsWith(".") -> pkg + cls
        '.' !in cls -> "$pkg.$cls"
        else -> cls
    }

    fun runKeyAction(context: Context, binding: FeatureStore.KeyBinding) {
        val appContext = context.applicationContext
        val svc = SupernovaAccessibilityService.instanceOrNull()
        fun global(action: Int) {
            if (svc != null) runCatching { svc.performGlobalAction(action) }
        }
        runCatching {
            when (binding.action) {
                "LOCK_SCREEN" -> global(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
                )
                "RECENTS" -> global(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
                )
                "EXPAND_NOTIFICATIONS" -> global(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                )
                "QUICK_SETTINGS" -> global(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                )
                "HOME" -> global(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                )
                "BACK" -> global(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                )
                "OPEN_SETTINGS" -> appContext.startActivity(
                    Intent(android.provider.Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                "ASSISTANT" -> appContext.startActivity(
                    Intent(appContext, AiActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                "OPEN_DRAWER", "OPEN_SEARCH", "OPEN_FEED", "DEFAULT_PAGE" -> appContext.startActivity(
                    Intent(appContext, LauncherActivity::class.java)
                        .putExtra("nova_key_action", binding.action)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
                "LAUNCH_APP" -> {
                    val pkg = binding.payload.substringBefore('/')
                    val cls = expandClass(pkg, binding.payload.substringAfter('/', ""))
                    if (pkg.isNotBlank() && cls.isNotBlank() &&
                        !FeatureStore.isAppLocked(appContext, "0/$pkg/$cls") &&
                        !FeatureStore.isAppLocked(appContext, "0/$pkg/${binding.payload.substringAfter('/', "")}")
                    ) {
                        appContext.startActivity(
                            Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_LAUNCHER)
                                .setComponent(ComponentName(pkg, cls))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
                else -> Unit
            }
        }
    }
}
