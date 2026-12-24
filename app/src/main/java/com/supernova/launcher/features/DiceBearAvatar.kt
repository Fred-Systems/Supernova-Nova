package com.supernova.launcher.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

// DiceBear artwork for the assistant's avatar: the official DiceBear API
// (https://www.dicebear.com), PNG renders (no SVG parser needed on device).
// A config is a style + seed + the style's options; the same config always
// renders the same face.
data class DiceBearConfig(
    val style: String,
    val seed: String,
    val options: Map<String, String> = emptyMap()
) {
    // The render URL at a square size in px. Kept in one place so the
    // preview grid, the chat card and the header always fetch identically.
    fun url(sizePx: Int = DEFAULT_SIZE_PX): String {
        val query = mutableListOf("seed=" + URLEncoder.encode(seed, "UTF-8"), "size=$sizePx")
        options.entries.sortedBy { it.key }.forEach { (key, value) ->
            query.add("$key=" + URLEncoder.encode(value, "UTF-8"))
        }
        return "https://api.dicebear.com/9.x/$style/png?" + query.joinToString("&")
    }

    fun cacheKey(sizePx: Int): String = "$style|$seed|${options.toSortedMap()}|$sizePx"

    fun toJson(): JSONObject {
        val json = JSONObject()
        json.put("style", style)
        json.put("seed", seed)
        val opts = JSONObject()
        options.forEach { (key, value) -> opts.put(key, value) }
        json.put("options", opts)
        return json
    }

    companion object {
        const val DEFAULT_SIZE_PX = 256

        // From a stored/LLM JSON object, validated against the known styles
        // and option names. Null when the style is not a DiceBear style.
        fun fromJson(json: JSONObject): DiceBearConfig? {
            val style = json.optString("style").trim().lowercase()
            if (style !in DiceBear.STYLES) return null
            val seed = json.optString("seed").trim().ifBlank { "Strata" }
            val options = mutableMapOf<String, String>()
            val opts = json.optJSONObject("options")
            if (opts != null) {
                val keys = opts.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = opts.optString(key).trim()
                    if (key in DiceBear.OPTIONS && value.isNotBlank()) {
                        options[key] = DiceBear.sanitizeOption(key, value)
                    }
                }
            }
            // Top-level fields the model sometimes puts beside the style
            // (backgroundColor as its own key) ride along the same way.
            for (key in DiceBear.OPTIONS) {
                val value = json.optString(key).trim()
                if (value.isNotBlank() && key !in options) {
                    options[key] = DiceBear.sanitizeOption(key, value)
                }
            }
            return DiceBearConfig(style, seed.take(MAX_SEED_LENGTH), options)
        }

        private const val MAX_SEED_LENGTH = 40
    }
}

// The DiceBear side: which styles exist, which options the API accepts,
// random suggestion batches, description-to-config mapping for the agent,
// and the fetch (memory + disk cache) behind them.
object DiceBear {

    // Every DiceBear 9.x style, lower-case as the API names them.
    val STYLES: Set<String> = setOf(
        "adventurer", "adventurer-neutral", "avataaars", "avataaars-neutral",
        "big-smile", "bottts", "bottts-neutral", "croodles", "croodles-neutral",
        "dylan", "fun-emoji", "icons", "identicon", "initials", "lorelei",
        "lorelei-neutral", "micah", "miniavs", "notionists", "notionists-neutral",
        "open-peeps", "personas", "pixel-art", "pixel-art-neutral", "rings",
        "shapes", "thumbs"
    )

    // Styles with faces in them, weighted toward the friendly end: the
    // random suggestion batches and the new-user default draw from these.
    val SUGGESTION_STYLES: List<String> = listOf(
        "adventurer", "big-smile", "bottts", "dylan", "lorelei", "micah",
        "notionists", "open-peeps", "personas", "pixel-art", "avataaars",
        "miniavs", "fun-emoji", "thumbs"
    )

    // Option names the DiceBear API accepts (core options plus the common
    // per-style ones; the API ignores any a style does not support, but
    // unknown names from a model are dropped here so a saved config stays
    // clean and portable).
    val OPTIONS: Set<String> = setOf(
        "backgroundColor", "backgroundType", "radius", "scale", "flip", "rotate",
        "eyes", "eyebrows", "mouth", "hair", "hairColor", "skinColor", "glasses",
        "earrings", "accessories", "accessoryColor", "facialHair", "body",
        "clothing", "clothingColor", "top", "topColor", "hat", "hatColor",
        "headwear", "face", "ears", "nose", "blush", "freckles"
    )

