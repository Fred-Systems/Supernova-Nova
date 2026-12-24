package com.supernova.launcher.features

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The assistant's brain: builds the system prompt from SOUL.md + memory,
// answers in chat (in the app scope, so leaving the chat does not cancel it;
// a reply that lands while the user is elsewhere arrives as a notification),
// and quietly learns durable facts in personalized mode.
object AiEngine {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    @Volatile var activeChatId: String? = null
    @Volatile var chatVisible: Boolean = false

    fun systemPrompt(context: Context, personalized: Boolean): String {
        val name = FeatureStore.aiName(context).ifBlank { "Strata" }
        val sb = StringBuilder()
        sb.append("You are ").append(name)
            .append(", the built-in assistant of Strata Launcher " +
                "(package com.fredsystems.strata) on this Android phone. " +
                "You live natively inside Strata Launcher: its home screen, " +
                "app drawer, Safe Mode, widgets and settings are yours to " +
                "inspect and control when the user asks, and your own " +
                "package is com.fredsystems.strata.\n\n")
        sb.append(FeatureStore.soul(context)).append("\n\n")
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm", Locale.getDefault()).format(Date())
        sb.append("Right now it is ").append(now).append(" (device local time).\n")
        if (personalized) {
            val memory = FeatureStore.memory(context)
            if (memory.isNotEmpty()) {
                sb.append("\nWhat you remember about the user (your long-term memory; use it naturally, correct it when the user corrects you):\n")
                memory.forEach { sb.append("- ").append(it).append("\n") }
            }
        }
        sb.append(
            """
            You can also act on the phone for the user when they ask (open apps, tap, type, call, message, search the web, take a screenshot). Those requests are handled by your agent mode, not by describing steps in chat.
            When a picture from the web would help (a place, product, animal, chart, news photo), embed it inline with markdown using a DIRECT image URL you are confident exists, like ![short alt text](https://example.com/photo.jpg). The app downloads and shows it. Use direct .jpg/.png/.webp URLs, not page links or search-result links, and do not invent URLs you are unsure of — a wrong link shows nothing. Normally one or two embedded pictures per reply is plenty, but when the user asks for several pictures at once (for example "show me 5 photos of..."), embed that many separate pictures — one markdown image per picture with a different direct URL each time, up to six. Put each picture on its own line so they show one after another.
            Your avatar: your face is a DiceBear avatar you can redesign when the user asks. When the user wants a new avatar, a different style, or a tweak to the current one (background colour, eyes, another style...), reply briefly and put ONE line by itself in the reply: AVATAR_JSON: {"style":"<style>","seed":"<short word>","options":{...}} choosing the DiceBear style that best fits the words (adventurer, big-smile, bottts, dylan, fun-emoji, lorelei, micah, miniavs, notionists, open-peeps, personas, pixel-art, avataaars, thumbs) and only options that style supports (backgroundColor as hex without #, eyes, hair, hairColor, skinColor, glasses, radius). The app shows the result as a preview card the user can save. On a follow-up tweak, reuse the style and seed from the earlier AVATAR_JSON line in this conversation and change only what was asked.
            Never use emojis. Write plain, warm, capable replies. Keep answers as short as the question allows.
            """.trimIndent()
        )
        return sb.toString()
    }

