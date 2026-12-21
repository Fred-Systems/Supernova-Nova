package com.supernova.launcher.features

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

// Provider definitions and the wire calls. Everything OpenAI-shaped speaks
// /chat/completions and /models; Anthropic and Gemini have their own shapes;
// Pollinations is the free, no-sign-up default and needs no key at all.
enum class AiProvider(
    val label: String,
    val baseUrl: String,
    val needsKey: Boolean,
    val style: Style,
    val keyHint: String = ""
) {
    POLLINATIONS("Pollinations (free, no sign-up)", "https://text.pollinations.ai", false, Style.POLLINATIONS),
    OPENAI("OpenAI", "https://api.openai.com/v1", true, Style.OPENAI, "sk-..."),
    ANTHROPIC("Claude (Anthropic)", "https://api.anthropic.com/v1", true, Style.ANTHROPIC, "sk-ant-..."),
    GEMINI("Gemini (Google)", "https://generativelanguage.googleapis.com/v1beta", true, Style.GEMINI, "AIza..."),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", true, Style.OPENAI, "sk-or-..."),
    NVIDIA("NVIDIA NIM", "https://integrate.api.nvidia.com/v1", true, Style.OPENAI, "nvapi-..."),
    GROQ("Groq", "https://api.groq.com/openai/v1", true, Style.OPENAI, "gsk_..."),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1", true, Style.OPENAI),
    MISTRAL("Mistral", "https://api.mistral.ai/v1", true, Style.OPENAI),
    TOGETHER("Together", "https://api.together.xyz/v1", true, Style.OPENAI),
    CUSTOM("Custom (OpenAI-compatible)", "", true, Style.OPENAI, "https://your-host/v1");

    enum class Style { OPENAI, ANTHROPIC, GEMINI, POLLINATIONS }

    fun base(context: Context): String =
        if (this == CUSTOM) FeatureStore.customBaseUrl(context).trimEnd('/') else baseUrl

    companion object {
        fun of(id: String): AiProvider = entries.firstOrNull { it.name == id } ?: POLLINATIONS
        val freeDefaultModel = "openai"
    }
}

data class AiMessage(
    val role: String,
    val text: String,
    // An attached image (base64), only ever on the latest user message.
    val imageMime: String = "",
    val imageBase64: String = "",
    // Further attached images (PDF pages after the first), mime to base64.
    val extraImages: List<Pair<String, String>> = emptyList()
)

// Something the user attached to a chat message: an image the model can see,
// a text file whose contents ride along, or a file only named.
data class AiAttachment(
    val name: String,
    val mime: String,
    val imageBase64: String = "",
    val textContent: String = "",
    val sizeBytes: Long = 0L,
    // Further page images (PDF pages after the first), mime to base64.
    val extraImages: List<Pair<String, String>> = emptyList()
)

object AiClient {

    // The model the UI should treat as current when none was picked yet.
    fun defaultModel(provider: AiProvider, saved: String): String = saved.ifBlank {
        when (provider) {
            AiProvider.POLLINATIONS -> "openai"
            AiProvider.ANTHROPIC -> "claude-sonnet-4-5"
            AiProvider.GEMINI -> "gemini-3.5-flash-lite"
            AiProvider.OPENROUTER -> "openrouter/auto"
            AiProvider.NVIDIA -> "meta/llama-3.3-70b-instruct"
            AiProvider.GROQ -> "llama-3.3-70b-versatile"
            AiProvider.DEEPSEEK -> "deepseek-chat"
            AiProvider.MISTRAL -> "mistral-large-latest"
            AiProvider.TOGETHER -> "meta-llama/Llama-3.3-70B-Instruct-Turbo"
            else -> if (provider.needsKey) "gpt-4o-mini" else "openai"
        }
    }

