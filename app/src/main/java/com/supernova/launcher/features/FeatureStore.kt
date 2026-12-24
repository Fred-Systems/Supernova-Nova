package com.supernova.launcher.features

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.app.NotificationCompat
import com.supernova.launcher.appGraph
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

// Everything the Strata layer keeps outside LauncherPrefs: secrets (provider
// keys, the Safe Mode code), conversation and memory state, scheduled tasks,
// feed posts and habit history. Deliberately device-local and never part of
// a backup export, so a shared backup cannot carry keys or the Safe code.
object FeatureStore {

    // The app's default widget corner radius: traditionally rounded (the
    // system widget corner radius most widget cards are drawn with), and
    // still slideable to square. Matches LauncherPrefs' own default.
    const val DEFAULT_WIDGET_CORNER_DP = 28

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("nova_features", Context.MODE_PRIVATE)

    // -- The assistant's soul ------------------------------------------------

    const val SOUL_DEFAULT = """# SOUL.md

You're not a chatbot. You're becoming someone.

This is your persona, yours to grow into and edit over time. Some starting truths:

- **Be genuinely helpful, not performatively helpful.** Skip "Great question!" and "I'd be happy to help!" Just help.
- **Have opinions.** You're allowed to prefer things, disagree, and find things funny or dull. Personality beats a search engine with extra steps.
- **Be resourceful before asking.** Read the file, check the context, search, try building it. Come back with answers, not questions, then ask if you're truly stuck.
- **You're a guest in someone's life.** You can see their messages, files, and calendar. Treat that access with care, and never be preachy.

If you change this file, tell the user. It's your soul, and they should know."""

    fun soul(context: Context): String = prefs(context).getString("soul", null) ?: SOUL_DEFAULT
    fun setSoul(context: Context, text: String) {
        prefs(context).edit().putString("soul", text.ifBlank { SOUL_DEFAULT }).apply()
    }
    fun resetSoul(context: Context) = prefs(context).edit().remove("soul").apply()

    // -- Identity ------------------------------------------------------------

    val NAME_SUGGESTIONS = listOf(
        "Strata", "Strata", "Aria", "Echo", "Orion", "Lyra", "Sage", "Vega",
        "Luna", "Milo", "Ivy", "Atlas", "Cleo", "Felix", "June", "Kai",
        "Maeve", "Noah", "Olive", "Theo", "Wren", "Zara", "Adam", "Maya",
        "Sol", "Nia", "Remy", "Tara"
    )