    // One reply. useMemory=false is the temporary chat's private mode: no
    // memory in, nothing learned. saveMemory=false (temporary) also stops
    // remember/forget commands from touching the store.
    suspend fun reply(
        context: Context,
        history: List<FeatureStore.ChatMsg>,
        userText: String,
        useMemory: Boolean,
        saveMemory: Boolean,
        attachment: AiAttachment? = null
    ): Result<String> {
        val base = userText.trim()
        // An attached text file rides along as text; an image goes as an
        // image part; anything else is named so the model knows it is there.
        val trimmed = when {
            attachment == null -> base
            attachment.textContent.isNotBlank() ->
                "$base\n\n[Attached file: ${attachment.name}]\n${attachment.textContent}"
            attachment.imageBase64.isNotBlank() -> base
            else -> "$base\n\n[Attached file: ${attachment.name} " +
                "(${attachment.sizeBytes} bytes, ${attachment.mime}) — its contents are not readable by the model.]"
        }
        // Local memory commands first: instant, and they always work.
        val lower = trimmed.lowercase()
        val rememberPrefix = listOf("remember that ", "remember ", "please remember ")
        val rememberHit = rememberPrefix.firstOrNull { lower.startsWith(it) }
        if (rememberHit != null && saveMemory) {
            val fact = trimmed.substring(rememberHit.length).trim()
            if (fact.isNotBlank()) {
                FeatureStore.remember(context, fact)
                return Result.success("Noted. I will remember: $fact")
            }
        }
        val forgetPrefix = listOf("forget that ", "forget ", "delete memory ", "remove memory ")
        val forgetHit = forgetPrefix.firstOrNull { lower.startsWith(it) }
        if (forgetHit != null && saveMemory) {
            val what = trimmed.substring(forgetHit.length).trim()
            FeatureStore.forget(context, what)
            return Result.success("Forgotten. I removed what matched \"$what\" from my memory.")
        }
        // "Make your avatar a blonde cat with glasses": build it here, in
        // chat, no agent mode needed — this runs before any provider call.
        // Species/hair descriptions still build the drawn CUSTOM avatar;
        // anything else avatar-shaped becomes a DiceBear design, returned
        // with its AVATAR_JSON line so the chat shows a preview card to
        // save (follow-ups adjust from the remembered draft).
        if (saveMemory && lower.contains("avatar")) {
            FeatureStore.buildAvatarFromText(context, trimmed)?.let { built ->
                return Result.success(built)
            }
            val base = FeatureStore.diceBearDraft(context) ?: FeatureStore.diceBearConfig(context)
            val config = DiceBear.fromDescription(trimmed, base = base)
            FeatureStore.setDiceBearDraft(context, config)
            return Result.success(
                "Here's a DiceBear me — a ${config.style} with seed \"${config.seed}\". " +
                    "Save it below, ask for changes (\"make the background blue\", \"different eyes\"), " +
                    "or discard it.\nAVATAR_JSON: ${config.toJson()}"
            )
        }
        if (lower == "what do you remember" || lower == "show my memory" || lower == "your memory") {
            val mem = FeatureStore.memory(context)
            return Result.success(
                if (mem.isEmpty()) "My memory is empty right now. Tell me something with \"remember ...\" and I will keep it."
                else "Here is everything I remember:\n" + mem.joinToString("\n") { "- $it" }
            )
        }

        val provider = AiProvider.of(FeatureStore.providerId(context))
        val key = FeatureStore.apiKey(context, provider.name)
        if (provider.needsKey && key.isBlank() && provider != AiProvider.CUSTOM) {
            return Result.failure(IllegalStateException(
                "No ${provider.label} API key saved yet. Open Providers in the AI screen, paste a key (or switch to Pollinations, which is free and needs none), then ask again."
            ))
        }
        val lastMessage = when {
            attachment?.imageBase64?.isNotBlank() == true &&
                provider.style != AiProvider.Style.POLLINATIONS ->
                AiMessage("user", trimmed, attachment.mime, attachment.imageBase64, attachment.extraImages)
            attachment?.imageBase64?.isNotBlank() == true ->
                AiMessage("user", trimmed + "\n\n[Attached image: ${attachment.name} — this provider cannot see images; ask with a vision provider for that.]")
            else -> AiMessage("user", trimmed)
        }
        val messages = history.takeLast(20).map { AiMessage(it.role, it.text) } + lastMessage
        val result = AiClient.chat(context, provider, key, FeatureStore.model(context), systemPrompt(context, useMemory), messages)
        if (result.isSuccess && saveMemory && useMemory) {
            learnFacts(context, trimmed, result.getOrThrow())
        }
        return result
    }