    suspend fun fetchModels(context: Context, provider: AiProvider, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (provider.style) {
                    AiProvider.Style.POLLINATIONS -> {
                        val body = httpGet("https://text.pollinations.ai/models")
                        val arr = JSONArray(body)
                        (0 until arr.length()).mapNotNull { i ->
                            val o = arr.optJSONObject(i) ?: return@mapNotNull null
                            o.optString("name").ifBlank { null }
                        }.ifEmpty { listOf("openai", "openai-large", "mistral") }
                    }
                    AiProvider.Style.ANTHROPIC -> {
                        val body = httpGet("${provider.base(context)}/models", headers = anthropicHeaders(apiKey))
                        val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
                        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.optString("id")?.ifBlank { null } }
                    }
                    AiProvider.Style.GEMINI -> {
                        val body = httpGet("${provider.base(context)}/models?pageSize=200&key=${URLEncoder.encode(apiKey, "UTF-8")}")
                        val arr = JSONObject(body).optJSONArray("models") ?: JSONArray()
                        (0 until arr.length()).mapNotNull { i ->
                            arr.optJSONObject(i)?.optString("name")?.removePrefix("models/")?.ifBlank { null }
                        }.filter { it.startsWith("gemini") }
                    }
                    else -> {
                        val body = httpGet("${provider.base(context)}/models", headers = bearer(apiKey))
                        val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
                        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.optString("id")?.ifBlank { null } }
                            .sorted()
                    }
                }
            }
        }

    suspend fun chat(
        context: Context,
        provider: AiProvider,
        apiKey: String,
        model: String,
        system: String,
        messages: List<AiMessage>
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanModel = defaultModel(provider, model)
            when (provider.style) {
                AiProvider.Style.POLLINATIONS -> pollinationsChat(cleanModel, system, messages)
                AiProvider.Style.ANTHROPIC -> anthropicChat(provider, apiKey, cleanModel, system, messages)
                AiProvider.Style.GEMINI -> geminiChat(provider, apiKey, cleanModel, system, messages)
                else -> {
                    val base = provider.base(context)
                    if (base.isBlank()) throw IllegalStateException("Add your server address in provider settings")
                    openAiChat(
                        base.trimEnd('/'), apiKey, cleanModel, system, messages,
                        thinking = FeatureStore.thinkingLevel(context, provider.name)
                    )
                }
            }
        }
    }

    private fun pollinationsChat(model: String, system: String, messages: List<AiMessage>): String {
        val all = mutableListOf<AiMessage>()
        if (system.isNotBlank()) all += AiMessage("system", system)
        all += messages
        val payload = JSONObject()
            .put("model", model)
            .put("private", true)
            .put("messages", JSONArray(all.map { JSONObject().put("role", it.role).put("content", it.text) }))
        val body = httpPost("https://text.pollinations.ai/", payload.toString(), emptyMap())
        // The endpoint answers plain text; guard against a JSON wrapper.
        return if (body.trimStart().startsWith("{")) {
            runCatching {
                val o = JSONObject(body)
                o.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content")?.ifBlank { null }
                    ?: o.optString("response").ifBlank { body }
            }.getOrDefault(body)
        } else body
    }

    private fun openAiChat(
        base: String, key: String, model: String, system: String, messages: List<AiMessage>,
        thinking: String = ""
    ): String {
        val all = mutableListOf<AiMessage>()
        if (system.isNotBlank()) all += AiMessage("system", system)
        all += messages
        val payload = JSONObject()
            .put("model", model)
            .put("messages", JSONArray(all.map { msg ->
                val content: Any = if (msg.imageBase64.isNotBlank()) {
                    val arr = JSONArray()
                        .put(JSONObject().put("type", "text").put("text", msg.text))
                        .put(JSONObject().put("type", "image_url").put("image_url",
                            JSONObject().put("url", "data:${msg.imageMime};base64,${msg.imageBase64}")))
                    msg.extraImages.forEach { (mime, data) ->
                        arr.put(JSONObject().put("type", "image_url").put("image_url",
                            JSONObject().put("url", "data:$mime;base64,$data")))
                    }
                    arr
                } else msg.text
                JSONObject().put("role", msg.role).put("content", content)
            }))
        // Providers that take a reasoning effort get the level the user set;
        // the ones that don't ignore it.
        if (thinking.isNotBlank()) payload.put("reasoning_effort", thinking.lowercase())
        val body = httpPost("$base/chat/completions", payload.toString(), bearer(key))
        val choices = JSONObject(body).optJSONArray("choices") ?: throw IllegalStateException("No reply from provider")
        return choices.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
            .ifBlank { choices.optJSONObject(0)?.optJSONObject("delta")?.optString("content").orEmpty() }
            .ifBlank { throw IllegalStateException("Empty reply from provider") }
    }

    private fun anthropicChat(p: AiProvider, key: String, model: String, system: String, messages: List<AiMessage>): String {
        val payload = JSONObject()
            .put("model", model)
            .put("max_tokens", 4096)
            .put("messages", JSONArray(messages.map { msg ->
                val content: Any = if (msg.imageBase64.isNotBlank()) {
                    val arr = JSONArray()
                        .put(JSONObject().put("type", "image").put("source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", msg.imageMime)
                                .put("data", msg.imageBase64)))
                    msg.extraImages.forEach { (mime, data) ->
                        arr.put(JSONObject().put("type", "image").put("source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", mime)
                                .put("data", data)))
                    }
                    arr.put(JSONObject().put("type", "text").put("text", msg.text))
                    arr
                } else msg.text
                JSONObject()
                    .put("role", if (msg.role == "assistant") "assistant" else "user")
                    .put("content", content)
            }))
        if (system.isNotBlank()) payload.put("system", system)
        val body = httpPost("${p.baseUrl}/messages", payload.toString(), anthropicHeaders(key))
        val content = JSONObject(body).optJSONArray("content") ?: JSONArray()
        return (0 until content.length()).mapNotNull { i ->
            val o = content.optJSONObject(i)
            if (o?.optString("type") == "text") o.optString("text") else null
        }.joinToString("\n").ifBlank { throw IllegalStateException("Empty reply from Claude") }
    }

    private fun geminiChat(p: AiProvider, key: String, model: String, system: String, messages: List<AiMessage>): String {
        val contents = JSONArray(messages.map { msg ->
            val parts = JSONArray().put(JSONObject().put("text", msg.text))
            if (msg.imageBase64.isNotBlank()) {
                parts.put(JSONObject().put("inline_data",
                    JSONObject()
                        .put("mime_type", msg.imageMime)
                        .put("data", msg.imageBase64)))
                msg.extraImages.forEach { (mime, data) ->
                    parts.put(JSONObject().put("inline_data",
                        JSONObject()
                            .put("mime_type", mime)
                            .put("data", data)))
                }
            }
            JSONObject()
                .put("role", if (msg.role == "assistant") "model" else "user")
                .put("parts", parts)
        })
        val payload = JSONObject().put("contents", contents)
        if (system.isNotBlank()) {
            payload.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }
        val url = "${p.baseUrl}/models/${URLEncoder.encode(model, "UTF-8")}:generateContent?key=${URLEncoder.encode(key, "UTF-8")}"
        val body = httpPost(url, payload.toString(), emptyMap())
        val candidates = JSONObject(body).optJSONArray("candidates") ?: throw IllegalStateException("No reply from Gemini")
        val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        return (0 until parts.length()).mapNotNull { i -> parts.optJSONObject(i)?.optString("text")?.ifBlank { null } }
            .joinToString("\n").ifBlank { throw IllegalStateException("Empty reply from Gemini") }
    }

    // Free image generation: Pollinations, no key, no sign-up.
    fun imageUrl(
        prompt: String, width: Int = 1080, height: Int = 1920,
        seed: Int = (0..999999).random(), model: String = "flux"
    ): String {
        val encoded = URLEncoder.encode(prompt.trim(), "UTF-8").replace("+", "%20")
        return "https://image.pollinations.ai/prompt/$encoded" +
            "?width=$width&height=$height&seed=$seed&nologo=true&model=$model"
    }

    private fun genImageUrl(prompt: String, seed: Int): String {
        val encoded = URLEncoder.encode(prompt.trim(), "UTF-8").replace("+", "%20")
        return "https://gen.pollinations.ai/image/$encoded" +
            "?width=1080&height=1920&seed=$seed&model=flux&nologo=true"
    }

    // Generate with the chosen provider when it has a key (OpenAI-shaped
    // image endpoints), otherwise the free Pollinations chain.
    suspend fun generateImageBytes(
        context: Context, prompt: String, onStatus: (String) -> Unit = {}
    ): Result<ByteArray> {
        // Images can use a provider of their own; the chat one otherwise.
        val provider = AiProvider.of(
            FeatureStore.imageProviderId(context).ifBlank { FeatureStore.providerId(context) }
        )
        val key = FeatureStore.apiKey(context, provider.name)
        if (provider.needsKey && key.isNotBlank() && provider.style == AiProvider.Style.OPENAI) {
            val model = FeatureStore.imageModel(context, provider.name)
                .ifBlank { if (provider == AiProvider.OPENROUTER) "openai/dall-e-3" else "dall-e-3" }
            val viaProvider = runCatching {
                val base = provider.base(context)
                if (base.isBlank()) throw IllegalStateException("Add your server address first")
                val payload = JSONObject()
                    .put("model", model)
                    .put("prompt", prompt)
                    .put("n", 1)
                    .put("size", "1024x1792")
                    .put("response_format", "b64_json")
                val body = httpPost("$base/images/generations", payload.toString(), bearer(key))
                val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
                val first = data.optJSONObject(0) ?: throw IllegalStateException("No image returned")
                val b64 = first.optString("b64_json")
                if (b64.isNotBlank()) android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                else fetchBytes(first.optString("url")).getOrThrow()
            }
            if (viaProvider.isSuccess) return viaProvider
            onStatus("That provider could not generate the image — trying the free service…")
        }
        // The model the user picked for images, also on the free service.
        val freeModel = FeatureStore.imageModel(context, AiProvider.POLLINATIONS.name)
            .ifBlank { FeatureStore.imageModel(context, provider.name) }
            .ifBlank { "flux" }
        return fetchImageBytes(prompt, onStatus, model = freeModel)
    }

    suspend fun fetchBytes(url: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching { httpBytes(url) }
    }

    // The free image service answers 503 (busy) and 402 (allowance) in
    // turns, so generation walks a small chain — fresh seeds, the turbo
    // model, then the gen endpoint — with pauses between attempts.
    suspend fun fetchImageBytes(
        prompt: String,
        onStatus: (String) -> Unit = {},
        model: String = "flux"
    ): Result<ByteArray> {
        val attempts = listOf(
            "the standard model" to imageUrl(prompt, model = model),
            "a fresh seed" to imageUrl(prompt, model = model),
            "the turbo model" to imageUrl(prompt, model = "turbo"),
            "the alternate endpoint" to genImageUrl(prompt, (0..999999).random()),
            "the standard model again" to imageUrl(prompt, model = model)
        )
        var lastError: Throwable? = null
        attempts.forEachIndexed { index, (label, url) ->
            if (index > 0) {
                // The free Classic API allows one image every 45 seconds
                // per IP: a 402 means wait out the slot, not hammer it.
                val limited = httpCodeOf(lastError) == "402"
                onStatus(
                    if (limited) {
                        "The free service allows one image every 45 seconds — " +
                            "waiting, then trying $label..."
                    } else {
                        "The free image service is busy — trying $label..."
                    }
                )
                kotlinx.coroutines.delay(if (limited) 45_000L else 3_000L)
            }
            val result = fetchBytes(url)
            if (result.isSuccess) return result
            lastError = result.exceptionOrNull()
        }
        return Result.failure(
            IllegalStateException(
                "The free image service stayed busy (HTTP ${httpCodeOf(lastError)}). " +
                    "It allows one image every 45 seconds — wait a bit and generate again."
            )
        )
    }

    private fun httpCodeOf(error: Throwable?): String =
        error?.message?.substringAfter("HTTP ", "")?.substringBefore(" ", "")?.take(3).orEmpty()

    // -- HTTP plumbing --------------------------------------------------------

    private fun bearer(key: String): Map<String, String> =
        if (key.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $key")

    private fun anthropicHeaders(key: String): Map<String, String> = mapOf(
        "x-api-key" to key,
        "anthropic-version" to "2023-06-01"
    )

    private fun open(url: String, method: String, headers: Map<String, String>): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = 120_000
        conn.setRequestProperty("Accept", "application/json, text/plain, */*")
        conn.setRequestProperty("User-Agent", "SupernovaNova/1.0")
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException("HTTP ${conn.responseCode}: ${text.take(300)}")
        }
        return text
    }

    private fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String {
        val conn = open(url, "GET", headers)
        try { return readBody(conn) } finally { conn.disconnect() }
    }

    private fun httpPost(url: String, json: String, headers: Map<String, String>): String {
        val conn = open(url, "POST", headers + mapOf("Content-Type" to "application/json"))
        conn.doOutput = true
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(json) }
            return readBody(conn)
        } finally { conn.disconnect() }
    }

    private fun httpBytes(url: String): ByteArray {
        val conn = open(url, "GET", emptyMap())
        try {
            conn.readTimeout = 180_000
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            return conn.inputStream.use { it.readBytes() }
        } finally { conn.disconnect() }
    }
}
