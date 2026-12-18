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
// The Nova agent also drives the phone through this service when the user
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
    // The service asks for key events; a bound key's press is consumed and
    // its action runs: taps counted for double/triple, a timer for hold, and
    // a held pair for a chord.

    private val keysHandler = Handler(Looper.getMainLooper())
    private val pressCounts = HashMap<Int, Int>()
    private val pressTimers = HashMap<Int, Runnable>()
    private val heldKeys = HashSet<Int>()
    private val holdTimers = HashMap<Int, Runnable>()

    override fun onKeyEvent(event: android.view.KeyEvent): Boolean {
        val bindings = runCatching { com.supernova.launcher.features.FeatureStore.keyBindings(this) }
            .getOrDefault(emptyList())
        if (bindings.isEmpty()) return false
        val code = event.keyCode
        val down = event.action == android.view.KeyEvent.ACTION_DOWN
        if (down && event.repeatCount > 0) {
            // Auto-repeat: still held, not a new press.
            return bindings.any { it.keyCode == code || it.secondKeyCode == code }
        }
        val matched = bindings.filter { it.keyCode == code || it.secondKeyCode == code }
        if (matched.isEmpty()) return false
        if (down) heldKeys += code else heldKeys -= code

        var consumed = false
        matched.forEach { binding ->
            when (binding.mode) {
                "CHORD" -> {
                    if (binding.secondKeyCode in heldKeys && binding.keyCode in heldKeys) {
                        consumed = true
                        runKeyAction(binding)
                    } else if (down || !down) {
                        consumed = true
                    }
                }
                "HOLD" -> {
                    consumed = true
                    if (down) {
                        cancelHold(binding.id.hashCode())
                        val timer = Runnable {
                            holdTimers.remove(binding.id.hashCode())
                            runKeyAction(binding)
                        }
                        holdTimers[binding.id.hashCode()] = timer
                        keysHandler.postDelayed(timer, binding.holdMs.toLong())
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
                        pressTimers.remove(binding.id.hashCode())?.let { keysHandler.removeCallbacks(it) }
                        if (count >= wanted) {
                            pressCounts.remove(binding.id.hashCode())
                            runKeyAction(binding)
                        } else {
                            val timer = Runnable {
                                pressTimers.remove(binding.id.hashCode())
                                pressCounts.remove(binding.id.hashCode())
                                runKeyAction(binding)
                            }
                            pressTimers[binding.id.hashCode()] = timer
                            keysHandler.postDelayed(timer, 450)
                        }
                    }
                }
                else -> { // SINGLE
                    consumed = true
                    if (down) runKeyAction(binding)
                }
            }
        }
        return consumed
    }

    private fun cancelHold(key: Int) {
        holdTimers.remove(key)?.let { keysHandler.removeCallbacks(it) }
    }

    private fun runKeyAction(binding: com.supernova.launcher.features.FeatureStore.KeyBinding) {
        runCatching {
            when (binding.action) {
                "LOCK_SCREEN" -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                "RECENTS" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "EXPAND_NOTIFICATIONS" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "QUICK_SETTINGS" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "OPEN_SETTINGS" -> startActivity(
                    Intent(android.provider.Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                "ASSISTANT" -> startActivity(
                    Intent(this, com.supernova.launcher.features.AiActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                "OPEN_DRAWER", "OPEN_SEARCH", "OPEN_FEED", "DEFAULT_PAGE" -> startActivity(
                    Intent(this, LauncherActivity::class.java)
                        .putExtra("nova_key_action", binding.action)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
                "LAUNCH_APP" -> {
                    val parts = binding.payload.split('/')
                    val pkg = parts.getOrNull(0).orEmpty()
                    val cls = parts.getOrNull(1).orEmpty()
                    if (pkg.isNotBlank() && cls.isNotBlank()) {
                        startActivity(
                            Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_LAUNCHER)
                                .setComponent(android.content.ComponentName(pkg, cls))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    // App limits (Nova): when a limited app comes to the front outside its
    // allowance, return home right away. Checked on package changes only,
    // with notifications rate-limited per package.
    private var limitLastPackage: String? = null
    private var limitLastNotifyAt = 0L
    private val limitNotifiedAt = HashMap<String, Long>()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") return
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
