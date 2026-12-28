package com.skydive.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ApiProtocol {
    OPENAI_COMPAT,
    ANTHROPIC
}

/**
 * 12 built-in provider presets aligned with SkyDive & Typless UR (FR-02).
 */
enum class ProviderPreset(
    val displayName: String,
    val baseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val protocol: ApiProtocol,
    val supportsVisionByDefault: Boolean,
    val requiresApiKey: Boolean,
    val apiKeyHint: String
) {
    DEEPSEEK(
        displayName = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-flash",
        suggestedModels = listOf("deepseek-flash", "deepseek-v4-pro", "deepseek-chat", "deepseek-reasoner"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "sk-... (platform.deepseek.com)"
    ),
    OPENAI(
        displayName = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-5.4",
        suggestedModels = listOf("gpt-5.4", "gpt-4o", "gpt-4.1-mini"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "sk-... (platform.openai.com)"
    ),
    GEMINI(
        displayName = "Google Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-2.5-flash",
        suggestedModels = listOf("gemini-2.5-flash", "gemini-2.5-pro"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "AIza... (aistudio.google.com)"
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "deepseek/deepseek-v4.1-flash",
        suggestedModels = listOf(
            "deepseek/deepseek-v4.1-flash",
            "google/gemini-2.5-flash",
            "anthropic/claude-sonnet-4.6",
            "openai/gpt-4o",
            "qwen/qwen2.5-vl-72b-instruct"
        ),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "sk-or-v1-... (openrouter.ai)"
    ),
    QWEN(
        displayName = "Qwen (國內)",
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultModel = "qwen-vl-max-latest",
        suggestedModels = listOf("qwen-vl-max-latest", "qwen2.5-vl-72b-instruct", "qwen-vl-plus"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "sk-... (dashscope.console.aliyun.com)"
    ),
    QWEN_INTL(
        displayName = "Qwen Intl",
        baseUrl = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1",
        defaultModel = "qwen-vl-max-latest",
        suggestedModels = listOf("qwen-vl-max-latest", "qwen2.5-vl-72b-instruct"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "sk-... (Alibaba Cloud Model Studio Intl)"
    ),
    ZHIPU(
        displayName = "Zhipu GLM",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        defaultModel = "glm-4v-plus",
        suggestedModels = listOf("glm-4v-plus", "glm-4v-flash"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "API Key (open.bigmodel.cn)"
    ),
    SILICONFLOW(
        displayName = "SiliconFlow",
        baseUrl = "https://api.siliconflow.cn/v1",
        defaultModel = "Qwen/Qwen2.5-VL-72B-Instruct",
        suggestedModels = listOf("Qwen/Qwen2.5-VL-72B-Instruct", "deepseek-ai/DeepSeek-V3.2"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "sk-... (cloud.siliconflow.cn)"
    ),
    GROQ(
        displayName = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "meta-llama/llama-4-scout-17b-16e-instruct",
        suggestedModels = listOf("meta-llama/llama-4-scout-17b-16e-instruct", "llama-3.3-70b-versatile"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "gsk_... (console.groq.com)"
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        baseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-sonnet-4-6",
        suggestedModels = listOf("claude-sonnet-4-6", "claude-opus-4-6", "claude-haiku-4-5"),
        protocol = ApiProtocol.ANTHROPIC,
        supportsVisionByDefault = true,
        requiresApiKey = true,
        apiKeyHint = "sk-ant-... (console.anthropic.com)"
    ),
    OLLAMA(
        displayName = "Ollama (本地)",
        baseUrl = "http://192.168.1.100:11434/v1",
        defaultModel = "qwen2.5vl:7b",
        suggestedModels = listOf("qwen2.5vl:7b", "llama3.2-vision", "gemma3:12b"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = false,
        apiKeyHint = "本地 Ollama 免 Key"
    ),
    CUSTOM(
        displayName = "Custom",
        baseUrl = "https://api.example.com/v1",
        defaultModel = "custom-model",
        suggestedModels = emptyList(),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        requiresApiKey = false,
        apiKeyHint = "Optional API Key"
    )
}

enum class OperatingMode(val label: String, val zhLabel: String) {
    ACT("Act", "自動操作"),
    GUIDE("Guide", "畫面引導"),
    ASK("Ask", "畫面問答")
}

enum class ActionSpeed(
    val label: String,
    val zhLabel: String,
    val stepDelayMs: Long,
    val cursorDurationMs: Long
) {
    DELIBERATE("Deliberate", "慢速跟看", 950L, 400L),
    BALANCED("Balanced", "平衡 (預設)", 420L, 220L),
    FAST("Fast", "極速", 180L, 110L)
}

enum class SafetyPolicy(val label: String, val zhLabel: String) {
    ASK_HIGH_RISK("Ask High-Risk", "高風險動作確認"),
    ASK_EVERY_STEP("Ask Every Step", "每一步都確認"),
    AUTO("Auto", "自動執行")
}

enum class PerceptionMode(val label: String, val zhLabel: String) {
    VISION_AND_TREE("Screenshot + UI Tree", "截圖 + UI 結構 (最準確)"),
    UI_TREE_ONLY("UI Tree Only", "純 UI 結構 (極速省流量)")
}

enum class TyplessStyle(val wireName: String, val zhLabel: String, val description: String) {
    AUTO("auto", "自動語氣", "依目前 App 自動切換對話／電郵／文件語氣"),
    TRADITIONAL_WRITTEN("traditional_written", "繁體書面語", "轉為清晰流暢的香港繁體中文書面語"),
    CANTONESE_NATURAL("cantonese_natural", "自然港式粵語", "保留自然香港口語，去除贅字並補標點"),
    ENGLISH_POLISH("english_polish", "地道英文", "講廣東話／中文直接翻譯並潤飾成自然英文")
}

data class SkydiveSettings(
    val provider: ProviderPreset = ProviderPreset.DEEPSEEK,
    val baseUrl: String = ProviderPreset.DEEPSEEK.baseUrl,
    val apiKey: String = "",
    val model: String = ProviderPreset.DEEPSEEK.defaultModel,
    val protocol: ApiProtocol = ProviderPreset.DEEPSEEK.protocol,
    val disableThinking: Boolean = true,
    val maxTokens: Int = 4096,
    val perceptionMode: PerceptionMode = PerceptionMode.VISION_AND_TREE,
    val operatingMode: OperatingMode = OperatingMode.ACT,
    val actionSpeed: ActionSpeed = ActionSpeed.BALANCED,
    val safetyPolicy: SafetyPolicy = SafetyPolicy.ASK_HIGH_RISK,
    val customInstructions: String = "",
    val voiceLanguage: String = "zh-HK",
    val micIdleTimeoutSeconds: Int = 15,
    // Independent TTS controls (FR-08)
    val speakReplies: Boolean = true,
    val speakTyplessReplies: Boolean = false,
    val ttsVoiceName: String = "",
    val ttsRatePercent: Int = 8,
    val volumeDownKillSwitch: Boolean = true,
    // 0 = Unlimited steps (FR-02)
    val maxSteps: Int = 20,
    val customInputPricePerMillion: Double? = null,
    val customOutputPricePerMillion: Double? = null,
    // Typless Voice Typing (FR-07)
    val typlessAiPolish: Boolean = true,
    val typlessStyle: TyplessStyle = TyplessStyle.AUTO,
    val typlessPressEnterAfter: Boolean = false,
    val typlessCustomDictionary: String = "SkyDive, Typless, DeepSeek, Antigravity",
    // Floating Orb Auto-Collapse (FR-09)
    val orbCollapseOnExecute: Boolean = true,
    val orbAutoCollapseEnabled: Boolean = true,
    val orbAutoCollapseSeconds: Int = 12
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("skydive_mobile_prefs", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<SkydiveSettings> = _settings.asStateFlow()

    private fun load(): SkydiveSettings {
        val providerName = prefs.getString("provider", ProviderPreset.DEEPSEEK.name)
        val provider = runCatching { ProviderPreset.valueOf(providerName!!) }.getOrDefault(ProviderPreset.DEEPSEEK)
        val protocolName = prefs.getString("protocol", provider.protocol.name)
        val protocol = runCatching { ApiProtocol.valueOf(protocolName!!) }.getOrDefault(provider.protocol)
        val perceptionName = prefs.getString("perceptionMode", PerceptionMode.VISION_AND_TREE.name)
        val perceptionMode = runCatching { PerceptionMode.valueOf(perceptionName!!) }.getOrDefault(PerceptionMode.VISION_AND_TREE)
        val modeName = prefs.getString("operatingMode", OperatingMode.ACT.name)
        val operatingMode = runCatching { OperatingMode.valueOf(modeName!!) }.getOrDefault(OperatingMode.ACT)
        val speedName = prefs.getString("actionSpeed", ActionSpeed.BALANCED.name)
        val actionSpeed = runCatching { ActionSpeed.valueOf(speedName!!) }.getOrDefault(ActionSpeed.BALANCED)
        val safetyName = prefs.getString("safetyPolicy", SafetyPolicy.ASK_HIGH_RISK.name)
        val safetyPolicy = runCatching { SafetyPolicy.valueOf(safetyName!!) }.getOrDefault(SafetyPolicy.ASK_HIGH_RISK)
        val styleName = prefs.getString("typlessStyle", TyplessStyle.AUTO.name)
        val typlessStyle = runCatching { TyplessStyle.valueOf(styleName!!) }.getOrDefault(TyplessStyle.AUTO)

        val customIn = prefs.getString("customInputPrice", "")?.toDoubleOrNull()
        val customOut = prefs.getString("customOutputPrice", "")?.toDoubleOrNull()
        val loadedMaxTokens = prefs.getInt("maxTokens", 4096)
        val upgradedMaxTokens = if (loadedMaxTokens < 4096) 4096 else loadedMaxTokens.coerceIn(1024, 16384)

        return SkydiveSettings(
            provider = provider,
            baseUrl = prefs.getString("baseUrl", provider.baseUrl) ?: provider.baseUrl,
            apiKey = prefs.getString("apiKey", "") ?: "",
            model = prefs.getString("model", provider.defaultModel) ?: provider.defaultModel,
            protocol = protocol,
            disableThinking = prefs.getBoolean("disableThinking", true),
            maxTokens = upgradedMaxTokens,
            perceptionMode = perceptionMode,
            operatingMode = operatingMode,
            actionSpeed = actionSpeed,
            safetyPolicy = safetyPolicy,
            customInstructions = prefs.getString("customInstructions", "") ?: "",
            voiceLanguage = prefs.getString("voiceLanguage", "zh-HK") ?: "zh-HK",
            micIdleTimeoutSeconds = prefs.getInt("micIdleTimeoutSeconds", 15).coerceIn(0, 120),
            speakReplies = prefs.getBoolean("speakReplies", true),
            speakTyplessReplies = prefs.getBoolean("speakTyplessReplies", false),
            ttsVoiceName = prefs.getString("ttsVoiceName", "") ?: "",
            ttsRatePercent = prefs.getInt("ttsRatePercent", 8).coerceIn(-25, 40),
            volumeDownKillSwitch = prefs.getBoolean("volumeDownKillSwitch", true),
            maxSteps = prefs.getInt("maxSteps", 20).coerceIn(0, 999),
            customInputPricePerMillion = customIn,
            customOutputPricePerMillion = customOut,
            typlessAiPolish = prefs.getBoolean("typlessAiPolish", true),
            typlessStyle = typlessStyle,
            typlessPressEnterAfter = prefs.getBoolean("typlessPressEnterAfter", false),
            typlessCustomDictionary = prefs.getString(
                "typlessCustomDictionary",
                "SkyDive, Typless, DeepSeek, Antigravity"
            ) ?: "SkyDive, Typless, DeepSeek, Antigravity",
            orbCollapseOnExecute = prefs.getBoolean("orbCollapseOnExecute", true),
            orbAutoCollapseEnabled = prefs.getBoolean("orbAutoCollapseEnabled", true),
            orbAutoCollapseSeconds = prefs.getInt("orbAutoCollapseSeconds", 12).coerceIn(3, 60)
        )
    }

    fun update(transform: (SkydiveSettings) -> SkydiveSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putString("provider", next.provider.name)
            .putString("baseUrl", next.baseUrl.trim())
            .putString("apiKey", next.apiKey.trim())
            .putString("model", next.model.trim())
            .putString("protocol", next.protocol.name)
            .putBoolean("disableThinking", next.disableThinking)
            .putInt("maxTokens", next.maxTokens.coerceIn(1024, 16384))
            .putString("perceptionMode", next.perceptionMode.name)
            .putString("operatingMode", next.operatingMode.name)
            .putString("actionSpeed", next.actionSpeed.name)
            .putString("safetyPolicy", next.safetyPolicy.name)
            .putString("customInstructions", next.customInstructions)
            .putString("voiceLanguage", next.voiceLanguage)
            .putInt("micIdleTimeoutSeconds", next.micIdleTimeoutSeconds.coerceIn(0, 120))
            .putBoolean("speakReplies", next.speakReplies)
            .putBoolean("speakTyplessReplies", next.speakTyplessReplies)
            .putString("ttsVoiceName", next.ttsVoiceName)
            .putInt("ttsRatePercent", next.ttsRatePercent.coerceIn(-25, 40))
            .putBoolean("volumeDownKillSwitch", next.volumeDownKillSwitch)
            .putInt("maxSteps", next.maxSteps.coerceIn(0, 999))
            .putString("customInputPrice", next.customInputPricePerMillion?.toString() ?: "")
            .putString("customOutputPrice", next.customOutputPricePerMillion?.toString() ?: "")
            .putBoolean("typlessAiPolish", next.typlessAiPolish)
            .putString("typlessStyle", next.typlessStyle.name)
            .putBoolean("typlessPressEnterAfter", next.typlessPressEnterAfter)
            .putString("typlessCustomDictionary", next.typlessCustomDictionary)
            .putBoolean("orbCollapseOnExecute", next.orbCollapseOnExecute)
            .putBoolean("orbAutoCollapseEnabled", next.orbAutoCollapseEnabled)
            .putInt("orbAutoCollapseSeconds", next.orbAutoCollapseSeconds.coerceIn(3, 60))
            .apply()
    }

    fun selectProviderPreset(preset: ProviderPreset) {
        update { current ->
            val savedKeyForPreset = prefs.getString("key_${preset.name}", null)
            prefs.edit().putString("key_${current.provider.name}", current.apiKey).apply()
            current.copy(
                provider = preset,
                baseUrl = preset.baseUrl,
                model = preset.defaultModel,
                protocol = preset.protocol,
                apiKey = savedKeyForPreset ?: if (current.provider == preset) current.apiKey else "",
                perceptionMode = if (preset.supportsVisionByDefault) {
                    PerceptionMode.VISION_AND_TREE
                } else {
                    PerceptionMode.UI_TREE_ONLY
                }
            )
        }
    }
}