    private val BACKGROUND_PALETTE = listOf(
        "b6e3f4", "c0aede", "d1d4f9", "ffd5dc", "ffdfbf",
        "a7f3d0", "fde68a", "fca5a5", "bae6fd", "ddd6fe"
    )

    private val SEED_WORDS = listOf(
        "Strata", "Strata", "Pixel", "Orbit", "Comet", "Lumen", "Echo", "Vega",
        "Aurora", "Miso", "Pesto", "Bolt", "Clove", "Delta", "Ember", "Fern",
        "Garnet", "Halo", "Indigo", "Juniper", "Kite", "Lotus", "Mira", "Nimbus",
        "Onyx", "Paprika", "Quill", "Rune", "Sable", "Tundra", "Umber", "Vivid",
        "Willow", "Xenon", "Yarrow", "Zephyr", "Atlas", "Birch", "Cobalt", "Dahlia"
    )

    // Colour words (and a few hex-ish names) to DiceBear backgroundColor hex
    // (no leading '#', as the API wants it). First match in the text wins.
    private val COLOR_WORDS: Map<String, String> = mapOf(
        "blue" to "60a5fa", "purple" to "a78bfa", "violet" to "a78bfa",
        "pink" to "f9a8d4", "red" to "fca5a5", "orange" to "fdba74",
        "green" to "86efac", "teal" to "5eead4", "cyan" to "67e8f9",
        "yellow" to "fde68a", "gold" to "fcd34d", "brown" to "d6b48c",
        "gray" to "d1d5db", "grey" to "d1d5db", "black" to "374151",
        "dark" to "1f2937", "white" to "f9fafb", "peach" to "ffdfbf",
        "mint" to "a7f3d0", "lavender" to "ddd6fe", "sky" to "bae6fd"
    )

    // Description words to a style, first match wins (checked in order).
    private val STYLE_RULES: List<Pair<List<String>, String>> = listOf(
        listOf("pixel") to "pixel-art",
        listOf("robot", "bot", "android") to "bottts",
        listOf("emoji", "smiley") to "fun-emoji",
        listOf("thumb") to "thumbs",
        listOf("minimal", "simple", "flat") to "micah",
        listOf("cartoon", "cute", "character") to "adventurer",
        listOf("futuristic", "sci-fi", "scifi", "space") to "bottts",
        listOf("fantasy", "magical", "wizard") to "lorelei",
        listOf("professional", "person", "human", "woman", "man", "girl", "boy") to "personas",
        listOf("sketch", "doodle") to "notionists",
        listOf("abstract", "pattern") to "rings"
    )

    private const val MAX_SEED_LENGTH = 24
    private const val SEED_NUMBER_RANGE = 100
    private const val BACKGROUND_CHANCE_DENOMINATOR = 4
    private const val BATCH_GUARD_MULTIPLIER = 12
    private const val EYES_VARIANT_RANGE = 13
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val PNG_QUALITY = 100
    private const val MIN_HEX_LENGTH = 3
    private const val MAX_HEX_LENGTH = 8
    private const val MAX_RADIUS = 50
    private const val MAX_SCALE = 200
    private const val MAX_OPTION_LENGTH = 48

    // A plain seed word the user (or the assistant's name) can anchor on.
    fun defaultSeed(context: Context): String =
        FeatureStore.aiName(context).trim().ifBlank { "Strata" }.take(MAX_SEED_LENGTH)

    fun randomConfig(rng: Random = Random.Default, seed: String? = null): DiceBearConfig {
        val style = SUGGESTION_STYLES[rng.nextInt(SUGGESTION_STYLES.size)]
        val useSeed = seed?.takeIf { it.isNotBlank() }
            ?: SEED_WORDS[rng.nextInt(SEED_WORDS.size)] + rng.nextInt(SEED_NUMBER_RANGE)
        val options = mutableMapOf<String, String>()
        // Most suggestions carry a soft background; some go transparent.
        if (rng.nextInt(BACKGROUND_CHANCE_DENOMINATOR) != 0) {
            options["backgroundColor"] = BACKGROUND_PALETTE[rng.nextInt(BACKGROUND_PALETTE.size)]
        }
        options["radius"] = "50"
        return DiceBearConfig(style, useSeed, options)
    }

    // A batch of distinct random suggestions for the picker grid.
    fun randomBatch(count: Int, seed: String? = null): List<DiceBearConfig> {
        val seen = HashSet<String>()
        val batch = mutableListOf<DiceBearConfig>()
        var guard = 0
        while (batch.size < count && guard++ < count * BATCH_GUARD_MULTIPLIER) {
            val config = randomConfig(seed = seed)
            if (seen.add(config.cacheKey(DiceBearConfig.DEFAULT_SIZE_PX))) batch.add(config)
        }
        return batch
    }