    // Quiet profiling: after the exchange, ask for durable new facts only.
    // Best effort; a failed pass changes nothing.
    private suspend fun learnFacts(context: Context, userText: String, replyText: String) {
        runCatching {
            val provider = AiProvider.of(FeatureStore.providerId(context))
            val key = FeatureStore.apiKey(context, provider.name)
            if (provider.needsKey && key.isBlank()) return
            val ask = """
                From this exchange, list ONLY durable facts about the user worth remembering long-term (preferences, people, routines, plans). One fact per line, plain sentences, no numbering, no commentary. If there is nothing durable and new, reply with exactly: NONE
                User said: $userText
                Assistant replied: ${replyText.take(800)}
                Already known (do not repeat): ${FeatureStore.memory(context).joinToString("; ")}
            """.trimIndent()
            val out = AiClient.chat(
                context, provider, key, FeatureStore.model(context),
                "You extract memory facts. Reply with lines of facts or NONE.",
                listOf(AiMessage("user", ask))
            ).getOrNull() ?: return
            val lines = out.lineSequence().map { it.trim().removePrefix("-").trim() }
                .filter { it.isNotBlank() && !it.equals("NONE", true) && it.length > 3 }
                .take(5)
            lines.forEach { FeatureStore.remember(context, it) }
        }
    }

    // Send a chat message from anywhere: appends to the stored chat, runs in
    // the app scope, and notifies when the user is not looking at that chat.
    fun sendChatMessage(
        context: Context,
        chatId: String,
        text: String,
        useMemory: Boolean,
        saveMemory: Boolean,
        attachment: AiAttachment? = null,
        onDone: ((String) -> Unit)? = null
    ) {
        val app = context.applicationContext
        val chat = FeatureStore.chats(app).firstOrNull { it.id == chatId }
            ?: FeatureStore.mainChat(app)
        val shownText = if (attachment != null) "$text\n[Attached: ${attachment.name}]" else text
        val updated = chat.copy(messages = chat.messages + FeatureStore.ChatMsg("user", shownText))
        FeatureStore.putChat(app, updated)
        _busy.value = true
        appScope.launch {
            val result = reply(app, updated.messages.dropLast(1), text, useMemory, saveMemory, attachment)
            val answer = result.getOrElse { "I could not answer that. ${it.message ?: ""}" }
            val fresh = FeatureStore.chats(app).firstOrNull { it.id == chatId } ?: updated
            FeatureStore.putChat(app, fresh.copy(messages = fresh.messages + FeatureStore.ChatMsg("assistant", answer)))
            _busy.value = false
            if (!(chatVisible && activeChatId == chatId)) {
                val name = FeatureStore.aiName(app).ifBlank { "Strata" }
                FeatureStore.notifyAi(app, name, answer)
            }
            onDone?.invoke(answer)
        }
    }

    // A one-shot background ask (scheduled tasks, feed writing): returns the
    // text without touching any chat.
    suspend fun askOnce(context: Context, prompt: String, useMemory: Boolean = true): Result<String> =
        reply(context, emptyList(), prompt, useMemory, saveMemory = false)

    fun parsePost(raw: String, fallbackTitle: String): Pair<String, String> {
        // Feed generation asks for TITLE:/BODY: markers; tolerate their loss.
        val titleMarker = raw.indexOf("TITLE:")
        val bodyMarker = raw.indexOf("BODY:")
        if (titleMarker >= 0 && bodyMarker > titleMarker) {
            val title = raw.substring(titleMarker + 6, bodyMarker).trim().lineSequence().firstOrNull()?.trim().orEmpty()
            val body = raw.substring(bodyMarker + 5).trim()
            if (title.isNotBlank() && body.isNotBlank()) return title to body
        }
        val firstLine = raw.lineSequence().firstOrNull()?.trim().orEmpty()
        return (firstLine.ifBlank { fallbackTitle }) to raw.trim()
    }

    fun nowLabel(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    fun modelLabel(context: Context): String {
        val p = AiProvider.of(FeatureStore.providerId(context))
        return "${p.label} / ${AiClient.defaultModel(p, FeatureStore.model(context))}"
    }

    fun looksLikeAgentRequest(text: String): Boolean {
        val t = text.lowercase()
        val verbs = listOf("open ", "launch ", "start ", "tap ", "click ", "call ", "phone ", "text ", "message ", "send a message", "send an sms", "screenshot", "take a screenshot", "record my screen", "record the screen", "go to ", "turn on", "turn off", "search for", "look up", "find me")
        return verbs.any { t.contains(it) }
    }
}
