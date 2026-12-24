package com.supernova.launcher.features

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import com.supernova.launcher.SupernovaAccessibilityService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

// The phone-control agent, in the spirit of OpenPhoneUse: the model looks at
// the live screen (accessibility labels + screenshots), picks one small
// action, watches the result, and repeats. The user sees every step live,
// can stop it, and can drop in a new instruction while it runs.
object AgentControl {
    @Volatile var stopRequested: Boolean = false
    @Volatile var nextInstruction: String? = null
    // Set while the engine waits for the user's A-OK on a committal step.
    @Volatile var pendingConfirm: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    fun reset() {
        stopRequested = false
        nextInstruction = null
        pendingConfirm?.cancel()
        pendingConfirm = null
    }
}

object AgentEngine {

    data class StepUpdate(
        val status: String, val screenshot: Bitmap? = null, val done: Boolean = false,
        val summary: String = "", val confirmAction: String? = null
    )

    private val COMMITTAL = setOf(
        "call", "dial", "message",
        "launcher_remove_home", "launcher_delete_category", "launcher_hide_app",
        "launcher_set_setting", "download"
    )

    fun isCommittal(action: String): Boolean = action in COMMITTAL

    private const val MAX_STEPS = 24

    suspend fun runTask(
        context: Context,
        instruction: String,
        onStep: (StepUpdate) -> Unit
    ): Result<String> {
        val app = context.applicationContext
        AgentControl.reset()
        // Fast paths that need no screen reading at all.
        fastPath(app, instruction.trim())?.let { done ->
            onStep(StepUpdate(done, screenshotIfAny(), done = true, summary = done))
            return Result.success(done)
        }
        val confirmActions = runCatching {
            (app as com.supernova.launcher.SupernovaApp).graph.preferences.snapshot().aiConfirmActions
        }.getOrDefault(true)
        if (!SupernovaAccessibilityService.isConnected()) {
            val msg = "I need the accessibility service to drive the screen. " +
                "Turn on Strata in Settings > Accessibility, then ask again. " +
                "I can still open apps, call, message and search the web without it."
            onStep(StepUpdate(msg, screenshotIfAny(), done = true, summary = msg))
            return Result.failure(IllegalStateException(msg))
        }
        val provider = AiProvider.of(FeatureStore.providerId(app))
        val key = FeatureStore.apiKey(app, provider.name)
        if (provider.needsKey && key.isBlank()) {
            val msg = "Add a ${provider.label} API key in Providers first (or use Pollinations, free with no key)."
            onStep(StepUpdate(msg, null, done = true, summary = msg))
            return Result.failure(IllegalStateException(msg))
        }

        var goal = instruction
        var lastSay = "Starting."
        var doneChecks = 0
        var verifyingDone = false
        onStep(StepUpdate("Looking at the screen...", screenshotIfAny()))
        try {
            for (step in 1..MAX_STEPS) {
                currentCoroutineContext().ensureActive()
                if (AgentControl.stopRequested) {
                    val msg = "Stopped. $lastSay"
                    onStep(StepUpdate(msg, screenshotIfAny(), done = true, summary = msg))
                    return Result.success(msg)
                }
                AgentControl.nextInstruction?.let { extra ->
                    AgentControl.nextInstruction = null
                    goal = extra
                    onStep(StepUpdate("New instruction: $extra", screenshotIfAny()))
                }
                val plan = planNext(app, provider, key, goal, lastSay)
                val action = plan.optString("action")
                val arg = plan.optString("arg")
                val say = plan.optString("say").ifBlank { describe(action, arg) }
                lastSay = say
                if (confirmActions && isCommittal(action)) {
                    val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    AgentControl.pendingConfirm = gate
                    onStep(StepUpdate("Step $step: $say", screenshotIfAny(), confirmAction = say))
                    val approved = kotlinx.coroutines.withTimeoutOrNull(60_000L) { gate.await() } ?: false
                    AgentControl.pendingConfirm = null
                    if (!approved) {
                        lastSay = "Skipped (not confirmed): $say"
                        onStep(StepUpdate(lastSay, screenshotIfAny()))
                        delay(700)
                        continue
                    }
                    onStep(StepUpdate("Step $step: $say", screenshotIfAny()))
                } else {
                    onStep(StepUpdate("Step $step: $say", screenshotIfAny()))
                }
                when (action) {
                    "launcher_create_category", "launcher_add_to_category",
                    "launcher_remove_from_category", "launcher_delete_category",
                    "launcher_auto_categorize", "launcher_create_folder",
                    "launcher_add_home", "launcher_add_dock", "launcher_remove_home",
                    "launcher_hide_app", "launcher_show_app", "launcher_set_setting",
                    "launcher_set_avatar" -> {
                        lastSay = LauncherAgent.execute(app, action, arg, plan)
                    }
                    "done" -> {
                        // Never finish on the model's say-so alone: look at
                        // the screen once more and let it confirm (or carry
                        // on) before the task closes. A first "done" is a
                        // claim to verify, not an ending.
                        if (doneChecks == 0) {
                            doneChecks++
                            lastSay = "Checking the result on screen before finishing..."
                            onStep(StepUpdate(lastSay, screenshotIfAny()))
                            delay(900)
                            verifyingDone = true
                        } else {
                            val summary = plan.optString("summary").ifBlank { say }
                            onStep(StepUpdate(summary, screenshotIfAny(), done = true, summary = summary))
                            return Result.success(summary)
                        }
                    }
                    "open_app" -> openAppByName(app, arg)
                    "tap_text" -> SupernovaAccessibilityService.tapText(arg)
                    "tap_xy" -> {
                        val dm = app.resources.displayMetrics
                        SupernovaAccessibilityService.tapAt(
                            plan.optDouble("x", 0.5).toFloat() * dm.widthPixels,
                            plan.optDouble("y", 0.5).toFloat() * dm.heightPixels
                        )
                    }
                    "type" -> SupernovaAccessibilityService.typeText(arg)
                    "swipe" -> {
                        val dm = app.resources.displayMetrics
                        val cx = dm.widthPixels / 2f; val cy = dm.heightPixels / 2f
                        when (arg.lowercase()) {
                            "up" -> SupernovaAccessibilityService.swipe(cx, cy + 300, cx, cy - 400)
                            "down" -> SupernovaAccessibilityService.swipe(cx, cy - 300, cx, cy + 400)
                            "left" -> SupernovaAccessibilityService.swipe(cx + 300, cy, cx - 400, cy)
                            else -> SupernovaAccessibilityService.swipe(cx - 300, cy, cx + 400, cy)
                        }
                    }
                    "back" -> SupernovaAccessibilityService.goBack()
                    "home" -> SupernovaAccessibilityService.goHome()
                    "call", "dial" -> callTarget(app, arg)
                    "message" -> messageTarget(app, arg, plan.optString("text"))
                    "wait" -> delay(900)
                    "download" -> {
                        val name = NovaMedia.saveUrlToDownloads(app, arg.trim())
                        if (name != null) "Downloaded $name to Download/Strata" else "Download failed"
                    }
                    else -> delay(600)
                }
                delay(1100)
                // A verifying "done" already reported its status above; the
                // trailing step update would only repeat the stale say.
                if (verifyingDone) {
                    verifyingDone = false
                } else {
                    onStep(StepUpdate(say, screenshotIfAny()))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = "The agent stopped: ${e.message ?: "something went wrong"}"
            onStep(StepUpdate(msg, screenshotIfAny(), done = true, summary = msg))
            return Result.failure(e)
        }
        val msg = "I ran out of steps. Last state: $lastSay. Tell me the next instruction and I will continue."
        onStep(StepUpdate(msg, screenshotIfAny(), done = true, summary = msg))
        return Result.success(msg)
    }

    private suspend fun planNext(
        context: Context,
        provider: AiProvider,
        key: String,
        goal: String,
        lastSay: String
    ): JSONObject {
        val screen = SupernovaAccessibilityService.visibleTexts(50).joinToString("; ")
        val pkg = SupernovaAccessibilityService.currentPackage().orEmpty()
        val appName = FeatureStore.aiName(context).ifBlank { "Strata" }
        val system = """
            You are $appName running a phone-control agent. Reply with ONE JSON object only, no prose, no markdown:
            {"action":"open_app|tap_text|tap_xy|type|swipe|back|home|call|message|wait|launcher_create_category|launcher_add_to_category|launcher_remove_from_category|launcher_delete_category|launcher_auto_categorize|launcher_create_folder|launcher_add_home|launcher_add_dock|launcher_remove_home|launcher_hide_app|launcher_show_app|launcher_set_setting|launcher_set_avatar|download|done","arg":"text for the action","x":0.5,"y":0.5,"text":"message body for message action","say":"short status for the user","summary":"final summary if done"}
            Rules: open_app arg is the app name. tap_text arg is visible label text to tap. type arg is the text to type into the focused field. swipe arg is up/down/left/right. call arg is a phone number or contact name. message arg is a phone number or contact name and text is the message. download arg is a file URL to save into Download/Strata. Launcher customization: launcher_create_category arg is the category name. launcher_add_to_category / launcher_remove_from_category arg is "Category|App1,App2". launcher_delete_category arg is the category name. launcher_auto_categorize sorts every app into categories by what it is. launcher_create_folder arg is "FolderName|App1,App2" and puts that folder on the home screen. launcher_add_home arg is an app name. launcher_add_dock arg is "AppName" or "AppName|slot". launcher_remove_home arg is an app name. launcher_hide_app / launcher_show_app arg is an app name. launcher_set_avatar arg describes the wanted avatar (e.g. robot, ghost, spark, orb, with a colour word like pink robot) and plan name may carry a new name for the assistant; for a designed DiceBear avatar, arg may instead be a JSON config like {"style":"pixel-art","seed":"Strata","options":{"backgroundColor":"60a5fa"}} with a DiceBear style (adventurer, big-smile, bottts, dylan, fun-emoji, lorelei, micah, miniavs, notionists, open-peeps, personas, pixel-art, avataaars, thumbs) and only options that style supports (backgroundColor hex without #, eyes, hair, hairColor, skinColor, glasses, radius). launcher_set_setting arg is "key=value" with keys theme (dark/light/system), grid_cols, grid_rows, icon_scale, dock_count, drawer_columns, show_labels (true/false), accent_color, drawer_tab_content (label/icon/label_and_icon), icon_shape. done ONLY when the goal is fully achieved and the screen in front of you shows it achieved: if the goal has several parts, every part must be visibly done; if you have not yet seen the result of your last action, use wait (or another small action) and look again instead of done. Never done as a first reply unless the goal is already visibly complete. Never use emojis.
        """.trimIndent()
        val prompt = buildString {
            append("Goal: ").append(goal).append("\n")
            append("Previous step status: ").append(lastSay).append("\n")
            append("Foreground app: ").append(pkg).append("\n")
            append("Visible on screen: ").append(screen.ifBlank { "(nothing readable)" })
        }
        val raw = AiClient.chat(context, provider, key, FeatureStore.model(context), system, listOf(AiMessage("user", prompt)))
            .getOrElse { throw it }
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) {
            // Not a plan at all: wait and look again rather than finishing
            // the task on a reply nobody acted on.
            return JSONObject()
                .put("action", "wait")
                .put("say", "That reply wasn't a usable plan; looking at the screen again.")
        }
        return runCatching { JSONObject(raw.substring(start, end + 1)) }
            .getOrDefault(
                JSONObject()
                    .put("action", "wait")
                    .put("say", "That reply wasn't a usable plan; looking at the screen again.")
            )
    }

    private fun describe(action: String, arg: String): String = when (action) {
        "open_app" -> "Opening $arg"
        "tap_text" -> "Tapping \"$arg\""
        "type" -> "Typing: $arg"
        "call", "dial" -> "Calling $arg"
        "message" -> "Messaging $arg"
        "back" -> "Going back"
        "home" -> "Going home"
        "wait" -> "Waiting"
        "download" -> "Downloading the file"
        else -> action
    }

    // Direct intents for the common asks, so no round trip is wasted.
    private fun fastPath(context: Context, text: String): String? {
        val lower = text.lowercase()
        val callPrefix = listOf("call ", "phone ", "dial ")
        callPrefix.firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val target = text.substring(prefix.length).trim()
            callTarget(context, target)
            return "Calling $target."
        }
        val screenPrefix = listOf("take a screenshot", "screenshot")
        if (screenPrefix.any { lower.startsWith(it) }) {
            return "Screenshot taken below. You can save it from the gallery button in the AI screen."
        }
        return null
    }