    // The description a user/agent gave, turned into a config without a
    // model round trip: style keywords first, then a colour word for the
    // background. The seed keeps the design stable across follow-ups when
    // the caller passes the previous seed; with a base config (a follow-up
    // tweak), an aspect the words don't mention carries over from it.
    fun fromDescription(text: String, seed: String? = null, base: DiceBearConfig? = null): DiceBearConfig {
        val lower = text.lowercase()
        val style = STYLE_RULES.firstOrNull { (words, _) -> words.any { it in lower } }?.second
            ?: base?.style
            ?: SUGGESTION_STYLES[Random.nextInt(SUGGESTION_STYLES.size)]
        val options = mutableMapOf<String, String>()
        // Unmentioned aspects carry over from the base design on a tweak.
        if (base != null) options.putAll(base.options)
        val colorWord = COLOR_WORDS.keys.firstOrNull { it in lower }
        if (colorWord != null) options["backgroundColor"] = COLOR_WORDS.getValue(colorWord)
        if ("transparent" in lower) options.remove("backgroundColor")
        if ("different eyes" in lower || "new eyes" in lower) {
            options["eyes"] = "variant" + Random.nextInt(1, EYES_VARIANT_RANGE).toString().padStart(2, '0')
        }
        options["radius"] = "50"
        val useSeed = seed?.takeIf { it.isNotBlank() } ?: base?.seed ?: defaultSeedWord(text)
        return DiceBearConfig(style, useSeed, options)
    }

    // A stable seed from the description's own words (so "blue robot" keeps
    // its face between follow-ups), falling back to a suggestion word.
    private fun defaultSeedWord(text: String): String {
        val word = text.lowercase().split(Regex("[^a-z0-9]+")).firstOrNull { it.length > 2 }
        return word?.replaceFirstChar { it.titlecase() } ?: SEED_WORDS[Random.nextInt(SEED_WORDS.size)]
    }

    // One option value, clamped to what the API accepts for its key.
    fun sanitizeOption(key: String, value: String): String {
        val trimmed = value.trim().removePrefix("#")
        return when (key) {
            "backgroundColor", "hairColor", "skinColor", "clothingColor",
            "topColor", "hatColor", "accessoryColor" ->
                // A colour list ("b6e3f4,c0aede") or single hex; keep hexes only.
                trimmed.split(",").map { it.trim() }
                    .filter { hex ->
                        hex.length in MIN_HEX_LENGTH..MAX_HEX_LENGTH && hex.all { c ->
                            c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
                        }
                    }
                    .joinToString(",").ifBlank { trimmed }
            "radius" -> trimmed.toIntOrNull()?.coerceIn(0, MAX_RADIUS)?.toString() ?: "50"
            "scale" -> trimmed.toIntOrNull()?.coerceIn(0, MAX_SCALE)?.toString() ?: trimmed
            "rotate" -> trimmed.toIntOrNull()?.toString() ?: trimmed
            else -> trimmed.take(MAX_OPTION_LENGTH)
        }
    }

    // -- Fetching ------------------------------------------------------------

    private val memoryCache = ConcurrentHashMap<String, Bitmap>()

    private fun diskFile(context: Context, key: String): File {
        val dir = File(context.cacheDir, "dicebear").apply { mkdirs() }
        return File(dir, key.hashCode().toString() + ".png")
    }

    // The bitmap for a config at a size, from memory, then disk, then the
    // network. Null on any failure (offline, bad style): callers fall back
    // to the built-in avatar rather than showing nothing.
    fun fetchBitmap(context: Context, config: DiceBearConfig, sizePx: Int = DiceBearConfig.DEFAULT_SIZE_PX): Bitmap? {
        val key = config.cacheKey(sizePx)
        val file = diskFile(context, key)
        val cached = memoryCache[key]
            ?: decodeDisk(file)?.also { memoryCache[key] = it }
        return cached ?: fetchNetwork(config.url(sizePx))?.also { bitmap ->
            memoryCache[key] = bitmap
            runCatching {
                file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out) }
            }
        }
    }

    private fun decodeDisk(file: File): Bitmap? =
        if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null

    private fun fetchNetwork(url: String): Bitmap? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "StrataLauncher/1.0")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                null
            } else {
                connection.inputStream.use { input -> BitmapFactory.decodeStream(input) }
            }
        } catch (e: java.io.IOException) {
            com.supernova.launcher.Diagnostics.caught("dicebear fetch", e)
            null
        } finally {
            connection?.disconnect()
        }
    }
}
