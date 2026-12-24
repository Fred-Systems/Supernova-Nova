package com.supernova.launcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import java.util.concurrent.Executors

// Optional service: the only way for a third-party launcher to lock the
// screen on API 28+ without Device Admin. Nothing else depends on it, and
// gestures bound to lock fall back to prompting the user to enable it.
//
// The Strata agent also drives the phone through this service when the user
// turns it on in Accessibility settings: read the visible labels, tap,
// type, swipe and take screenshots, so the user can watch it work live.
class SupernovaAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // Window content + gestures are what the agent needs; the lock
        // actions above keep working with them enabled.
        runCatching {
            serviceInfo = serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
        }
    }

    // ---- Keyboard shortcuts (physical keys) -----------------------------------
    // The service asks for key events; the shared engine counts and runs
    // them (the launcher's own key dispatch uses the same engine, so a
    // bound key works on the home screen with or without this service).

    override fun onKeyEvent(event: android.view.KeyEvent): Boolean =
        runCatching {
            com.supernova.launcher.features.KeyShortcutEngine.onKeyEvent(this, event)
        }.getOrDefault(false)

    fun performShortcutAction(block: (AccessibilityService) -> Boolean) {
        runCatching { block(this) }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent): Boolean {
        // The system unbinds (and reports "not working") when it drops
        // us: never let isConnected() keep claiming a dead service, or
        // the Safe Mode setup warning stays silent while the Settings
        // lock is really off.
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    // App limits (Strata): when a limited app comes to the front outside its
    // allowance, return home right away. Checked on package changes only,
    // with notifications rate-limited per package.
    private var limitLastPackage: String? = null
    private var gateLaunchedAt = 0L
    private var limitLastNotifyAt = 0L
    private val limitNotifiedAt = HashMap<String, Long>()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Never let an event kill the service: the system marks a service
        // that dies in here as "not working" and unbinds it, which also
        // silently drops the Safe Mode Settings lock on the status-bar
        // route. Everything below is best-effort.
        runCatching { onAccessibilityEventInner(event) }.onFailure {
            runCatching { com.supernova.launcher.Diagnostics.caught("accessibility event", it) }
        }
    }

    private fun onAccessibilityEventInner(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) return
        val pkg = event.packageName?.toString() ?: return
        // Leaving Settings for any other app ends the visit: the next
        // entry inside Safe Mode asks for the code again.
        val isSettingsPkg = pkg == "com.android.settings" || pkg.endsWith(".settings")
        if (!isSettingsPkg && pkg != packageName &&
            com.supernova.launcher.features.FeatureStore.settingsUnlockedActive(this)
        ) {
            com.supernova.launcher.features.FeatureStore.clearSettingsUnlock(this)
        }
        if (pkg == packageName || pkg == "com.android.systemui") return
        // The Settings lock, for the routes the launcher cannot see (the
        // status bar, another launcher): the Settings app's main screen asks
        // for a code - Safe Mode's own inside Safe Mode, the restricted one
        // outside it (the restricted area's Options) - and a specific
        // settings panel (any other activity) opens straight away.
        val cls = event.className?.toString().orEmpty()
        val simpleName = cls.substringAfterLast('.')
        val isSettingsHome = simpleName == "Settings" || simpleName == "SettingsActivity" ||
            cls.contains("SettingsHomepageActivity")
        if ((pkg == "com.android.settings" || pkg.endsWith(".settings")) && isSettingsHome &&
            com.supernova.launcher.features.SafeSettingsGateActivity.shouldGate(this)
        ) {
            // One gate at a time: Settings keeps reporting its window
            // behind the gate, and stacking gates would queue them.
            val nowGate = System.currentTimeMillis()
            if (nowGate - gateLaunchedAt > 3000) {
                gateLaunchedAt = nowGate
                runCatching {
                    startActivity(
                        com.supernova.launcher.features.SafeSettingsGateActivity.gateIntent(this)
                    )
                }
            }
            return
        }
        if (pkg == limitLastPackage) return
        limitLastPackage = pkg
        val now = System.currentTimeMillis()
        if (now - limitLastNotifyAt < 800) return
        limitLastNotifyAt = now
        val limit = runCatching {
            com.supernova.launcher.features.AppLimits.blockingNow(this, "", pkg)
        }.getOrNull() ?: return
        performGlobalAction(GLOBAL_ACTION_HOME)
        if (limit.notifyOnBlock) {
            val last = limitNotifiedAt[pkg] ?: 0L
            if (now - last > 10 * 60_000L) {
                limitNotifiedAt[pkg] = now
                com.supernova.launcher.features.FeatureStore.notifyAi(
                    this, limit.label, "This app has limits right now."
                )
            }
        }
    }

    override fun onInterrupt() = Unit

    companion object {
        @Volatile
        private var instance: SupernovaAccessibilityService? = null

        private val mainHandler = Handler(Looper.getMainLooper())
        private val shotExecutor = Executors.newSingleThreadExecutor()

        // Switched on in the system's accessibility settings; the service
        // may not be connected yet even so.
        fun isEnabled(context: android.content.Context): Boolean {
            val flat = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            return flat.split(':').any {
                android.content.ComponentName.unflattenFromString(it)?.packageName == context.packageName
            }
        }

        fun isConnected(): Boolean = instance != null

        fun instanceOrNull(): SupernovaAccessibilityService? = instance

        fun lockScreen(): Boolean = perform(GLOBAL_ACTION_LOCK_SCREEN)

        fun showRecents(): Boolean = perform(GLOBAL_ACTION_RECENTS)

        fun showQuickSettings(): Boolean = perform(GLOBAL_ACTION_QUICK_SETTINGS)

        fun goHome(): Boolean = perform(GLOBAL_ACTION_HOME)

        fun goBack(): Boolean = perform(GLOBAL_ACTION_BACK)

        private fun perform(action: Int): Boolean {
            val service = instance ?: return false
            return service.performGlobalAction(action)
        }

        // The package in front, and the labels it shows (capped), for the
        // agent's next-planning step and for the chat's "what is on screen".
        fun currentPackage(): String? = instance?.rootInActiveWindow?.packageName?.toString()

        fun visibleTexts(limit: Int = 60): List<String> {
            val service = instance ?: return emptyList()
            val root = service.rootInActiveWindow ?: return emptyList()
            val out = mutableListOf<String>()
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var seen = 0
            while (queue.isNotEmpty() && out.size < limit && seen < 400) {
                val node = queue.removeFirst()
                seen++
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val label = text.ifBlank { desc }
                if (label.isNotBlank() && out.none { it == label }) out.add(label)
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let(queue::addLast)
                }
            }
            return out
        }

        fun tapText(contains: String): Boolean {
            val service = instance ?: return false
            val root = service.rootInActiveWindow ?: return false
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var seen = 0
            val needle = contains.lowercase()
            while (queue.isNotEmpty() && seen < 400) {
                val node = queue.removeFirst()
                seen++
                val hay = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                    .joinToString(" ").lowercase()
                if (needle.isNotBlank() && hay.contains(needle)) {
                    var target: AccessibilityNodeInfo? = node
                    var hops = 0
                    while (target != null && hops < 6) {
                        if (target.isClickable) {
                            val r = Rect()
                            target.getBoundsInScreen(r)
                            if (r.width() > 0 && r.height() > 0) {
                                return tapAt(r.exactCenterX(), r.exactCenterY())
                            }
                            return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        }
                        target = target.parent
                        hops++
                    }
                    val r = Rect(); node.getBoundsInScreen(r)
                    if (r.width() > 0 && r.height() > 0) return tapAt(r.exactCenterX(), r.exactCenterY())
                    return false
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
            }
            return false
        }

        fun tapAt(x: Float, y: Float): Boolean {
            val service = instance ?: return false
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                .build()
            return service.dispatchGesture(gesture, null, null)
        }

        fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 350): Boolean {
            val service = instance ?: return false
            val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                .build()
            return service.dispatchGesture(gesture, null, null)
        }

        // Type into the focused field, or the first editable field found.
        fun typeText(text: String): Boolean {
            val service = instance ?: return false
            val root = service.rootInActiveWindow ?: return false
            fun search(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
                if (depth > 30) return null
                if (node.isEditable && (node.isFocused || node.isVisibleToUser)) return node
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    search(child, depth + 1)?.let { return it }
                }
                return null
            }
            val field = search(root, 0) ?: return false
            val args = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }

        // Screenshot of the default display (API 30+), delivered on main.
        @RequiresApi(Build.VERSION_CODES.R)
        fun takeScreenshot(callback: (Bitmap?) -> Unit) {
            val service = instance ?: run { callback(null); return }
            runCatching {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY, shotExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(info: AccessibilityService.ScreenshotResult) {
                            val bitmap = try {
                                val buffer = info.hardwareBuffer
                                val bmp = Bitmap.wrapHardwareBuffer(buffer, info.colorSpace)
                                val copy = bmp?.copy(Bitmap.Config.ARGB_8888, false)
                                buffer.close()
                                copy ?: bmp
                            } catch (e: Exception) {
                                null
                            }
                            mainHandler.post { callback(bitmap) }
                        }
                        override fun onFailure(errorCode: Int) {
                            mainHandler.post { callback(null) }
                        }
                    }
                )
            }.onFailure { callback(null) }
        }
    }
}