    fun openAppByName(context: Context, name: String): Boolean {
        val query = name.trim().lowercase()
        if (query.isEmpty()) return false
        val pm = context.packageManager
        val candidates = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val match = candidates.firstOrNull {
            it.loadLabel(pm).toString().lowercase() == query
        } ?: candidates.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(query)
        } ?: candidates.firstOrNull {
            it.activityInfo.packageName.equals(query, true)
        } ?: return false
        // Locked apps stay locked for the agent too: never open one,
        // whatever profile the lock was placed under.
        val pkg = match.activityInfo.packageName
        val key = "0/$pkg/${match.activityInfo.name}"
        if (FeatureStore.isAppLocked(context, key) ||
            pkg in FeatureStore.lockedPackages(context)
        ) {
            return false
        }
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(android.content.ComponentName(match.activityInfo.packageName, match.activityInfo.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    private fun resolveNumber(context: Context, target: String): String {
        val digits = target.filter { it.isDigit() || it == '+' }
        if (digits.length >= 3 && target.all { it.isDigit() || it == '+' || it == ' ' || it == '-' }) return digits
        val found = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$target%"), null
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        return found ?: target
    }

    private fun callTarget(context: Context, target: String): Boolean {
        val number = resolveNumber(context, target)
        val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess ||
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
    }

    private fun messageTarget(context: Context, target: String, body: String): Boolean {
        val number = resolveNumber(context, target)
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number"))
            .putExtra("sms_body", body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    private suspend fun screenshotIfAny(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (!SupernovaAccessibilityService.isConnected()) return null
        return suspendCancellableCoroutine { cont ->
            SupernovaAccessibilityService.takeScreenshot { bmp ->
                if (cont.isActive) cont.resume(bmp)
            }
        }
    }
}