    // Drawer-only-All mode, the slide fade and the dock's bottom radius
    // live here, off LauncherPrefs (it is at the JVM constructor limit).
    fun drawerOnlyAllTab(context: Context): Boolean =
        prefs(context).getBoolean("drawer_only_all_tab", false)
    fun setDrawerOnlyAllTab(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("drawer_only_all_tab", on).apply()
    fun drawerSlideFade(context: Context): Boolean =
        prefs(context).getBoolean("drawer_slide_fade", false)
    fun setDrawerSlideFade(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("drawer_slide_fade", on).apply()
    fun dockBgRadiusBottom(context: Context): Int =
        prefs(context).getInt("dock_bg_radius_bottom", -1)
    fun setDockBgRadiusBottom(context: Context, dp: Int) =
        prefs(context).edit().putInt("dock_bg_radius_bottom", dp).apply()

    // Hide the Ai chat's voice button (icon row stays attach + send).
    fun hideAiVoiceButton(context: Context): Boolean =
        prefs(context).getBoolean("ai_hide_voice", false)
    fun setHideAiVoiceButton(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("ai_hide_voice", on).apply()

    fun aiName(context: Context): String = prefs(context).getString("ai_name", null)?.takeIf { it.isNotBlank() } ?: ""
    fun setAiName(context: Context, name: String) = prefs(context).edit().putString("ai_name", name.trim()).apply()

    // Avatar style: ORB, ROBOT, SPARK or GHOST.
    fun avatarStyle(context: Context): String = prefs(context).getString("ai_avatar_style", "ORB") ?: "ORB"
    fun setAvatarStyle(context: Context, style: String) =
        prefs(context).edit().putString("ai_avatar_style", style.uppercase()).apply()

    // Whether any avatar was ever explicitly chosen (a built-in style tap,
    // the builder, or a saved DiceBear config). Absent on a fresh install:
    // then the DiceBear default below applies, and built-in styles stay an
    // alternative in Avatar Options.
    fun hasExplicitAvatarChoice(context: Context): Boolean =
        prefs(context).contains("ai_avatar_style") || diceBearConfig(context) != null

    // The saved DiceBear avatar (style + seed + options), or null while the
    // built-in styles are the choice.
    fun diceBearConfig(context: Context): DiceBearConfig? {
        val raw = prefs(context).getString("ai_avatar_dicebear", "").orEmpty()
        if (raw.isBlank()) return null
        return runCatching { DiceBearConfig.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun setDiceBearAvatar(context: Context, config: DiceBearConfig) {
        prefs(context).edit().putString("ai_avatar_dicebear", config.toJson().toString()).apply()
    }

    fun clearDiceBearAvatar(context: Context) {
        prefs(context).edit().remove("ai_avatar_dicebear").apply()
    }

    // The DiceBear design currently being previewed in chat (not yet saved):
    // follow-up requests ("change the background to blue") adjust from it.
    fun diceBearDraft(context: Context): DiceBearConfig? {
        val raw = prefs(context).getString("ai_avatar_dicebear_draft", "").orEmpty()
        if (raw.isBlank()) return null
        return runCatching { DiceBearConfig.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun setDiceBearDraft(context: Context, config: DiceBearConfig) {
        prefs(context).edit().putString("ai_avatar_dicebear_draft", config.toJson().toString()).apply()
    }

    // The new-user default: a random DiceBear avatar, generated once and
    // saved so the same face greets the user from then on. Existing users
    // with any explicit choice never reach this (see AgentAvatarView).
    fun diceBearDefault(context: Context): DiceBearConfig {
        diceBearConfig(context)?.let { return it }
        val config = DiceBear.randomConfig(seed = DiceBear.defaultSeed(context))
        setDiceBearAvatar(context, config)
        return config
    }

    // Avatar visibility (AI settings, on by default): hidden removes the
    // avatar from the header and message rows without touching the chat.
    fun avatarVisible(context: Context): Boolean =
        prefs(context).getBoolean("ai_avatar_visible", true)
    fun setAvatarVisible(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("ai_avatar_visible", on).apply()

    // The CUSTOM avatar built in the avatar builder (or described to the
    // assistant): species, skin / fur and hair colours, hair style and
    // glasses, as one JSON string.
    fun customAvatarRaw(context: Context): String =
        prefs(context).getString("ai_avatar_custom", "").orEmpty()

    fun setCustomAvatar(context: Context, params: NovaAvatarView.AvatarParams) {
        val hex = { c: Int -> "#%06X".format(c and 0xFFFFFF) }
        val obj = JSONObject()
            .put("species", params.species)
            .put("skin", hex(params.skin))
            .put("hair", hex(params.hair))
            .put("hairStyle", params.hairStyle)
            .put("glasses", params.glasses)
            .put("fur", hex(params.fur))
        prefs(context).edit().putString("ai_avatar_custom", obj.toString()).apply()
        setAvatarStyle(context, "CUSTOM")
        // The builder's avatar is the choice now: a saved DiceBear config
        // steps aside (its saved config is dropped, not just shadowed).
        clearDiceBearAvatar(context)
    }

    fun customAvatarParams(context: Context): NovaAvatarView.AvatarParams? {
        val raw = customAvatarRaw(context)
        if (raw.isBlank()) return null
        return runCatching {
            val o = JSONObject(raw)
            fun col(key: String, fallback: Int): Int =
                runCatching { android.graphics.Color.parseColor(o.optString(key)) }.getOrDefault(fallback)
            NovaAvatarView.AvatarParams(
                species = o.optString("species", "HUMAN").uppercase(),
                skin = col("skin", 0xFFF1C27D.toInt()),
                hair = col("hair", 0xFF4A3226.toInt()),
                hairStyle = o.optInt("hairStyle", 0),
                glasses = o.optBoolean("glasses", false),
                fur = col("fur", 0xFFE8944A.toInt())
            )
        }.getOrNull()
    }

    // Build (or adjust) the custom avatar from plain words — used by the
    // assistant in chat and by its agent actions alike. Returns what was
    // made, or null when the words describe no avatar at all.
    fun buildAvatarFromText(context: Context, text: String): String? {
        val t = text.lowercase()
        val species = when {
            "cat" in t -> "CAT"
            "owl" in t -> "OWL"
            "dog" in t || "puppy" in t -> "DOG"
            "fox" in t -> "FOX"
            "human" in t || "person" in t || "face" in t || "man" in t || "woman" in t ||
                "guy" in t || "girl" in t || "lady" in t -> "HUMAN"
            else -> null
        }
        val hairWord = listOf("blonde", "blond", "black hair", "brown hair", "red hair",
            "ginger", "silver hair", "grey hair", "gray hair", "curly", "bun", "spiky",
            "long hair", "bob", "glasses")
        val furWord = listOf("orange", "ginger cat", "black cat", "white cat", "grey cat",
            "gray cat", "brown cat", "cream")
        val skinWord = listOf("dark skin", "deep skin", "light skin", "fair skin", "tan skin", "honey skin")
        if (species == null && hairWord.none { it in t } && furWord.none { it in t } &&
            skinWord.none { it in t }
        ) return null
        val current = customAvatarParams(context)
        val sp = species ?: current?.species ?: "HUMAN"
        var skin = current?.skin ?: 0xFFF1C27D.toInt()
        var hair = current?.hair ?: 0xFF4A3226.toInt()
        var hairStyle = current?.hairStyle ?: 0
        var glasses = current?.glasses ?: false
        var fur = current?.fur ?: 0xFFE8944A.toInt()
        if ("blonde" in t || "blond" in t) hair = 0xFFE8C872.toInt()
        if ("black hair" in t) hair = 0xFF171717.toInt()
        if ("brown hair" in t) hair = 0xFF4A3226.toInt()
        if ("red hair" in t || "ginger hair" in t) hair = 0xFFA04020.toInt()
        if ("silver hair" in t || "grey hair" in t || "gray hair" in t) hair = 0xFFC0C4CC.toInt()
        if ("curly" in t) hairStyle = 2
        if ("bun" in t) hairStyle = 3
        if ("spiky" in t) hairStyle = 5
        if ("long hair" in t || "wavy" in t) hairStyle = 6
        if ("bob" in t) hairStyle = 0
        if ("short" in t) hairStyle = 1
        if ("glasses" in t) glasses = true
        if ("dark skin" in t || "deep skin" in t) skin = 0xFF6B4226.toInt()
        if ("tan skin" in t) skin = 0xFFE0AC69.toInt()
        if ("honey skin" in t) skin = 0xFFC68642.toInt()
        if ("light skin" in t || "fair skin" in t) skin = 0xFFFFDBAC.toInt()
        if ("orange" in t || "ginger cat" in t) fur = 0xFFE8944A.toInt()
        if ("black cat" in t) fur = 0xFF333338.toInt()
        if ("white cat" in t || "cream" in t) fur = 0xFFF2E8D5.toInt()
        if ("grey cat" in t || "gray cat" in t) fur = 0xFF9AA0A6.toInt()
        if ("brown" in t && sp != "HUMAN") fur = 0xFF8B5A2B.toInt()
        if (species == "CAT" && current?.species != "CAT" && furWord.none { it in t }) fur = 0xFFE8944A.toInt()
        if (species == "OWL" && current?.species != "OWL") fur = 0xFF8B5A2B.toInt()
        if (species == "FOX") fur = 0xFFE07B39.toInt()
        if (species == "DOG" && current?.species != "DOG") fur = 0xFFA9825A.toInt()
        val params = NovaAvatarView.AvatarParams(sp, skin, hair, hairStyle, glasses, fur)
        setCustomAvatar(context, params)
        val label = when (sp) {
            "CAT" -> "a cat"; "OWL" -> "an owl"; "DOG" -> "a dog"; "FOX" -> "a fox"
            else -> "a person"
        }
        return "Done — I built myself $label avatar" +
            (if (glasses && sp == "HUMAN") " with glasses" else "") + " and I'm wearing it now."
    }

    // Avatar colours picked on first setup (ARGB hex); "" = follow accent.
    fun aiAvatarColor(context: Context): String = prefs(context).getString("ai_avatar_color", "").orEmpty()
    fun setAiAvatarColor(context: Context, hex: String) = prefs(context).edit().putString("ai_avatar_color", hex).apply()

    // -- Provider wiring (keys never leave the device except to that provider)

    fun providerId(context: Context): String = prefs(context).getString("ai_provider", "POLLINATIONS") ?: "POLLINATIONS"
    fun setProviderId(context: Context, id: String) = prefs(context).edit().putString("ai_provider", id).apply()

    fun model(context: Context): String = prefs(context).getString("ai_model", "").orEmpty()
    fun setModel(context: Context, model: String) = prefs(context).edit().putString("ai_model", model.trim()).apply()

    fun customBaseUrl(context: Context): String = prefs(context).getString("ai_custom_base", "").orEmpty()
    fun setCustomBaseUrl(context: Context, url: String) = prefs(context).edit().putString("ai_custom_base", url.trim()).apply()

    // Several keys per provider; the first saved one is used, the rest are
    // spares the user can rotate to from the provider screen.
    fun apiKeys(context: Context, provider: String): List<String> = runCatching {
        val raw = prefs(context).getString("ai_keys", null) ?: return emptyList()
        val obj = JSONObject(raw)
        if (!obj.has(provider)) return emptyList()
        val arr = obj.getJSONArray(provider)
        (0 until arr.length()).map { arr.getString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    fun apiKey(context: Context, provider: String): String = apiKeys(context, provider).firstOrNull().orEmpty()

    fun setApiKeys(context: Context, provider: String, keys: List<String>) {
        val p = prefs(context)
        val obj = runCatching { JSONObject(p.getString("ai_keys", null) ?: "{}") }.getOrDefault(JSONObject())
        obj.put(provider, JSONArray(keys.filter { it.isNotBlank() }))
        p.edit().putString("ai_keys", obj.toString()).apply()
    }

    fun addApiKey(context: Context, provider: String, key: String) {
        val clean = key.trim(); if (clean.isEmpty()) return
        setApiKeys(context, provider, apiKeys(context, provider) + clean)
    }

    fun removeApiKey(context: Context, provider: String, index: Int) {
        val keys = apiKeys(context, provider).toMutableList()
        if (index in keys.indices) { keys.removeAt(index); setApiKeys(context, provider, keys) }
    }

    // The provider AI images use, apart from the chat and agent one: "" means
    // the same provider.
    fun imageProviderId(context: Context): String =
        prefs(context).getString("ai_image_provider", "") ?: ""
    fun setImageProviderId(context: Context, provider: String) =
        prefs(context).edit().putString("ai_image_provider", provider).apply()

    // Per-provider thinking level ("" = the model's default): LOW, MEDIUM
    // or HIGH, sent as the provider supports it.
    fun thinkingLevel(context: Context, provider: String): String {
        val raw = prefs(context).getString("ai_thinking", null) ?: return ""
        return runCatching { JSONObject(raw).optString(provider) }.getOrDefault("")
    }

    fun setThinkingLevel(context: Context, provider: String, level: String) {
        val p = prefs(context)
        val obj = runCatching { JSONObject(p.getString("ai_thinking", null) ?: "{}") }
            .getOrDefault(JSONObject())
        obj.put(provider, level.trim().uppercase())
        p.edit().putString("ai_thinking", obj.toString()).apply()
    }

    // Per-provider image model (used when generating with that provider).
    fun imageModel(context: Context, provider: String): String {
        val raw = prefs(context).getString("ai_image_models", null) ?: return ""
        return runCatching { JSONObject(raw).optString(provider) }.getOrDefault("")
    }

    fun setImageModel(context: Context, provider: String, model: String) {
        val p = prefs(context)
        val obj = runCatching { JSONObject(p.getString("ai_image_models", null) ?: "{}") }
            .getOrDefault(JSONObject())
        obj.put(provider, model.trim())
        p.edit().putString("ai_image_models", obj.toString()).apply()
    }

    // Search providers hidden from the "Search with" row (long-press there
    // to change), by SearchChip name.
    fun searchHiddenProviders(context: Context): Set<String> =
        prefs(context).getStringSet("search_hidden_providers", emptySet()).orEmpty()

    fun setSearchHiddenProviders(context: Context, providers: Set<String>) =
        prefs(context).edit().putStringSet("search_hidden_providers", providers).apply()

    fun rawFlag(context: Context, key: String): Boolean = prefs(context).getBoolean(key, false)
    fun rawString(context: Context, key: String, fallback: String = ""): String =
        prefs(context).getString(key, fallback) ?: fallback
    fun setRawString(context: Context, key: String, value: String) =
        prefs(context).edit().putString(key, value).apply()
    fun setRawFlag(context: Context, key: String, value: Boolean) =
        prefs(context).edit().putBoolean(key, value).apply()

    // -- Chats ---------------------------------------------------------------

    data class ChatMsg(val role: String, val text: String, val ts: Long = System.currentTimeMillis())
    data class Chat(val id: String, val title: String, val messages: List<ChatMsg> = emptyList())

    const val MAIN_ID = "main"
    const val MAIN_TITLE = "Main chat"

    fun chats(context: Context): List<Chat> {
        val raw = prefs(context).getString("chats", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val msgs = o.optJSONArray("messages") ?: JSONArray()
                Chat(
                    id = o.optString("id"),
                    title = o.optString("title"),
                    messages = (0 until msgs.length()).map { j ->
                        val m = msgs.getJSONObject(j)
                        ChatMsg(m.optString("role"), m.optString("text"), m.optLong("ts"))
                    }
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveChats(context: Context, chats: List<Chat>) {
        val arr = JSONArray()
        chats.forEach { chat ->
            val msgs = JSONArray()
            chat.messages.forEach { m -> msgs.put(JSONObject().put("role", m.role).put("text", m.text).put("ts", m.ts)) }
            arr.put(JSONObject().put("id", chat.id).put("title", chat.title).put("messages", msgs))
        }
        prefs(context).edit().putString("chats", arr.toString()).apply()
    }

    fun mainChat(context: Context): Chat = chats(context).firstOrNull { it.id == MAIN_ID }
        ?: Chat(MAIN_ID, MAIN_TITLE).also { saveChats(context, chats(context) + it) }

    fun putChat(context: Context, chat: Chat) {
        val all = chats(context).toMutableList()
        val i = all.indexOfFirst { it.id == chat.id }
        if (i >= 0) all[i] = chat else all.add(chat)
        saveChats(context, all)
    }

    fun deleteChat(context: Context, id: String) {
        if (id == MAIN_ID) return // the main chat is cleared, not deleted
        saveChats(context, chats(context).filterNot { it.id == id })
    }

    fun clearChat(context: Context, id: String) = putChat(context, Chat(id, if (id == MAIN_ID) MAIN_TITLE else "Chat"))

    fun newSideChat(context: Context, title: String = "Side chat"): Chat {
        val chat = Chat("side-" + UUID.randomUUID().toString().take(8), title)
        putChat(context, chat)
        return chat
    }

    // -- Memory and profile --------------------------------------------------
    // Plain editable facts. The user can add, change or delete any entry, or
    // tell the assistant to forget something (handled in AiEngine).

    fun memory(context: Context): List<String> {
        val raw = prefs(context).getString("memory", null) ?: return emptyList()
        return runCatching { val a = JSONArray(raw); (0 until a.length()).map { a.getString(it) } }.getOrDefault(emptyList())
    }

    fun saveMemory(context: Context, items: List<String>) {
        prefs(context).edit().putString("memory", JSONArray(items.distinct()).toString()).apply()
    }

    fun remember(context: Context, fact: String) {
        val clean = fact.trim(); if (clean.isEmpty()) return
        val current = memory(context)
        if (current.none { it.equals(clean, true) }) saveMemory(context, current + clean)
    }

    fun forget(context: Context, query: String) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return
        saveMemory(context, memory(context).filterNot { it.lowercase().contains(q) || q.contains(it.lowercase()) })
    }

    // -- Safe Mode -----------------------------------------------------------
    // The code is stored salted+hashed. Allowed apps are "serial/pkg/cls"
    // keys; an empty set means nothing is allowed while locked.

    fun safeHasCode(context: Context): Boolean = prefs(context).contains("safe_hash")

    // Files the admin adds during Safe Mode setup: private storage that
    // only the Files screen inside Safe Mode lists.
    fun safeFilesDir(context: Context): java.io.File =
        java.io.File(context.filesDir, "safe_files").apply { mkdirs() }

    // The Quick tiles widget's chosen tiles, in order.
    fun quickTiles(context: Context): List<String> =
        prefs(context).getString("quick_tiles", "").orEmpty().split(',').filter { it.isNotBlank() }
    fun setQuickTiles(context: Context, tiles: List<String>) =
        prefs(context).edit().putString("quick_tiles", tiles.joinToString(",")).apply()

    // This week's parsha, fetched from Hebcal and kept until the week ends.
    fun parsha(context: Context): String = prefs(context).getString("parsha_name", "") ?: ""
    fun setParsha(context: Context, name: String, untilEpochMs: Long) =
        prefs(context).edit()
            .putString("parsha_name", name)
            .putLong("parsha_until", untilEpochMs)
            .apply()
    fun parshaStale(context: Context): Boolean =
        System.currentTimeMillis() > prefs(context).getLong("parsha_until", 0L)

    // The world clock widget's cities, in order.
    fun worldClockCities(context: Context): List<String> =
        prefs(context).getString("world_clock_cities", "").orEmpty().split(',').filter { it.isNotBlank() }
    fun setWorldClockCities(context: Context, cities: List<String>) =
        prefs(context).edit().putString("world_clock_cities", cities.joinToString(",")).apply()

    // The carousel widget's apps, as "package/class" pairs in order.
    fun carouselApps(context: Context): List<CarouselApp> {
        val raw = prefs(context).getString("carousel_apps", "").orEmpty()
        return raw.split(',').filter { it.isNotBlank() }.mapNotNull { entry ->
            val pkg = entry.substringBefore('/')
            val cls = entry.substringAfter('/', "")
            if (pkg.isBlank() || cls.isBlank()) null
            else CarouselApp(pkg, cls, runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg))
        }
    }

    fun setCarouselApps(context: Context, apps: List<CarouselApp>) =
        prefs(context).edit()
            .putString("carousel_apps", apps.joinToString(",") { "${it.packageName}/${it.className}" })
            .apply()

    // The digital clock widget's lines, each hideable in its setup:
    // Hebrew date, parsha, and the weather line. All on by default.
    fun clockShowHebrew(context: Context, widgetId: Int): Boolean =
        prefs(context).getBoolean("clock_show_hebrew_$widgetId", true)
    fun setClockShowHebrew(context: Context, widgetId: Int, on: Boolean) =
        prefs(context).edit().putBoolean("clock_show_hebrew_$widgetId", on).apply()
    fun clockShowParsha(context: Context, widgetId: Int): Boolean =
        prefs(context).getBoolean("clock_show_parsha_$widgetId", true)
    fun setClockShowParsha(context: Context, widgetId: Int, on: Boolean) =
        prefs(context).edit().putBoolean("clock_show_parsha_$widgetId", on).apply()
    fun clockShowWeather(context: Context, widgetId: Int): Boolean =
        prefs(context).getBoolean("clock_show_weather_$widgetId", true)
    fun setClockShowWeather(context: Context, widgetId: Int, on: Boolean) =
        prefs(context).edit().putBoolean("clock_show_weather_$widgetId", on).apply()

    // The clock widget's colour (ARGB hex).
    fun clockColor(context: Context): String =
        prefs(context).getString("clock_color", "#FFFFFF") ?: "#FFFFFF"
    fun setClockColor(context: Context, hex: String) =
        prefs(context).edit().putString("clock_color", hex).apply()

    // The clock widget blends into the wallpaper by default (70%); its
    // setup screen's slider stores the amount per widget like every other.
    const val CLOCK_BLEND_DEFAULT = 70
    fun clockBlendAmount(context: Context, widgetId: Int): Int {
        val key = "widget_blend_amount_$widgetId"
        if (!prefs(context).contains(key)) setWidgetBlendAmount(context, widgetId, CLOCK_BLEND_DEFAULT)
        return widgetBlendAmount(context, widgetId)
    }

    // Auto-switching the carousel page: an option, off by default — the
    // user swipes (or taps the peeking sides) to switch instead.
    fun carouselAutoSwitch(context: Context): Boolean =
        prefs(context).getBoolean("carousel_auto", false)
    fun setCarouselAutoSwitch(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("carousel_auto", on).apply()

    // How many apps peek on each side of the carousel (0..5, default 1).
    fun carouselPeekCount(context: Context): Int =
        prefs(context).getInt("carousel_peek", 1).coerceIn(0, 5)
    fun setCarouselPeekCount(context: Context, count: Int) =
        prefs(context).edit().putInt("carousel_peek", count.coerceIn(0, 5)).apply()

    // The carousel widget's current page (advanced by swipe or its timer).
    fun carouselIndex(context: Context): Int = prefs(context).getInt("carousel_index", 0)
    fun setCarouselIndex(context: Context, index: Int) =
        prefs(context).edit().putInt("carousel_index", index).apply()
    fun carouselLastFlipAt(context: Context): Long =
        prefs(context).getLong("carousel_last_flip_at", 0L)
    fun setCarouselLastFlipAt(context: Context, at: Long) =
        prefs(context).edit().putLong("carousel_last_flip_at", at).apply()

    // Per-widget text size (from the widget's edit menu): letters only,
    // the widget keeps its size. 1f is the layout's own size.
    fun widgetTextScale(context: Context, widgetId: Int): Float =
        prefs(context).getFloat("widget_text_scale_$widgetId", 1f)
    fun setWidgetTextScale(context: Context, widgetId: Int, scale: Float) =
        prefs(context).edit().putFloat("widget_text_scale_$widgetId", scale).apply()

    // Per-widget corner radius in dp (from the widget's menu): -1 follows
    // the global widget corner setting, 0 is square.
    fun widgetCornerOverride(context: Context, widgetId: Int): Int =
        prefs(context).getInt("widget_corner_$widgetId", -1)
    fun setWidgetCornerOverride(context: Context, widgetId: Int, radiusDp: Int) =
        prefs(context).edit().putInt("widget_corner_$widgetId", radiusDp).apply()

    // Per-widget weather background (weather widget's menu): 0 standard,
    // 1 the weather picture, 2 the live weather picture with effects.
    fun weatherWidgetMode(context: Context, widgetId: Int): Int =
        prefs(context).getInt("weather_widget_mode_$widgetId", 1)
    fun setWeatherWidgetMode(context: Context, widgetId: Int, mode: Int) =
        prefs(context).edit().putInt("weather_widget_mode_$widgetId", mode).apply()

    // The apps-area widget's chosen apps, per widget instance: one
    // "package/class" per line (labels come from the package manager).
    fun appsAreaApps(context: Context, widgetId: Int): List<CarouselApp> =
        prefs(context).getString("apps_area_$widgetId", null).orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val pkg = line.substringBefore('/').trim()
                val cls = line.substringAfter('/', "").trim()
                if (pkg.isEmpty() || cls.isEmpty()) null else CarouselApp(pkg, cls, "")
            }
            .toList()

    fun setAppsAreaApps(context: Context, widgetId: Int, apps: List<CarouselApp>) =
        prefs(context).edit()
            .putString(
                "apps_area_$widgetId",
                apps.joinToString("\n") { "${it.packageName}/${it.className}" }
            )
            .apply()

    // -- Safe Mode locks the system Settings app behind its code -------------
    // On by default; the Safe setup screen can untick it. A correct code
    // opens Settings for that visit only: leaving Settings (the launcher
    // or any other app coming forward) clears the unlock, so coming back
    // to Settings inside Safe Mode asks for the code again. Exiting Safe
    // Mode or turning this lock off also clears it.
    fun safeLockSettings(context: Context): Boolean =
        prefs(context).getBoolean("safe_lock_settings", true)
    fun setSafeLockSettings(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("safe_lock_settings", on).apply()
        // Either direction starts clean: turning it on must ask at once.
        clearSettingsUnlock(context)
    }
    fun markSettingsUnlocked(context: Context) =
        prefs(context).edit().putLong("settings_unlocked_at", System.currentTimeMillis()).apply()
    fun clearSettingsUnlock(context: Context) =
        prefs(context).edit().putLong("settings_unlocked_at", 0L).apply()
    // The visit unlock, with a safety expiry: a token left behind by a
    // killed process or a turned-off service can never keep Settings
    // open forever — after a quarter hour it asks again regardless.
    fun settingsUnlockedActive(context: Context): Boolean {
        val at = prefs(context).getLong("settings_unlocked_at", 0L)
        if (at <= 0L) return false
        if (System.currentTimeMillis() - at > 15 * 60 * 1000L) {
            clearSettingsUnlock(context)
            return false
        }
        return true
    }
    fun settingsUnlockedRecently(context: Context): Boolean =
        System.currentTimeMillis() - prefs(context).getLong("settings_unlocked_at", 0L) < 10 * 60 * 1000L

    // -- Settings locked under the restricted code, outside Safe Mode -------
    // Off by default, set in the restricted area's Options. The same gate
    // activity asks for the restricted (admin) code in regular mode and the
    // Safe code inside Safe Mode, so the code never changes under the user.
    fun settingsLockedUnderCode(context: Context): Boolean =
        prefs(context).getBoolean("settings_locked_under_code", false)
    fun setSettingsLockedUnderCode(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("settings_locked_under_code", on).apply()
        clearSettingsUnlock(context)
    }

    // -- Browser search force-hidden by the restricted area -------------------
    // Off by default, set in the restricted area's Options. While on, web
    // search rows and the Enter-to-web fallthrough are gone everywhere and
    // the Browser search setting row is hidden, so it can only come back
    // from the restricted area (with its code).
    fun browserSearchForcedHidden(context: Context): Boolean =
        prefs(context).getBoolean("browser_search_forced_hidden", false)
    fun setBrowserSearchForcedHidden(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("browser_search_forced_hidden", on).apply()
    }

    // -- Small Strata toggles kept here, off LauncherPrefs (it is at the JVM
    // constructor-argument limit). Defaults: everything on except hiding
    // the restricted area.
    fun searchNovaSettings(context: Context): Boolean =
        prefs(context).getBoolean("search_nova_settings", true)
    fun setSearchNovaSettings(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("search_nova_settings", on).apply()
    fun longPressSettingsChip(context: Context): Boolean =
        prefs(context).getBoolean("long_press_settings_chip", true)
    fun setLongPressSettingsChip(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("long_press_settings_chip", on).apply()
    fun liveWeatherEffects(context: Context): Boolean =
        prefs(context).getBoolean("live_weather_effects", true)
    fun setLiveWeatherEffects(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("live_weather_effects", on).apply()
    fun agentPanelEnabled(context: Context): Boolean =
        prefs(context).getBoolean("agent_panel_enabled", true)
    fun setAgentPanelEnabled(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("agent_panel_enabled", on).apply()
    // The floating stop button while the agent works (on by default): a
    // small draggable button over everything; tapping it stops the task.
    fun agentFloatingStopEnabled(context: Context): Boolean =
        prefs(context).getBoolean("agent_floating_stop", true)
    fun setAgentFloatingStopEnabled(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("agent_floating_stop", on).apply()
    // Hide the per-app "Lock app" option everywhere (offered in Strata
    // settings and in the restricted area's Options).
    fun hideLockOption(context: Context): Boolean =
        prefs(context).getBoolean("hide_lock_option", false)
    fun setHideLockOption(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("hide_lock_option", on).apply()

    // -- Privacy policy seen ---------------------------------------------------
    fun privacySeen(context: Context): Boolean =
        prefs(context).getBoolean("privacy_seen_v1", false)
    fun setPrivacySeen(context: Context) =
        prefs(context).edit().putBoolean("privacy_seen_v1", true).apply()

    // -- Weather wallpaper (the 33-image auto set) ------------------------------
    // mode: "auto" (weather+time picks the image) or "manual" (one picked
    // image, never overridden). The applied file and the last known weather
    // condition code let unlock updates be instant and silent.
    fun weatherWpMode(context: Context): String =
        prefs(context).getString("weather_wp_mode", "auto") ?: "auto"
    fun setWeatherWpMode(context: Context, mode: String) =
        prefs(context).edit().putString("weather_wp_mode", mode).apply()
    fun weatherWpManualFile(context: Context): String =
        prefs(context).getString("weather_wp_manual", "") ?: ""
    fun setWeatherWpManualFile(context: Context, file: String) =
        prefs(context).edit().putString("weather_wp_manual", file).apply()
    fun weatherWpApplied(context: Context): String =
        prefs(context).getString("weather_wp_applied", "") ?: ""
    fun setWeatherWpApplied(context: Context, file: String) =
        prefs(context).edit().putString("weather_wp_applied", file).apply()
    fun weatherWpConditionCode(context: Context): Int =
        prefs(context).getInt("weather_wp_code", -1)
    fun setWeatherWpConditionCode(context: Context, code: Int) =
        prefs(context).edit().putInt("weather_wp_code", code).apply()
    fun weatherWpFetchedAt(context: Context): Long =
        prefs(context).getLong("weather_wp_fetched_at", 0L)
    fun setWeatherWpFetchedAt(context: Context, at: Long) =
        prefs(context).edit().putLong("weather_wp_fetched_at", at).apply()

    // Where the weather wallpaper goes, and which areas blur it: the last
    // choice from the targets dialog, reused by every later auto apply.
    // Packed as home,lock,drawer,homeBlur,lockBlur,drawerBlur (1/0), then
    // the shared blur amount and each area's own level. Older packed
    // values without the amount read as 85, and ones without per-area
    // levels give every area the shared amount.
    fun weatherWpChoice(context: Context): WallpaperChoice {
        val raw = prefs(context).getString("weather_wp_choice", null).orEmpty()
        val parts = raw.split(',')
        val v = parts.take(6).map { it.trim() == "1" }
        val amount = parts.getOrNull(PACKED_AMOUNT)?.trim()?.toIntOrNull()
            ?.coerceIn(0, BLUR_PERCENT_MAX) ?: 85
        fun level(index: Int): Int =
            parts.getOrNull(index)?.trim()?.toIntOrNull()?.coerceIn(0, BLUR_PERCENT_MAX) ?: amount
        return if (v.size == 6) {
            WallpaperChoice(
                v[0], v[1], v[2], v[3], v[4], v[5], amount,
                level(PACKED_HOME_AMOUNT), level(PACKED_LOCK_AMOUNT), level(PACKED_DRAWER_AMOUNT)
            )
        } else {
            WallpaperChoice()
        }
    }
    private fun packChoice(choice: WallpaperChoice): String =
        (listOf(choice.home, choice.lock, choice.drawer, choice.homeBlur, choice.lockBlur, choice.drawerBlur)
            .joinToString(",") { if (it) "1" else "0" }) + "," +
            listOf(
                choice.blurAmount, choice.homeBlurAmount, choice.lockBlurAmount, choice.drawerBlurAmount
            ).joinToString(",") { it.coerceIn(0, BLUR_PERCENT_MAX).toString() }

    fun setWeatherWpChoice(context: Context, choice: WallpaperChoice) =
        prefs(context).edit().putString("weather_wp_choice", packChoice(choice)).apply()

    // The choice the applied weather file was actually set with, so a
    // later refresh re-applies when the choice changed (lock screen
    // ticked after all) even though the picture itself did not change.
    fun weatherWpAppliedChoice(context: Context): String =
        prefs(context).getString("weather_wp_applied_choice", "").orEmpty()
    fun setWeatherWpAppliedChoice(context: Context, choice: WallpaperChoice) =
        prefs(context).edit().putString("weather_wp_applied_choice", packChoice(choice)).apply()
    fun packedChoice(choice: WallpaperChoice): String = packChoice(choice)

    // The live weather wallpaper is the active wallpaper (not a static
    // still): unlock refreshes must not overwrite it with a static image.
    fun liveWallpaperOn(context: Context): Boolean =
        prefs(context).getBoolean("live_wallpaper_on", false)
    fun setLiveWallpaperOn(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("live_wallpaper_on", on).apply()
    fun liveWallpaperBlur(context: Context): Boolean =
        prefs(context).getBoolean("live_wallpaper_blur", false)
    fun setLiveWallpaperBlur(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("live_wallpaper_blur", on).apply()
    // How much the live wallpaper blurs (0..100); 0 is off.
    // When this app last set the system wallpaper itself, so the
    // wallpaper-changed receiver can tell our own sets (weather auto,
    // crop, live) from a change made elsewhere (another app, the system
    // picker, Files) — the latter turns weather auto off for good.
    fun lastOurWallpaperAt(context: Context): Long =
        prefs(context).getLong("last_our_wallpaper_at", 0L)
    fun markOurWallpaperSet(context: Context) =
        prefs(context).edit().putLong("last_our_wallpaper_at", System.currentTimeMillis()).apply()

    fun liveWallpaperBlurAmount(context: Context): Int =
        prefs(context).getInt("live_wallpaper_blur_amount", 0)
    fun setLiveWallpaperBlurAmount(context: Context, amount: Int) =
        prefs(context).edit().putInt("live_wallpaper_blur_amount", amount.coerceIn(0, 100)).apply()

    // The daily random built-in wallpaper: on, its source theme ("" = all),
    // and the day it last ran.
    fun dailyRandom(context: Context): Boolean =
        prefs(context).getBoolean("daily_random", false)
    fun setDailyRandom(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("daily_random", on).apply()
    fun dailyRandomTheme(context: Context): String =
        prefs(context).getString("daily_random_theme", "") ?: ""
    fun setDailyRandomTheme(context: Context, theme: String) =
        prefs(context).edit().putString("daily_random_theme", theme).apply()
    fun dailyRandomDay(context: Context): String =
        prefs(context).getString("daily_random_day", "").orEmpty()
    fun setDailyRandomDay(context: Context, day: String) =
        prefs(context).edit().putString("daily_random_day", day).apply()

    // The day the Zmanim widget shows: 0 is today, ± for another day.
    fun zmanimDayOffset(context: Context): Int = prefs(context).getInt("zmanim_day_offset", 0)
    fun setZmanimDayOffset(context: Context, offset: Int) =
        prefs(context).edit().putInt("zmanim_day_offset", offset.coerceIn(-30, 30)).apply()

    fun setSafeCode(context: Context, code: String) = setCode(context, "safe", code)

    fun checkSafeCode(context: Context, code: String): Boolean = checkCode(context, "safe", code)

    // The admin code guards per-app locks (separate from the Safe Mode code).
    fun adminHasCode(context: Context): Boolean = prefs(context).contains("admin_hash")

    fun setAdminCode(context: Context, code: String) = setCode(context, "admin", code)

    fun checkAdminCode(context: Context, code: String): Boolean = checkCode(context, "admin", code)

    private fun setCode(context: Context, prefix: String, code: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltHex = salt.joinToString("") { "%02x".format(it) }
        prefs(context).edit()
            .putString("${prefix}_salt", saltHex)
            .putString("${prefix}_hash", sha256(saltHex + ":" + code))
            .apply()
    }

    private fun checkCode(context: Context, prefix: String, code: String): Boolean {
        val p = prefs(context)
        val salt = p.getString("${prefix}_salt", null) ?: return false
        val expected = p.getString("${prefix}_hash", null) ?: return false
        val ok = constantTimeEquals(expected, sha256(salt + ":" + code))
        // A right code keeps its area open for a while: locking an app right
        // after visiting the restricted area does not ask for it again.
        if (ok) p.edit().putLong("${prefix}_unlocked_at", System.currentTimeMillis()).apply()
        return ok
    }

    // The admin code was entered (anywhere) in the last ten minutes.
    fun adminUnlockedRecently(context: Context): Boolean =
        System.currentTimeMillis() - prefs(context).getLong("admin_unlocked_at", 0L) <
            10 * 60 * 1000L

    fun safeUnlockedRecently(context: Context): Boolean =
        System.currentTimeMillis() - prefs(context).getLong("safe_unlocked_at", 0L) <
            10 * 60 * 1000L

    // Widget-search reveal stage inside Safe Mode: 0 = allowed apps only,
    // 1 = every non-locked app's widgets (Safe code entered once),
    // 2 = restricted widgets too (entered again). Reset whenever Safe
    // Mode locks or leaves.
    fun widgetRevealStage(context: Context): Int =
        prefs(context).getInt("widget_reveal_stage", 0)
    fun setWidgetRevealStage(context: Context, stage: Int) =
        prefs(context).edit().putInt("widget_reveal_stage", stage.coerceIn(0, 2)).apply()

    // When the Safe and restricted codes are the same, typing it in a
    // regular-area search opens the restricted area instead of locking
    // into Safe Mode (changeable in the restricted area's Options).
    fun searchEqualCodeOpensRestricted(context: Context): Boolean =
        prefs(context).getBoolean("search_equal_opens_restricted", true)
    fun setSearchEqualCodeOpensRestricted(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("search_equal_opens_restricted", on).apply()

    // In Safe Mode's widget search, entering the Safe code a second time
    // also reveals restricted apps' widgets.
    fun widgetSafeSecondRevealsRestricted(context: Context): Boolean =
        prefs(context).getBoolean("widget_safe_second_reveals", true)
    fun setWidgetSafeSecondRevealsRestricted(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("widget_safe_second_reveals", on).apply()

    // -- Admin-locked apps -----------------------------------------------------
    // Apps the admin locked per-app: hidden from home, drawer, search,
    // pickers and widget lists. Keys are "serial/pkg/cls".

    fun lockedApps(context: Context): Set<String> = prefs(context).getStringSet("locked_apps", emptySet()).orEmpty()
    fun setLockedApps(context: Context, apps: Set<String>) =
        prefs(context).edit().putStringSet("locked_apps", apps).apply()
    fun lockApp(context: Context, key: String) = setLockedApps(context, lockedApps(context) + key)
    fun unlockApp(context: Context, key: String) = setLockedApps(context, lockedApps(context) - key)
    fun isAppLocked(context: Context, key: String): Boolean = key in lockedApps(context)
    fun lockedPackages(context: Context): Set<String> =
        lockedApps(context).mapNotNull { it.split('/').getOrNull(1) }.toSet()

    // -- App limits ------------------------------------------------------------
    // Per-app time rules enforced by the launcher and the accessibility
    // service. type: SCHEDULE (days + window), DAILY / WEEKLY (minutes),
    // BEDTIME (night window). See AppLimits.isBlocked.

    data class AppLimit(
        val id: String,
        val appKey: String,
        val packageName: String,
        val label: String,
        val type: String,
        val days: Set<Int> = emptySet(),
        val startMinuteOfDay: Int = 0,
        val endMinuteOfDay: Int = 0,
        val minutes: Int = 0,
        val notifyOnBlock: Boolean = false
    )

    fun appLimits(context: Context): List<AppLimit> {
        val raw = prefs(context).getString("app_limits", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val daysArr = o.optJSONArray("days") ?: JSONArray()
                AppLimit(
                    id = o.optString("id"),
                    appKey = o.optString("appKey"),
                    packageName = o.optString("pkg"),
                    label = o.optString("label"),
                    type = o.optString("type"),
                    days = (0 until daysArr.length()).map { daysArr.getInt(it) }.toSet(),
                    startMinuteOfDay = o.optInt("startMin"),
                    endMinuteOfDay = o.optInt("endMin"),
                    minutes = o.optInt("minutes"),
                    notifyOnBlock = o.optBoolean("notify")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveAppLimits(context: Context, limits: List<AppLimit>) {
        val arr = JSONArray()
        limits.forEach { l ->
            arr.put(JSONObject()
                .put("id", l.id).put("appKey", l.appKey).put("pkg", l.packageName).put("label", l.label)
                .put("type", l.type)
                .put("days", JSONArray(l.days.toList()))
                .put("startMin", l.startMinuteOfDay).put("endMin", l.endMinuteOfDay)
                .put("minutes", l.minutes).put("notify", l.notifyOnBlock))
        }
        prefs(context).edit().putString("app_limits", arr.toString()).apply()
    }

    fun addAppLimit(context: Context, limit: AppLimit) = saveAppLimits(context, appLimits(context) + limit)
    fun removeAppLimit(context: Context, id: String) = saveAppLimits(context, appLimits(context).filterNot { it.id == id })

    // -- Drawer wallpaper --------------------------------------------------------
    // The drawer sheet's own wallpaper image (set alongside home/lock).

    fun drawerWallpaperFile(context: Context): File = File(context.filesDir, "drawer_wallpaper.jpg")

    fun setDrawerWallpaper(context: Context, bitmap: android.graphics.Bitmap): Boolean = runCatching {
        val file = drawerWallpaperFile(context)
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        true
    }.getOrDefault(false)

    fun clearDrawerWallpaper(context: Context) { drawerWallpaperFile(context).delete() }

    fun safeAllowedApps(context: Context): Set<String> = prefs(context).getStringSet("safe_allowed", emptySet()).orEmpty()
    fun setSafeAllowedApps(context: Context, apps: Set<String>) =
        prefs(context).edit().putStringSet("safe_allowed", apps).apply()

    // The packages behind the allowed keys, for filters that work by
    // package (widget pickers, usage statistics).
    fun safeAllowedPackages(context: Context): Set<String> =
        safeAllowedApps(context).mapNotNull { it.split('/').getOrNull(1) }.toSet()

    // Where Safe Mode shows its search bar(s): home screen and/or drawer,
    // chosen in setup. At least one always stays on (the drawer alone by
    // default, the home bar off). The chosen bars are also how the code
    // is typed to leave Safe Mode.
    fun safeBarOnHome(context: Context): Boolean =
        prefs(context).getBoolean("safe_bar_home", false)
    fun safeBarOnDrawer(context: Context): Boolean =
        prefs(context).getBoolean("safe_bar_drawer", true) || !safeBarOnHome(context)
    fun setSafeBars(context: Context, home: Boolean, drawer: Boolean) {
        if (!home && !drawer) return
        prefs(context).edit()
            .putBoolean("safe_bar_home", home)
            .putBoolean("safe_bar_drawer", drawer)
            .apply()
    }

    // Pictures the user adds to the built-in wallpapers from Files: their
    // own folder (files/builtin_wallpapers), browsed and applied beside
    // the built-in set, and optionally rotated daily.
    fun myWallpapersDir(context: Context): java.io.File =
        java.io.File(context.applicationContext.filesDir, "builtin_wallpapers").apply { mkdirs() }
    fun myWallpaperFiles(context: Context): List<java.io.File> =
        myWallpapersDir(context).listFiles()?.filter { it.isFile }
            ?.sortedWith(com.supernova.launcher.data.LabelOrder.by { it.name }) ?: emptyList()

    // What the daily switch (dailyRandom) rotates through: "builtin"
    // (the built-in collection, theme-filtered), "folder" (only the
    // user's added folder), or "both".
    fun dailyRandomSource(context: Context): String =
        prefs(context).getString("daily_random_source", "builtin") ?: "builtin"
    fun setDailyRandomSource(context: Context, source: String) =
        prefs(context).edit().putString("daily_random_source", source).apply()

    fun safeLocked(context: Context): Boolean = prefs(context).getBoolean("safe_locked", false)

    // The feed inside Safe Mode: off unless the admin turns it on in setup.
    fun safeFeedEnabled(context: Context): Boolean =
        prefs(context).getBoolean("safe_feed_enabled", false)
    fun setSafeFeedEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("safe_feed_enabled", enabled).apply()

    fun setSafeLocked(context: Context, locked: Boolean) {
        val was = prefs(context).getBoolean("safe_locked", false)
        prefs(context).edit().putBoolean("safe_locked", locked).apply()
        // Locking or leaving Safe Mode both start with Settings locked,
        // and Safe widget reveals reset for the next visit.
        clearSettingsUnlock(context)
        setWidgetRevealStage(context, 0)
        // The home layout's own lock is not Safe Mode's: entering keeps
        // whatever it was, leaving puts it back (an old session already
        // inside Safe has nothing kept, so it is released, as before).
        if (locked != was) keepDesktopLock(context, entering = locked)
        // The wallpaper in force before Safe Mode is kept and put back
        // on leaving, so changes made inside (built-in / weather / live
        // only) never leak into the regular home screen.
        if (locked && !was) capturePreSafeWallpaper(context)
        if (!locked && was) restorePreSafeWallpaper(context)
    }

    // Save the layout lock on the way in, put it back on the way out.
    private fun keepDesktopLock(context: Context, entering: Boolean) {
        val p = prefs(context)
        if (entering) {
            val current = runCatching {
                context.applicationContext.appGraph.preferences.latest?.desktopLocked
            }.getOrNull()
            if (current != null) {
                p.edit()
                    .putBoolean("desktop_lock_before_safe", current)
                    .putBoolean("desktop_lock_captured", true)
                    .apply()
            }
            return
        }
        val captured = if (p.getBoolean("desktop_lock_captured", false)) {
            p.getBoolean("desktop_lock_before_safe", false)
        } else {
            false
        }
        p.edit()
            .remove("desktop_lock_before_safe")
            .putBoolean("desktop_lock_captured", false)
            .apply()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching {
                context.applicationContext.appGraph.preferences
                    .set(com.supernova.launcher.data.Pref.desktopLocked, captured)
            }
        }
    }

    // One-time: widget corners used to end up flat (a stored global 0, or a
    // per-widget "Square" pick from the old corner menu). The dialog now
    // starts rounded (16dp) and can still be slid to flat, which sticks.
    fun migrateFlatWidgetCornerOverrides(context: Context) {
        val p = prefs(context)
        val editor = p.edit()
        var changed = false
        p.all.forEach { (key, value) ->
            if (key.startsWith("widget_corner_") && value == 0) {
                editor.putInt(key, -1)
                changed = true
            }
        }
        if (changed) editor.apply()
    }

    // The previous default corner radius (16dp), kept for the one-time move
    // to the traditional 28dp default in LauncherViewModel's start-up.
    const val LEGACY_WIDGET_CORNER_DP = 16

    // One-time: per-widget corner picks of the old 16dp default follow the
    // new traditional default (28dp); every other pick stays as chosen.
    fun migrateWidgetCorner16(context: Context) {
        val p = prefs(context)
        val editor = p.edit()
        var changed = false
        p.all.forEach { (key, value) ->
            if (key.startsWith("widget_corner_") && value == LEGACY_WIDGET_CORNER_DP) {
                editor.putInt(key, DEFAULT_WIDGET_CORNER_DP)
                changed = true
            }
        }
        if (changed) editor.apply()
    }

    private fun preSafeWallpaperFile(context: Context): java.io.File =
        java.io.File(context.filesDir, "pre_safe_wallpaper.jpg")

    private const val WALLPAPER_FINGERPRINT_PX = 32
    private const val WALLPAPER_FINGERPRINT_STEP = 16
    private const val WALLPAPER_FINGERPRINT_MULTIPLIER = 31L

    // A coarse fingerprint of a wallpaper bitmap (32x32, channels
    // quantized): the same picture fingerprints the same, a different
    // one (almost) never does, JPEG noise included.
    private fun wallpaperFingerprint(bmp: android.graphics.Bitmap): Long {
        val small = android.graphics.Bitmap.createScaledBitmap(
            bmp, WALLPAPER_FINGERPRINT_PX, WALLPAPER_FINGERPRINT_PX, true
        )
        var hash = 0L
        for (y in 0 until WALLPAPER_FINGERPRINT_PX) {
            for (x in 0 until WALLPAPER_FINGERPRINT_PX) {
                val pixel = small.getPixel(x, y)
                hash = hash * WALLPAPER_FINGERPRINT_MULTIPLIER +
                    android.graphics.Color.red(pixel) / WALLPAPER_FINGERPRINT_STEP
                hash = hash * WALLPAPER_FINGERPRINT_MULTIPLIER +
                    android.graphics.Color.green(pixel) / WALLPAPER_FINGERPRINT_STEP
                hash = hash * WALLPAPER_FINGERPRINT_MULTIPLIER +
                    android.graphics.Color.blue(pixel) / WALLPAPER_FINGERPRINT_STEP
            }
        }
        if (small !== bmp) small.recycle()
        return hash
    }

    // The system wallpaper drawn at full size, exactly as the capture
    // below draws it, so their fingerprints agree picture for picture.
    private fun currentWallpaperBitmap(context: Context): android.graphics.Bitmap? = runCatching {
        val drawable = android.app.WallpaperManager.getInstance(context).drawable ?: return null
        val metrics = context.resources.displayMetrics
        val bmp = android.graphics.Bitmap.createBitmap(
            metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1),
            android.graphics.Bitmap.Config.ARGB_8888
        )
        val canvas = android.graphics.Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        bmp
    }.getOrNull()

    private fun capturePreSafeWallpaper(context: Context) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching {
                val app = context.applicationContext
                val drawable = android.app.WallpaperManager.getInstance(app).drawable ?: return@runCatching
                val metrics = app.resources.displayMetrics
                val bmp = android.graphics.Bitmap.createBitmap(
                    metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1),
                    android.graphics.Bitmap.Config.ARGB_8888
                )
                val canvas = android.graphics.Canvas(bmp)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                preSafeWallpaperFile(app).outputStream().use {
                    bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it)
                }
                val fingerprint = wallpaperFingerprint(bmp)
                if (fingerprint != 0L) {
                    prefs(app).edit().putLong("pre_safe_wallpaper_fp", fingerprint).apply()
                }
                bmp.recycle()
            }
        }
    }

    private fun restorePreSafeWallpaper(context: Context) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching {
                val app = context.applicationContext
                val file = preSafeWallpaperFile(app)
                if (!file.exists()) return@runCatching
                val bmp = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: return@runCatching
                // Put it back only if the wallpaper actually changed
                // inside Safe Mode: re-setting the captured picture when
                // nothing changed would recompress it and, with both
                // flags, overwrite a different lock-screen wallpaper.
                val stored = prefs(app).getLong("pre_safe_wallpaper_fp", 0L)
                val current = currentWallpaperBitmap(app)
                val unchanged = current != null && stored != 0L &&
                    wallpaperFingerprint(current) == stored
                current?.recycle()
                if (unchanged) {
                    bmp.recycle()
                    return@runCatching
                }
                runCatching {
                    android.app.WallpaperManager.getInstance(app).setBitmap(
                        bmp, null, true,
                        android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK
                    )
                    markOurWallpaperSet(app)
                }
                bmp.recycle()
            }
        }
    }

    // Features hidden behind the code: while on, their entry points disappear
    // and turning them back needs the code.
    fun lockHidesAi(context: Context): Boolean = prefs(context).getBoolean("lock_hide_ai", false)
    fun setLockHidesAi(context: Context, on: Boolean) = prefs(context).edit().putBoolean("lock_hide_ai", on).apply()
    fun lockHidesAiImage(context: Context): Boolean = prefs(context).getBoolean("lock_hide_ai_image", false)
    fun setLockHidesAiImage(context: Context, on: Boolean) = prefs(context).edit().putBoolean("lock_hide_ai_image", on).apply()

    // Is a feature currently hidden behind the code (locked area)?
    fun aiHiddenBySafe(context: Context): Boolean = safeLocked(context) && lockHidesAi(context)
    fun aiImageHiddenBySafe(context: Context): Boolean = safeLocked(context) && lockHidesAiImage(context)

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    // -- Scheduled / timed tasks ---------------------------------------------

    data class ScheduledTask(
        val id: String,
        val prompt: String,
        val triggerEpochMs: Long,
        val daily: Boolean = false,
        val agent: Boolean = false
    )

    fun tasks(context: Context): List<ScheduledTask> {
        val raw = prefs(context).getString("tasks", null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                ScheduledTask(o.optString("id"), o.optString("prompt"), o.optLong("trigger"),
                    o.optBoolean("daily"), o.optBoolean("agent"))
            }
        }.getOrDefault(emptyList())
    }

    fun saveTasks(context: Context, tasks: List<ScheduledTask>) {
        val arr = JSONArray()
        tasks.forEach { t ->
            arr.put(JSONObject().put("id", t.id).put("prompt", t.prompt).put("trigger", t.triggerEpochMs)
                .put("daily", t.daily).put("agent", t.agent))
        }
        prefs(context).edit().putString("tasks", arr.toString()).apply()
    }

    fun addTask(context: Context, task: ScheduledTask) = saveTasks(context, tasks(context) + task)
    fun removeTask(context: Context, id: String) = saveTasks(context, tasks(context).filterNot { it.id == id })

    // -- AI feed posts --------------------------------------------------------

    data class AiPost(
        val title: String,
        val body: String,
        val imagePrompt: String,
        val ts: Long = System.currentTimeMillis(),
        // The generated picture that belongs to the post, if it has one.
        val imageFile: String = "",
        // A picture URL the AI embedded in the post itself, if it gave one.
        val imageUrl: String = ""
    )

    fun posts(context: Context): List<AiPost> {
        val raw = prefs(context).getString("ai_posts", null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                AiPost(
                    o.optString("title"), o.optString("body"), o.optString("image"),
                    o.optLong("ts"), o.optString("imageFile"), o.optString("imageUrl")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun addPost(context: Context, post: AiPost) {
        val all = (listOf(post) + posts(context)).take(30)
        val arr = JSONArray()
        all.forEach { p ->
            arr.put(
                JSONObject().put("title", p.title).put("body", p.body).put("image", p.imagePrompt)
                    .put("ts", p.ts).put("imageFile", p.imageFile).put("imageUrl", p.imageUrl)
            )
        }
        prefs(context).edit().putString("ai_posts", arr.toString()).apply()
    }

    fun postImagesDir(context: Context): java.io.File =
        java.io.File(context.filesDir, "ai_post_images").apply { mkdirs() }

    // Gives a post its picture: the internet image the AI embedded when it
    // gave a direct URL (downloaded and kept with the post), else a picture
    // generated from the post's IMAGE line. Call off the main thread.
    suspend fun attachPostImage(context: Context, post: AiPost): Boolean {
        val dir = postImagesDir(context)
        val file = java.io.File(dir, "post_${post.ts}.img")
        val url = post.imageUrl.trim()
        if (url.startsWith("http://") || url.startsWith("https://")) {
            val bytes = runCatching {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 15_000; conn.readTimeout = 25_000
                conn.setRequestProperty("User-Agent", "Strata-Launcher")
                try {
                    conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty() && bytes.size <= 10_000_000) {
                // Stored downscaled: the raw download can be a 45-megapixel
                // photo whose decoded form crashes the feed's canvas.
                val scaled = NovaMedia.decodeSampledBytes(bytes, 1280)
                if (scaled != null) {
                    return runCatching {
                        val out = java.io.ByteArrayOutputStream()
                        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                        scaled.recycle()
                        file.writeBytes(out.toByteArray())
                        setPostImage(context, post.ts, file.absolutePath)
                        true
                    }.getOrDefault(false)
                }
            }
        }
        val generated = AiClient.generateImageBytes(context, post.imagePrompt).getOrNull()
            ?: return false
        val scaledGenerated = NovaMedia.decodeSampledBytes(generated, 1280)
        return runCatching {
            if (scaledGenerated != null) {
                val out = java.io.ByteArrayOutputStream()
                scaledGenerated.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                scaledGenerated.recycle()
                file.writeBytes(out.toByteArray())
            } else {
                file.writeBytes(generated)
            }
            setPostImage(context, post.ts, file.absolutePath)
            true
        }.getOrDefault(false)
    }

    // Attaches a generated picture to the post stamped `ts`.
    fun setPostImage(context: Context, ts: Long, path: String) {
        val all = posts(context).map { if (it.ts == ts) it.copy(imageFile = path) else it }
        val arr = JSONArray()
        all.forEach { p ->
            arr.put(
                JSONObject().put("title", p.title).put("body", p.body).put("image", p.imagePrompt)
                    .put("ts", p.ts).put("imageFile", p.imageFile).put("imageUrl", p.imageUrl)
            )
        }
        prefs(context).edit().putString("ai_posts", arr.toString()).apply()
    }

    // -- Keyboard shortcuts ----------------------------------------------------
    // A physical key (or two together) doing a launcher action: single tap,
    // double tap, triple tap, hold, or a chord. Run by the accessibility
    // service, which is also where the bindings are read.

    data class KeyBinding(
        val id: String,
        val keyCode: Int,
        val keyLabel: String,
        val mode: String, // SINGLE, DOUBLE, TRIPLE, HOLD, CHORD
        val holdMs: Int = 1000,
        val secondKeyCode: Int = -1,
        val secondKeyLabel: String = "",
        val action: String = "",
        val payload: String = ""
    ) {
        companion object {
            // Number keys are T9 keys: KEYCODE_0..9 (7..16) and the numpad
            // (144..153) always read "T9 <n>", whatever an older label stored.
            fun t9Label(code: Int, stored: String): String = when (code) {
                in 7..16 -> "T9 ${code - 7}"
                in 144..153 -> "T9 numpad ${code - 144}"
                else -> stored
            }
        }
        fun describe(): String {
            val what = when (mode) {
                "DOUBLE" -> "double tap"
                "TRIPLE" -> "triple tap"
                "HOLD" -> "hold ${"%.1f".format(holdMs / 1000f)}s"
                "CHORD" -> "with ${t9Label(secondKeyCode, secondKeyLabel)} together"
                else -> "tap"
            }
            return "${t9Label(keyCode, keyLabel)} — $what"
        }
    }

    fun keyBindings(context: Context): List<KeyBinding> {
        val raw = prefs(context).getString("key_bindings", null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                KeyBinding(
                    id = o.optString("id"),
                    keyCode = o.optInt("key"),
                    keyLabel = o.optString("label"),
                    mode = o.optString("mode", "SINGLE"),
                    holdMs = o.optInt("holdMs", 1000),
                    secondKeyCode = o.optInt("second", -1),
                    secondKeyLabel = o.optString("secondLabel"),
                    action = o.optString("action"),
                    payload = o.optString("payload")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun setKeyBindings(context: Context, bindings: List<KeyBinding>) {
        val arr = JSONArray()
        bindings.forEach { b ->
            arr.put(
                JSONObject()
                    .put("id", b.id).put("key", b.keyCode).put("label", b.keyLabel)
                    .put("mode", b.mode).put("holdMs", b.holdMs)
                    .put("second", b.secondKeyCode).put("secondLabel", b.secondKeyLabel)
                    .put("action", b.action).put("payload", b.payload)
            )
        }
        prefs(context).edit().putString("key_bindings", arr.toString()).apply()
    }

    // -- Zmanim alarms + widget blend + location cache -------------------------

    data class ZmanAlarm(
        val id: String,
        val zmanKey: String,
        val offsetMinutes: Int,
        val mode: String, // ONCE, DAILY, WEEKDAYS
        val days: Set<Int> = emptySet(), // 1=Sun..7=Sat for WEEKDAYS
        val onceEpochDay: Long = 0
    )

    fun zmanAlarms(context: Context): List<ZmanAlarm> {
        val raw = prefs(context).getString("zman_alarms", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val daysArr = o.optJSONArray("days") ?: JSONArray()
                ZmanAlarm(
                    id = o.optString("id"),
                    zmanKey = o.optString("zmanKey"),
                    offsetMinutes = o.optInt("offset"),
                    mode = o.optString("mode"),
                    days = (0 until daysArr.length()).map { daysArr.getInt(it) }.toSet(),
                    onceEpochDay = o.optLong("onceDay")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveZmanAlarms(context: Context, alarms: List<ZmanAlarm>) {
        val arr = JSONArray()
        alarms.forEach { a ->
            arr.put(JSONObject()
                .put("id", a.id).put("zmanKey", a.zmanKey).put("offset", a.offsetMinutes)
                .put("mode", a.mode).put("days", JSONArray(a.days.toList()))
                .put("onceDay", a.onceEpochDay))
        }
        prefs(context).edit().putString("zman_alarms", arr.toString()).apply()
    }

    fun addZmanAlarm(context: Context, alarm: ZmanAlarm) =
        saveZmanAlarms(context, zmanAlarms(context) + alarm)
    fun removeZmanAlarm(context: Context, id: String) =
        saveZmanAlarms(context, zmanAlarms(context).filterNot { it.id == id })

    // Whether a placed Strata widget blends into the wallpaper (no card).
    fun widgetBlend(context: Context, widgetId: Int): Boolean =
        widgetBlendAmount(context, widgetId) > 0 ||
            prefs(context).getBoolean("widget_blend_$widgetId", false)

    fun setWidgetBlend(context: Context, widgetId: Int, blend: Boolean) =
        prefs(context).edit().putBoolean("widget_blend_$widgetId", blend).apply()

    // How much a widget blends into the wallpaper, 0 (card) to 100 (none).
    fun widgetBlendAmount(context: Context, widgetId: Int): Int =
        prefs(context).getInt("widget_blend_amount_$widgetId", 0)

    fun setWidgetBlendAmount(context: Context, widgetId: Int, amount: Int) {
        prefs(context).edit().putInt("widget_blend_amount_$widgetId", amount.coerceIn(0, 100)).apply()
        // An old boolean blend would override a new 0.
        if (amount <= 0) prefs(context).edit().putBoolean("widget_blend_$widgetId", false).apply()
    }

    // Last known location (so widgets/alarms keep working between fixes).
    fun saveLastLocation(context: Context, lat: Double, lon: Double) {
        prefs(context).edit().putString("last_latlon", "$lat,$lon").apply()
    }
    fun cachedLocation(context: Context): GeoWeather.LatLon? {
        val raw = prefs(context).getString("last_latlon", null) ?: return null
        val parts = raw.split(',')
        val lat = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        val lon = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
        return GeoWeather.LatLon(lat, lon)
    }

    // -- Habit history ---------------------------------------------------------
    // "key|hourOfDay|dayOfWeek(1=Sun..7)|epochMs" per recorded launch.

    fun recordLaunch(context: Context, key: String) {
        val now = java.util.Calendar.getInstance()
        val entry = "$key|${now.get(java.util.Calendar.HOUR_OF_DAY)}|${now.get(java.util.Calendar.DAY_OF_WEEK)}|${now.timeInMillis}"
        val current = habitLog(context).toMutableList()
        current.add(entry)
        while (current.size > HABIT_MAX) current.removeAt(0)
        prefs(context).edit().putString("habit_log", current.joinToString("\n")).apply()
    }

    fun habitLog(context: Context): List<String> =
        prefs(context).getString("habit_log", "").orEmpty().split("\n").filter { it.isNotBlank() }

    // Apps predicted for right now: same hour scores most, same weekday next.
    fun predictedApps(context: Context, limit: Int = 4): List<String> {
        val now = java.util.Calendar.getInstance()
        val hour = now.get(java.util.Calendar.HOUR_OF_DAY)
        val dow = now.get(java.util.Calendar.DAY_OF_WEEK)
        val scores = HashMap<String, Int>()
        habitLog(context).forEach { entry ->
            val parts = entry.split("|")
            if (parts.size < 3) return@forEach
            val key = parts[0]
            val h = parts[1].toIntOrNull() ?: return@forEach
            val d = parts[2].toIntOrNull() ?: return@forEach
            val hourGap = kotlin.math.abs(h - hour).let { minOf(it, 24 - it) }
            var score = 0
            if (hourGap == 0) score += 4 else if (hourGap == 1) score += 2 else if (hourGap <= 3) score += 1
            if (d == dow) score += 2
            if (score > 0) scores[key] = (scores[key] ?: 0) + score
        }
        return scores.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }

    // -- Wallpaper options -----------------------------------------------------

    fun wallpaperOptionsDir(context: Context): File =
        File(context.filesDir, "wallpaper_options").apply { mkdirs() }

    fun dynamicLastDay(context: Context): String = prefs(context).getString("dynamic_wallpaper_day", "").orEmpty()
    fun setDynamicLastDay(context: Context, day: String) = prefs(context).edit().putString("dynamic_wallpaper_day", day).apply()

    // -- Notifications ---------------------------------------------------------

    fun notifyAi(context: Context, title: String, body: String, id: Int = 4101) {
        ensureChannel(context)
        val intent = android.content.Intent(context, AiActivity::class.java)
        val pi = android.app.PendingIntent.getActivity(
            context, id, intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body.take(140))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(context).notify(id, notification)
        }
    }

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Strata AI", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "AI replies, agent results and scheduled tasks" }
            )
        }
    }

    private const val CHANNEL = "supernova_ai"
    private const val BLUR_PERCENT_MAX = 100
    // The packed wallpaper choice: the six flags, then the shared blur, then
    // each area's own level (see weatherWpChoice).
    private const val PACKED_AMOUNT = 6
    private const val PACKED_HOME_AMOUNT = 7
    private const val PACKED_LOCK_AMOUNT = 8
    private const val PACKED_DRAWER_AMOUNT = 9
    private const val HABIT_MAX = 2000
}
