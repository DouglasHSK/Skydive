package com.skydive.mobile.llm

import com.skydive.mobile.agent.AgentTurnPlan
import com.skydive.mobile.agent.ScreenSnapshot
import com.skydive.mobile.data.ApiProtocol
import com.skydive.mobile.data.ModelPricingCatalog
import com.skydive.mobile.data.OperatingMode
import com.skydive.mobile.data.PerceptionMode
import com.skydive.mobile.data.ProviderPreset
import com.skydive.mobile.data.RedactingLogger
import com.skydive.mobile.data.SkydiveSettings
import com.skydive.mobile.data.TokenUsage
import com.skydive.mobile.data.TyplessStyle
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
        val usage: TokenUsage,
        val finishReason: String = ""
    )

    data class LlmTurnResponse(
        val plan: AgentTurnPlan,
        val usage: TokenUsage,
        val usedTextOnlyFallback: Boolean = false
    )

    data class TyplessPolishResponse(
        val polishedText: String,
        val usage: TokenUsage
    )

    data class ConnectionTestResult(
        val success: Boolean,
        val latencyMs: Long,
        val detail: String,
        val usage: TokenUsage = TokenUsage()
    )

    suspend fun requestNextTurn(
        settings: SkydiveSettings,
        goal: String,
        historyLines: List<String>,
        snapshot: ScreenSnapshot,
        steeringNote: String? = null
    ): LlmTurnResponse = withContext(Dispatchers.IO) {
        val systemPrompt = buildSystemPrompt(settings)
        val userText = buildUserPrompt(goal, historyLines, snapshot, steeringNote, settings.operatingMode)
        val wantsImage = settings.perceptionMode == PerceptionMode.VISION_AND_TREE &&
            !snapshot.screenshotBase64.isNullOrBlank()

        var usedFallback = false
        var rawResult = try {
            invokeModel(
                settings = settings,
                systemPrompt = systemPrompt,
                userText = userText,
                imageBase64 = if (wantsImage) snapshot.screenshotBase64 else null,
                maxTokensOverride = settings.maxTokens
            )
        } catch (e: IOException) {
            // Vision Auto-Fallback (FR-02): if model rejects image input, seamlessly retry in UI Tree Only mode
            if (wantsImage && isVisionRejectionError(e.message.orEmpty())) {
                usedFallback = true
                RedactingLogger.log("LLM", "Vision rejected by model; falling back to UI Tree Only")
                invokeModel(
                    settings = settings,
                    systemPrompt = systemPrompt,
                    userText = userText,
                    imageBase64 = null,
                    maxTokensOverride = settings.maxTokens
                )
            } else {
                throw e
            }
        }

        // Auto-retry once with higher max_tokens if truncated (finish_reason == "length")
        if (rawResult.finishReason.equals("length", ignoreCase = true) &&
            ActionJsonParser.extractJsonObject(rawResult.content) == null
        ) {
            val bumped = (settings.maxTokens * 2).coerceAtMost(8192)
            RedactingLogger.log("LLM", "Output truncated (length); retrying with max_tokens=$bumped")
            rawResult = invokeModel(
                settings = settings,
                systemPrompt = systemPrompt,
                userText = userText,
                imageBase64 = if (wantsImage && !usedFallback) snapshot.screenshotBase64 else null,
                maxTokensOverride = bumped
            )
        }

        val finalUsage = if (rawResult.usage.totalTokens > 0L) {
            rawResult.usage
        } else {
            ModelPricingCatalog.estimateFallbackUsage(
                promptText = systemPrompt + userText,
                replyText = rawResult.content,
                hasImage = wantsImage && !usedFallback
            )
        }

        LlmTurnResponse(
            plan = ActionJsonParser.parseTurnPlan(rawResult.content),
            usage = finalUsage,
            usedTextOnlyFallback = usedFallback
        )
    }

    /**
     * Typless AI Voice Polishing call (UR FR-07):
     * Removes filler words, fixes mid-sentence self-corrections, applies tone & custom dictionary.
     */
    suspend fun polishTyplessText(
        settings: SkydiveSettings,
        rawTranscript: String,
        targetAppPackage: String
    ): TyplessPolishResponse = withContext(Dispatchers.IO) {
        val stylePrompt = when (settings.typlessStyle) {
            TyplessStyle.AUTO -> "Adapt tone naturally to the target Android app ($targetAppPackage): casual/concise for chat apps (WhatsApp/Telegram/WeChat), polite/structured for email/docs. Keep Hong Kong Traditional Chinese if input is Cantonese/Chinese, or English if input is English."
            TyplessStyle.TRADITIONAL_WRITTEN -> "Rewrite into crisp, natural Hong Kong Traditional Chinese written prose (繁體中文書面語)."
            TyplessStyle.CANTONESE_NATURAL -> "Keep natural Hong Kong Cantonese phrasing (自然港式粵語), only removing stutters/fillers and adding clean punctuation."
            TyplessStyle.ENGLISH_POLISH -> "Translate and polish into idiomatic, natural English suitable for sending directly."
        }

        val dictBlock = if (settings.typlessCustomDictionary.isNotBlank()) {
            "\nPersonal dictionary (preserve exact spelling/capitalization when relevant): ${settings.typlessCustomDictionary.trim()}"
        } else {
            ""
        }

        val systemPrompt = """
        You are Typless, an ultra-fast voice dictation polisher.
        Clean up the user's raw speech transcript so it can be pasted directly into their active Android app:
        1. Remove spoken fillers & stutters ("呃", "嗯", "即係", "咁呢", "其實呢", "um", "uh", "like").
        2. Apply self-corrections cleanly (e.g. "聽日三點，唔係，改做後日四點" -> "後日四點").
        3. Add appropriate punctuation and line breaks/bullets only when clearly helpful.
        4. $stylePrompt$dictBlock
        5. Output ONLY the final ready-to-send text. No explanations, no quotes, no preamble.
        """.trimIndent()

        val raw = invokeModel(
            settings = settings,
            systemPrompt = systemPrompt,
            userText = rawTranscript,
            imageBase64 = null,
            maxTokensOverride = 1024
        )
        val usage = if (raw.usage.totalTokens > 0L) {
            raw.usage
        } else {
            ModelPricingCatalog.estimateFallbackUsage(systemPrompt + rawTranscript, raw.content, false)
        }
        val polished = raw.content
            .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
            .trim()
            .removeSurrounding("\"")
            .ifBlank { rawTranscript }

        TyplessPolishResponse(polishedText = polished, usage = usage)
    }

    suspend fun testConnection(settings: SkydiveSettings): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            try {
                val res = invokeModel(
                    settings = settings,
                    systemPrompt = "Reply with a short 3-word greeting.",
                    userText = "Ping from Skydive Mobile.",
                    imageBase64 = null,
                    maxTokensOverride = 128
                )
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
                    detail = RedactingLogger.redact(e.message ?: e.javaClass.simpleName)
                )
            }
        }

    private fun invokeModel(
        settings: SkydiveSettings,
        systemPrompt: String,
        userText: String,
        imageBase64: String?,
        maxTokensOverride: Int
    ): RawLlmResult {
        return when (settings.protocol) {
            ApiProtocol.OPENAI_COMPAT -> callOpenAiCompatible(
                settings = settings,
                systemPrompt = systemPrompt,
                userText = userText,
                imageBase64 = imageBase64,
                maxTokens = maxTokensOverride
            )
            ApiProtocol.ANTHROPIC -> callAnthropic(
                settings = settings,
                systemPrompt = systemPrompt,
                userText = userText,
                imageBase64 = imageBase64,
                maxTokens = maxTokensOverride
            )
        }
    }

    private fun callOpenAiCompatible(
        settings: SkydiveSettings,
        systemPrompt: String,
        userText: String,
        imageBase64: String?,
        maxTokens: Int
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
            .put("max_tokens", maxTokens)

        // DeepSeek ultra-fast non-thinking mode (UR FR-02: 5-10x faster, saves reasoning tokens)
        if (settings.provider == ProviderPreset.DEEPSEEK &&
            settings.disableThinking &&
            !settings.model.contains("reasoner", ignoreCase = true)
        ) {
            payload.put("thinking", JSONObject().put("type", "disabled"))
        }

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
            val choice0 = choices.getJSONObject(0)
            val finishReason = choice0.optString("finish_reason", "")
            val message = choice0.optJSONObject("message")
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
            return RawLlmResult(text, usage, finishReason)
        }
    }

    private fun callAnthropic(
        settings: SkydiveSettings,
        systemPrompt: String,
        userText: String,
        imageBase64: String?,
        maxTokens: Int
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
            .put("max_tokens", maxTokens)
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
            val stopReason = root.optString("stop_reason", "")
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
            return RawLlmResult(text, usage, if (stopReason == "max_tokens") "length" else stopReason)
        }
    }

    private fun isVisionRejectionError(err: String): Boolean {
        val lower = err.lowercase()
        return lower.contains("image") ||
            lower.contains("vision") ||
            lower.contains("multimodal") ||
            lower.contains("image_url") ||
            lower.contains("not support") ||
            lower.contains("invalid content type")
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
                clean.endsWith("/v1") || clean.endsWith("/v4") || clean.endsWith("/openai") -> "$clean/chat/completions"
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
        val modeBlock = when (settings.operatingMode) {
            OperatingMode.GUIDE -> """
                CURRENT MODE: GUIDE ONLY (Glass Annotation Teaching Mode).
                DO NOT click, type, swipe, or mutate the device. Always keep "actions": [].
                Return "status": "guide" with clear "annotations" (circle, box, pointer, note with optional "step": 1, 2...) showing the user exactly where to tap, plus a concise friendly "message".
            """.trimIndent()

            OperatingMode.ASK -> """
                CURRENT MODE: ASK (Screen Q&A Mode).
                DO NOT touch or operate the phone. Keep "actions": [].
                Read the screen and UI elements carefully, and directly answer the user's question in "message" with "status": "done". You may optionally add "annotations" to highlight what you refer to.
            """.trimIndent()

            OperatingMode.ACT -> """
                CURRENT MODE: ACT (Fast Real-Time Android Control Mode).
                Operate Android directly. You may output 1 to 3 deterministic sequential actions in "actions" (e.g. tap input box + type text with press_enter=true) when they belong on the same screen, or 1 action when waiting for a screen transition.
                Prefer referencing "element_id" from the UI Tree AND provide normalized (x, y) in 0..1000.
                Set "requires_confirmation": true and "risk_reason" BEFORE sending messages, deleting data, paying/purchasing, or granting sensitive permissions.
                Never mark "status": "done" on the same turn you call "open_app" unless opening the app itself is the entire goal.
            """.trimIndent()
        }

        val customBlock = if (settings.customInstructions.isNotBlank()) {
            "\nUSER CUSTOM INSTRUCTIONS:\n${settings.customInstructions.trim()}\n"
        } else {
            ""
        }

        return """
        You are Skydive Mobile, a fast Android screen-use assistant inspired by OpenAI Skydive.
        You see the current Android screen (screenshot + indexed UI elements) and output ONE strict JSON object per turn.

        $modeBlock
        $customBlock
        COORDINATE SYSTEM:
        - Normalized 0..1000 for both x (left->right) and y (top->bottom).

        RESPONSE JSON SCHEMA:
        {
          "thought": "brief reasoning",
          "status": "acting | done | need_user | guide",
          "message": "concise user-facing reply (<= 28 words, match user language e.g. Traditional Chinese)",
          "annotations": [
            {"type": "circle|box|pointer|note", "x": 500, "y": 300, "x2": 700, "y2": 380, "step": 1, "label": "Tap here", "color": "#38BDF8"}
          ],
          "actions": [
            {"type": "tap", "element_id": 12, "x": 500, "y": 600, "requires_confirmation": false}
          ]
        }

        AVAILABLE ACTION TYPES inside "actions":
        - "tap", "double_tap", "long_press" (element_id, x, y)
        - "type" (element_id?, x?, y?, text, press_enter)
        - "swipe" (x, y, x2, y2, duration_ms)
        - "scroll" (direction: "down"|"up"|"left"|"right")
        - "open_app" (app_name)
        - "back", "home", "recents", "notifications"
        - "wait" (duration_ms)

        RULES:
        1. Output ONLY valid JSON. No markdown prose outside JSON.
        2. Never click on the Skydive Mobile floating orb/bar itself.
        3. If the goal is already satisfied on screen, return "status": "done" with "actions": [].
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
                appendLine("RECENT STEPS (normalized 0..1000 coords):")
                historyLines.takeLast(8).forEach { appendLine("  - $it") }
            }
            appendLine("INTERACTIVE UI ELEMENTS (coords normalized 0..1000):")
            appendLine(snapshot.uiTreeSummary.ifBlank { "(No accessibility nodes available; rely on screenshot coordinates)" })
            appendLine("Return the strict JSON object now.")
        }
    }
}
