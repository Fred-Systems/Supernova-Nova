package com.supernova.launcher.features

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

// Everything the Nova layer keeps outside LauncherPrefs: secrets (provider
// keys, the Safe Mode code), conversation and memory state, scheduled tasks,
// feed posts and habit history. Deliberately device-local and never part of
// a backup export, so a shared backup cannot carry keys or the Safe code.
object FeatureStore {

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
        "Nova", "Supernova", "Aria", "Echo", "Orion", "Lyra", "Sage", "Vega",
        "Luna", "Milo", "Ivy", "Atlas", "Cleo", "Felix", "June", "Kai",
        "Maeve", "Noah", "Olive", "Theo", "Wren", "Zara", "Adam", "Maya",
        "Sol", "Nia", "Remy", "Tara"
    )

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

    // -- Small Nova toggles kept here, off LauncherPrefs (it is at the JVM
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
    // Hide the per-app "Lock app" option everywhere (offered in Nova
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
    // Packed as home,lock,drawer,homeBlur,lockBlur,drawerBlur (1/0).
    fun weatherWpChoice(context: Context): WallpaperChoice {
        val raw = prefs(context).getString("weather_wp_choice", null).orEmpty()
        val v = raw.split(',').map { it.trim() == "1" }
        return if (v.size == 6) WallpaperChoice(v[0], v[1], v[2], v[3], v[4], v[5])
        else WallpaperChoice()
    }
    private fun packChoice(choice: WallpaperChoice): String =
        listOf(choice.home, choice.lock, choice.drawer, choice.homeBlur, choice.lockBlur, choice.drawerBlur)
            .joinToString(",") { if (it) "1" else "0" }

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

    fun safeLocked(context: Context): Boolean = prefs(context).getBoolean("safe_locked", false)

    // The feed inside Safe Mode: off unless the admin turns it on in setup.
    fun safeFeedEnabled(context: Context): Boolean =
        prefs(context).getBoolean("safe_feed_enabled", false)
    fun setSafeFeedEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("safe_feed_enabled", enabled).apply()

    fun setSafeLocked(context: Context, locked: Boolean) {
        prefs(context).edit().putBoolean("safe_locked", locked).apply()
        // Locking or leaving Safe Mode both start with Settings locked.
        clearSettingsUnlock(context)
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
                conn.setRequestProperty("User-Agent", "Supernova-Nova")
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

    // Whether a placed Nova widget blends into the wallpaper (no card).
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
                NotificationChannel(CHANNEL, "Supernova AI", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "AI replies, agent results and scheduled tasks" }
            )
        }
    }

    private const val CHANNEL = "supernova_ai"
    private const val HABIT_MAX = 2000
}
