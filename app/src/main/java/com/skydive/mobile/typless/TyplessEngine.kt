package com.skydive.mobile.typless

import com.skydive.mobile.agent.DeviceController
import com.skydive.mobile.data.ModelPricingCatalog
import com.skydive.mobile.data.RedactingLogger
import com.skydive.mobile.data.SettingsStore
import com.skydive.mobile.data.UsageTracker
import com.skydive.mobile.llm.LlmClient
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class TyplessUiState(
    val isProcessing: Boolean = false,
    val lastRawText: String = "",
    val lastPolishedText: String = "",
    val lastTargetApp: String = "",
    val lastStatus: String = "長按圓球或點 ✍ 即可語音打字",
    val lastCostUsd: Double = 0.0
)

sealed class TyplessEvent {
    data class Toast(val message: String) : TyplessEvent()
    data class Speak(val text: String) : TyplessEvent()
}

/**
 * Global AI Voice Dictation & Rewriting engine adapted for Android (UR FR-07).
 */
class TyplessEngine(
    private val settingsStore: SettingsStore,
    private val usageTracker: UsageTracker,
    private val llmClient: LlmClient
) {
    private val _state = MutableStateFlow(TyplessUiState())
    val state: StateFlow<TyplessUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<TyplessEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<TyplessEvent> = _events.asSharedFlow()

    @Volatile
    private var deviceController: DeviceController? = null

    fun attachController(controller: DeviceController?) {
        deviceController = controller
    }

    suspend fun processTranscript(rawTranscript: String, insertIntoScreen: Boolean = true): String {
        val raw = rawTranscript.trim()
        if (raw.isEmpty()) return ""

        val settings = settingsStore.settings.value
        val controller = deviceController
        val targetApp = controller?.getForegroundAppPackage().orEmpty().ifBlank { "current_app" }

        _state.update {
            it.copy(
                isProcessing = true,
                lastRawText = raw,
                lastTargetApp = targetApp,
                lastStatus = if (settings.typlessAiPolish) "✍ Typless AI 潤飾中…" else "✍ 原文直出中…"
            )
        }

        var finalText = raw
        var costUsd = 0.0

        try {
            val canUseLlm = settings.typlessAiPolish &&
                (settings.apiKey.isNotBlank() || !settings.provider.requiresApiKey)

            if (canUseLlm) {
                _events.tryEmit(TyplessEvent.Toast("✍ AI 整理文字中…"))
                val resp = llmClient.polishTyplessText(
                    settings = settings,
                    rawTranscript = raw,
                    targetAppPackage = targetApp
                )
                finalText = resp.polishedText.ifBlank { raw }
                costUsd = usageTracker.recordCall(settings, resp.usage)
                RedactingLogger.log(
                    "Typless",
                    "Polished (${settings.typlessStyle.wireName}) ${resp.usage.totalTokens}t ${ModelPricingCatalog.formatUsd(costUsd)}"
                )
            } else if (settings.typlessAiPolish) {
                RedactingLogger.log("Typless", "API key missing; falling back to raw transcript")
            }

            if (insertIntoScreen) {
                if (controller != null && controller.isReady()) {
                    val (inserted, detail) = controller.insertTextAtCursor(
                        text = finalText,
                        pressEnter = settings.typlessPressEnterAfter
                    )
                    val toastMsg = if (inserted) {
                        "✍ 已輸入：${finalText.take(42)}"
                    } else {
                        "⚠ $detail（已暫存：${finalText.take(28)}）"
                    }
                    _events.tryEmit(TyplessEvent.Toast(toastMsg))
                    _state.update {
                        it.copy(
                            isProcessing = false,
                            lastPolishedText = finalText,
                            lastStatus = toastMsg,
                            lastCostUsd = costUsd
                        )
                    }
                } else {
                    val msg = "⚠ 請先開啟無障礙服務才能自動輸入文字"
                    _events.tryEmit(TyplessEvent.Toast(msg))
                    _state.update {
                        it.copy(
                            isProcessing = false,
                            lastPolishedText = finalText,
                            lastStatus = msg,
                            lastCostUsd = costUsd
                        )
                    }
                }
            } else {
                _state.update {
                    it.copy(
                        isProcessing = false,
                        lastPolishedText = finalText,
                        lastStatus = "✓ 潤飾完成",
                        lastCostUsd = costUsd
                    )
                }
            }

            if (settings.speakTyplessReplies && finalText.isNotBlank()) {
                _events.tryEmit(TyplessEvent.Speak(finalText))
            }
            return finalText
        } catch (e: Exception) {
            val err = RedactingLogger.redact(e.message ?: e.javaClass.simpleName)
            RedactingLogger.log("Typless", "Error: $err")
            // Fallback: still insert raw text if LLM fails so user never loses their speech
            if (insertIntoScreen && controller != null && controller.isReady()) {
                controller.insertTextAtCursor(raw, settings.typlessPressEnterAfter)
            }
            val msg = "⚠ AI 潤飾失敗，已改用原文：${raw.take(30)}"
            _events.tryEmit(TyplessEvent.Toast(msg))
            _state.update {
                it.copy(
                    isProcessing = false,
                    lastPolishedText = raw,
                    lastStatus = msg
                )
            }
            return raw
        }
    }
}
