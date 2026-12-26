package com.skydive.mobile.llm

import com.skydive.mobile.agent.AgentAction
import com.skydive.mobile.agent.ScreenSnapshot
import com.skydive.mobile.data.ApiProtocol
import com.skydive.mobile.data.OperatingMode
import com.skydive.mobile.data.PerceptionMode
import com.skydive.mobile.data.ProviderPreset
import com.skydive.mobile.data.SkydiveSettings
import com.skydive.mobile.data.TokenUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class LlmClient {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    data class RawLlmResult(
        val content: String,
        val usage: TokenUsage
    )

    data class LlmActionResponse(
        val action: AgentAction,
        val usage: TokenUsage
    )

    data class ConnectionTestResult(
        val success: Boolean,
        val latencyMs: Long,
        val detail: String,
        val usage: TokenUsage = TokenUsage()
    )

    suspend fun requestNextAction(
        settings: SkydiveSettings,
        goal: String,
        historyLines: List<String>,
        snapshot: ScreenSnapshot,
        steeringNote: String? = null
    ): LlmActionResponse = withContext(Dispatchers.IO) {
        val systemPrompt = buildSystemPrompt(settings)
        val userText = buildUserPrompt(goal, historyLines, snapshot, steeringNote, settings.operatingMode)
        val includeImage = settings.perceptionMode == PerceptionMode.VISION_AND_TREE &&
            !snapshot.screenshotBase64.isNullOrBlank()

        val rawResult = when (settings.protocol) {
            ApiProtocol.OPENAI_COMPAT -> callOpenAiCompatible(
                settings = settings,
                systemPrompt = systemPrompt,
                userText = userText,
                imageBase64 = if (includeImage) snapshot.screenshotBase64 else null
            )
            ApiProtocol.ANTHROPIC -> callAnthropic(
                settings = settings,
                systemPrompt = systemPrompt,
                userText = userText,
                imageBase64 = if (includeImage) snapshot.screenshotBase64 else null
            )
        }

        LlmActionResponse(
            action = ActionJsonParser.parse(rawResult.content),
            usage = rawResult.usage
        )
    }

    suspend fun testConnection(settings: SkydiveSettings): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            try {
                val res = when (settings.protocol) {
                    ApiProtocol.OPENAI_COMPAT -> callOpenAiCompatible(
                        settings = settings,
                        systemPrompt = "Reply with a short 3-word greeting.",
                        userText = "Ping from Skydive Mobile.",
                        imageBase64 = null
                    )
                    ApiProtocol.ANTHROPIC -> callAnthropic(
                        settings = settings,
                        systemPrompt = "Reply with a short 3-word greeting.",
                        userText = "Ping from Skydive Mobile.",
                        imageBase64 = null
                    )
                }
                val elapsed = System.currentTimeMillis() - start
                ConnectionTestResult(
                    success = true,
                    latencyMs = elapsed,
                    detail = res.content.trim().take(120),
                    usage = res.usage
                )
            } catch (e: Exception) {
                val elapsed = System.currentTimeMillis() - start
                ConnectionTestResult(
                    success = false,
                    latencyMs = elapsed,
                    detail = e.message ?: e.javaClass.simpleName
                )
            }
        }

    private fun callOpenAiCompatible(
        settings: SkydiveSettings,
        systemPrompt: String,
        userText: String,
        imageBase64: String?
    ): RawLlmResult {
        val endpoint = resolveOpenAiEndpoint(settings.baseUrl)
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))

        val userMessage = JSONObject().put("role", "user")
        if (imageBase64 != null) {
            val contentParts = JSONArray()
            contentParts.put(JSONObject().put("type", "text").put("text", userText))
            contentParts.put(
                JSONObject()
                    .put("type", "image_url")
                    .put(
                        "image_url",
                        JSONObject()
                            .put("url", "data:image/jpeg;base64,$imageBase64")
                            .put("detail", "auto")
                    )
            )
            userMessage.put("content", contentParts)
        } else {
            userMessage.put("content", userText)
        }
        messages.put(userMessage)

        val payload = JSONObject()
            .put("model", settings.model.trim())
            .put("messages", messages)
            .put("temperature", 0.2)
            .put("max_tokens", 1024)

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")

        if (settings.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${settings.apiKey.trim()}")
        }
        if (settings.provider == ProviderPreset.OPENROUTER) {
            reqBuilder.header("HTTP-Referer", "https://github.com/DouglasHSK/Skydive")
            reqBuilder.header("X-Title", "Skydive Mobile")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: ${extractErrorMessage(bodyStr)}")
            }
            val root = JSONObject(bodyStr)
            val usage = parseOpenAiUsage(root.optJSONObject("usage"))
            val choices = root.optJSONArray("choices")
                ?: throw IOException("Missing choices in response")
            if (choices.length() == 0) throw IOException("Empty choices array")
            val message = choices.getJSONObject(0).optJSONObject("message")
                ?: throw IOException("Missing message in choice")
            val content = message.opt("content")
            val text = when (content) {
                is String -> content
                is JSONArray -> buildString {
                    for (i in 0 until content.length()) {
                        val part = content.optJSONObject(i)
                        if (part != null && part.optString("type") == "text") {
                            append(part.optString("text"))
                        }
                    }
                }
                else -> message.optString("content", "")
            }
            return RawLlmResult(text, usage)
        }
    }

    private fun callAnthropic(
        settings: SkydiveSettings,
        systemPrompt: String,
        userText: String,
        imageBase64: String?
    ): RawLlmResult {
        val endpoint = resolveAnthropicEndpoint(settings.baseUrl)
        val contentParts = JSONArray()
        if (imageBase64 != null) {
            contentParts.put(
                JSONObject()
                    .put("type", "image")
                    .put(
                        "source",
                        JSONObject()
                            .put("type", "base64")
                            .put("media_type", "image/jpeg")
                            .put("data", imageBase64)
                    )
            )
        }
        contentParts.put(JSONObject().put("type", "text").put("text", userText))

        val messages = JSONArray().put(
            JSONObject()
                .put("role", "user")
                .put("content", contentParts)
        )

        val payload = JSONObject()
            .put("model", settings.model.trim())
            .put("max_tokens", 1024)
            .put("system", systemPrompt)
            .put("messages", messages)

        val req = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("x-api-key", settings.apiKey.trim())
            .header("anthropic-version", "2023-06-01")
            .build()

        httpClient.newCall(req).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: ${extractErrorMessage(bodyStr)}")
            }
            val root = JSONObject(bodyStr)
            val usage = parseAnthropicUsage(root.optJSONObject("usage"))
            val contentArray = root.optJSONArray("content")
                ?: throw IOException("Missing content in Anthropic response")
            val text = buildString {
                for (i in 0 until contentArray.length()) {
                    val block = contentArray.optJSONObject(i)
                    if (block != null && block.optString("type") == "text") {
                        append(block.optString("text"))
                    }
                }
            }
            return RawLlmResult(text, usage)
        }
    }

    private fun extractErrorMessage(body: String): String {
        return try {
            val obj = JSONObject(body)
            val err = obj.opt("error")
            when (err) {
                is JSONObject -> err.optString("message", body.take(200))
                is String -> err
                else -> obj.optString("message", body.take(200))
            }
        } catch (_: Exception) {
            body.take(200).ifBlank { "Unknown API error" }
        }
    }

    companion object {
        fun resolveOpenAiEndpoint(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return when {
                clean.endsWith("/chat/completions") -> clean
                clean.endsWith("/v1") || clean.endsWith("/openai") -> "$clean/chat/completions"
                else -> "$clean/chat/completions"
            }
        }

        fun resolveAnthropicEndpoint(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return when {
                clean.endsWith("/messages") -> clean
                clean.endsWith("/v1") -> "$clean/messages"
                else -> "$clean/v1/messages"
            }
        }

        fun parseOpenAiUsage(usageObj: JSONObject?): TokenUsage {
            if (usageObj == null) return TokenUsage()
            val promptTokens = usageObj.optLong("prompt_tokens", usageObj.optLong("input_tokens", 0L))
            val completionTokens = usageObj.optLong("completion_tokens", usageObj.optLong("output_tokens", 0L))
            val deepSeekCacheHit = usageObj.optLong("prompt_cache_hit_tokens", -1L)
            val detailsCached = usageObj.optJSONObject("prompt_tokens_details")?.optLong("cached_tokens", 0L) ?: 0L
            val cached = if (deepSeekCacheHit >= 0L) deepSeekCacheHit else detailsCached
            val reportedCost = if (usageObj.has("cost") && !usageObj.isNull("cost")) {
                usageObj.optDouble("cost", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 }
            } else {
                null
            }
            return TokenUsage(
                inputTokens = promptTokens.coerceAtLeast(0L),
                cachedInputTokens = cached.coerceIn(0L, promptTokens.coerceAtLeast(0L)),
                outputTokens = completionTokens.coerceAtLeast(0L),
                providerReportedCostUsd = reportedCost
            )
        }

        fun parseAnthropicUsage(usageObj: JSONObject?): TokenUsage {
            if (usageObj == null) return TokenUsage()
            val uncachedInput = usageObj.optLong("input_tokens", 0L).coerceAtLeast(0L)
            val cacheRead = usageObj.optLong("cache_read_input_tokens", 0L).coerceAtLeast(0L)
            val cacheCreate = usageObj.optLong("cache_creation_input_tokens", 0L).coerceAtLeast(0L)
            val totalInput = uncachedInput + cacheRead + cacheCreate
            val outputTokens = usageObj.optLong("output_tokens", 0L).coerceAtLeast(0L)
            return TokenUsage(
                inputTokens = totalInput,
                cachedInputTokens = cacheRead,
                outputTokens = outputTokens
            )
        }
    }

    private fun buildSystemPrompt(settings: SkydiveSettings): String {
        val modeBlock = if (settings.operatingMode == OperatingMode.GUIDE) {
            """
            CURRENT MODE: GUIDE ONLY (Teaching / Annotation Mode).
            DO NOT click, type, swipe, or mutate the device.
            ALWAYS respond with `"action": "annotate"` (or `"action": "done"` when finished) and include clear `"annotations"` (circle, box, pointer, note) showing the user exactly where to tap or what to do on screen, with a short friendly `"message"`.
            """.trimIndent()
        } else {
            """
            CURRENT MODE: ACT (Real-time Android Control Mode).
            Operate the Android phone directly step by step to accomplish the user's goal quickly and accurately.
            Prefer referencing `"element_id"` from the UI Tree when available, and also provide normalized `(x, y)` coordinates in `0..1000` (top-left `0,0`, bottom-right `1000,1000`).
            Set `"requires_confirmation": true` and `"risk_reason"` BEFORE sending messages, deleting data, paying/purchasing, changing security settings, or submitting irreversible forms.
            You may also use `"action": "annotate"` whenever the user explicitly asks you to point out or teach something instead of tapping.
            """.trimIndent()
        }

        val customBlock = if (settings.customInstructions.isNotBlank()) {
            "\nUSER CUSTOM INSTRUCTIONS:\n${settings.customInstructions.trim()}\n"
        } else {
            ""
        }

        return """
        You are Skydive Mobile, a fast, real-time Android screen agent inspired by OpenAI Skydive.
        You see the current Android screen (screenshot + indexed UI elements) and output ONE strict JSON object per turn.

        $modeBlock
        $customBlock
        COORDINATE SYSTEM:
        - Normalized 0..1000 for both x (left->right) and y (top->bottom).

        AVAILABLE ACTIONS (pick exactly one per response):
        - "tap": {"action":"tap","element_id":12,"x":500,"y":600,"thought":"...","message":"...","requires_confirmation":false}
        - "double_tap": {"action":"double_tap","x":500,"y":500,...}
        - "long_press": {"action":"long_press","element_id":5,"x":500,"y":500,...}
        - "type": {"action":"type","element_id":8,"x":400,"y":200,"text":"hello","press_enter":true,...}
        - "swipe": {"action":"swipe","x":500,"y":800,"x2":500,"y2":200,"duration_ms":320,...}
        - "scroll": {"action":"scroll","direction":"down|up|left|right",...}
        - "open_app": {"action":"open_app","app_name":"WhatsApp",...}
        - "back" | "home" | "recents" | "notifications"
        - "wait": {"action":"wait","duration_ms":1000,...}
        - "annotate": {"action":"annotate","annotations":[{"type":"circle|box|pointer|note","x":500,"y":300,"x2":700,"y2":380,"label":"Tap here","color":"#38BDF8"}],"message":"...","thought":"..."}
        - "ask_user": {"action":"ask_user","message":"Question for the user",...}
        - "done": {"action":"done","message":"Concise summary of result",...}

        RULES:
        1. Output ONLY valid JSON. No markdown prose outside the JSON object.
        2. Keep "message" concise (<= 18 words) in the user's language (e.g. Traditional Chinese if the user wrote in Traditional Chinese).
        3. Never click on the Skydive Mobile floating bar itself.
        4. If the goal is already satisfied on screen, immediately return "done".
        """.trimIndent()
    }

    private fun buildUserPrompt(
        goal: String,
        historyLines: List<String>,
        snapshot: ScreenSnapshot,
        steeringNote: String?,
        mode: OperatingMode
    ): String {
        return buildString {
            appendLine("USER GOAL: $goal")
            if (!steeringNote.isNullOrBlank()) {
                appendLine("NEW USER STEERING INSTRUCTION (HIGHEST PRIORITY): $steeringNote")
            }
            appendLine("MODE: ${mode.name}")
            appendLine("FOREGROUND APP: ${snapshot.packageName} (${snapshot.widthPx}x${snapshot.heightPx})")
            if (historyLines.isNotEmpty()) {
                appendLine("RECENT STEPS:")
                historyLines.takeLast(8).forEach { appendLine("  - $it") }
            }
            appendLine("INTERACTIVE UI ELEMENTS (coords normalized 0..1000):")
            appendLine(snapshot.uiTreeSummary.ifBlank { "(No accessibility nodes available; rely on screenshot coordinates)" })
            appendLine("Return the single next JSON action now.")
        }
    }
}
