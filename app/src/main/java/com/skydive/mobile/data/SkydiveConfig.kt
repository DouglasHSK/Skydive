package com.skydive.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ApiProtocol {
    OPENAI_COMPAT,
    ANTHROPIC
}

enum class ProviderPreset(
    val displayName: String,
    val baseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val protocol: ApiProtocol,
    val supportsVisionByDefault: Boolean,
    val apiKeyHint: String
) {
    DEEPSEEK(
        displayName = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-flash",
        suggestedModels = listOf("deepseek-flash", "deepseek-v4-pro"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        apiKeyHint = "sk-... (platform.deepseek.com)"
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
        apiKeyHint = "sk-or-v1-... (openrouter.ai)"
    ),
    OPENAI(
        displayName = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-5.4",
        suggestedModels = listOf("gpt-5.4", "gpt-4o", "gpt-4.1-mini"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        apiKeyHint = "sk-... (platform.openai.com)"
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        baseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-sonnet-4-6",
        suggestedModels = listOf("claude-sonnet-4-6", "claude-opus-4-6", "claude-haiku-4-5"),
        protocol = ApiProtocol.ANTHROPIC,
        supportsVisionByDefault = true,
        apiKeyHint = "sk-ant-... (console.anthropic.com)"
    ),
    GEMINI(
        displayName = "Google Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-2.5-flash",
        suggestedModels = listOf("gemini-2.5-flash", "gemini-2.5-pro"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        apiKeyHint = "AIza... (aistudio.google.com)"
    ),
    SILICONFLOW(
        displayName = "SiliconFlow",
        baseUrl = "https://api.siliconflow.cn/v1",
        defaultModel = "Qwen/Qwen2.5-VL-72B-Instruct",
        suggestedModels = listOf(
            "Qwen/Qwen2.5-VL-72B-Instruct",
            "deepseek-ai/DeepSeek-V3.2"
        ),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        apiKeyHint = "sk-... (cloud.siliconflow.cn)"
    ),
    CUSTOM(
        displayName = "Custom / Local",
        baseUrl = "http://192.168.1.100:11434/v1",
        defaultModel = "qwen2.5vl:7b",
        suggestedModels = listOf("qwen2.5vl:7b", "llama3.2-vision"),
        protocol = ApiProtocol.OPENAI_COMPAT,
        supportsVisionByDefault = true,
        apiKeyHint = "Optional for local Ollama / vLLM"
    )
}

enum class OperatingMode(val label: String, val zhLabel: String) {
    ACT("Act", "自動操作"),
    GUIDE("Guide", "畫面引導")
}

enum class ActionSpeed(
    val label: String,
    val zhLabel: String,
    val stepDelayMs: Long,
    val cursorDurationMs: Long
) {
    DELIBERATE("Deliberate", "慢速跟看", 1000L, 420L),
    BALANCED("Balanced", "平衡 (預設)", 480L, 240L),
    FAST("Fast", "極速", 180L, 120L)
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

data class SkydiveSettings(
    val provider: ProviderPreset = ProviderPreset.DEEPSEEK,
    val baseUrl: String = ProviderPreset.DEEPSEEK.baseUrl,
    val apiKey: String = "",
    val model: String = ProviderPreset.DEEPSEEK.defaultModel,
    val protocol: ApiProtocol = ProviderPreset.DEEPSEEK.protocol,
    val perceptionMode: PerceptionMode = PerceptionMode.VISION_AND_TREE,
    val operatingMode: OperatingMode = OperatingMode.ACT,
    val actionSpeed: ActionSpeed = ActionSpeed.BALANCED,
    val safetyPolicy: SafetyPolicy = SafetyPolicy.ASK_HIGH_RISK,
    val customInstructions: String = "",
    val voiceLanguage: String = "zh-HK",
    val micIdleTimeoutSeconds: Int = 15,
    val speakReplies: Boolean = false,
    val volumeDownKillSwitch: Boolean = true,
    val maxSteps: Int = 20,
    val customInputPricePerMillion: Double? = null,
    val customOutputPricePerMillion: Double? = null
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

        val customIn = prefs.getString("customInputPrice", "")?.toDoubleOrNull()
        val customOut = prefs.getString("customOutputPrice", "")?.toDoubleOrNull()

        return SkydiveSettings(
            provider = provider,
            baseUrl = prefs.getString("baseUrl", provider.baseUrl) ?: provider.baseUrl,
            apiKey = prefs.getString("apiKey", "") ?: "",
            model = prefs.getString("model", provider.defaultModel) ?: provider.defaultModel,
            protocol = protocol,
            perceptionMode = perceptionMode,
            operatingMode = operatingMode,
            actionSpeed = actionSpeed,
            safetyPolicy = safetyPolicy,
            customInstructions = prefs.getString("customInstructions", "") ?: "",
            voiceLanguage = prefs.getString("voiceLanguage", "zh-HK") ?: "zh-HK",
            micIdleTimeoutSeconds = prefs.getInt("micIdleTimeoutSeconds", 15).coerceIn(0, 120),
            speakReplies = prefs.getBoolean("speakReplies", false),
            volumeDownKillSwitch = prefs.getBoolean("volumeDownKillSwitch", true),
            maxSteps = prefs.getInt("maxSteps", 20).coerceIn(5, 60),
            customInputPricePerMillion = customIn,
            customOutputPricePerMillion = customOut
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
            .putString("perceptionMode", next.perceptionMode.name)
            .putString("operatingMode", next.operatingMode.name)
            .putString("actionSpeed", next.actionSpeed.name)
            .putString("safetyPolicy", next.safetyPolicy.name)
            .putString("customInstructions", next.customInstructions)
            .putString("voiceLanguage", next.voiceLanguage)
            .putInt("micIdleTimeoutSeconds", next.micIdleTimeoutSeconds.coerceIn(0, 120))
            .putBoolean("speakReplies", next.speakReplies)
            .putBoolean("volumeDownKillSwitch", next.volumeDownKillSwitch)
            .putInt("maxSteps", next.maxSteps.coerceIn(5, 60))
            .putString("customInputPrice", next.customInputPricePerMillion?.toString() ?: "")
            .putString("customOutputPrice", next.customOutputPricePerMillion?.toString() ?: "")
            .apply()
    }

    fun selectProviderPreset(preset: ProviderPreset) {
        update { current ->
            val savedKeyForPreset = prefs.getString("key_${preset.name}", null)
            // Persist current provider key before switching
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
