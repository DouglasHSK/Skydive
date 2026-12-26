package com.skydive.mobile

import com.skydive.mobile.agent.ActionType
import com.skydive.mobile.agent.AgentAction
import com.skydive.mobile.agent.AnnotationType
import com.skydive.mobile.agent.SafetyGuard
import com.skydive.mobile.agent.ScreenSnapshot
import com.skydive.mobile.agent.UiNodeInfo
import com.skydive.mobile.data.ModelPricingCatalog
import com.skydive.mobile.data.ProviderPreset
import com.skydive.mobile.data.SafetyPolicy
import com.skydive.mobile.data.TokenUsage
import com.skydive.mobile.llm.ActionJsonParser
import com.skydive.mobile.llm.LlmClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class SkydiveCoreUnitTest {

    @Test
    fun parsesMarkdownFencedTapActionWithNormalizedCoords() {
        val raw = """
            Here is the next step:
            ```json
            {
              "action": "tap",
              "element_id": 7,
              "x": 0.45,
              "y": 0.82,
              "thought": "Tap the search bar",
              "message": "點擊搜尋欄"
            }
            ```
        """.trimIndent()

        val parsed = ActionJsonParser.parse(raw)
        assertEquals(ActionType.TAP, parsed.type)
        assertEquals(7, parsed.elementId)
        assertEquals(450, parsed.x)
        assertEquals(820, parsed.y)
        assertEquals("點擊搜尋欄", parsed.message)
    }

    @Test
    fun parsesGuideAnnotationsCorrectly() {
        val raw = """
            {
              "action": "annotate",
              "annotations": [
                {"type": "circle", "x": 812, "y": 140, "label": "點這裡開啟設定", "color": "#C084FC"},
                {"type": "box", "x": 100, "y": 200, "x2": 900, "y2": 320, "label": "深色模式開關"}
              ],
              "message": "我已圈出設定按鈕"
            }
        """.trimIndent()

        val parsed = ActionJsonParser.parse(raw)
        assertEquals(ActionType.ANNOTATE, parsed.type)
        assertEquals(2, parsed.annotations.size)
        assertEquals(AnnotationType.CIRCLE, parsed.annotations[0].type)
        assertEquals(812, parsed.annotations[0].xNorm)
        assertEquals(AnnotationType.BOX, parsed.annotations[1].type)
        assertEquals(900, parsed.annotations[1].x2Norm)
    }

    @Test
    fun safetyGuardFlagsChineseAndEnglishHighRiskActions() {
        val sendNode = UiNodeInfo(
            id = 3,
            text = "傳送",
            contentDesc = "Send message",
            className = "Button",
            resourceId = "btn_send",
            clickable = true,
            editable = false,
            scrollable = false,
            checked = null,
            leftNorm = 800,
            topNorm = 880,
            rightNorm = 960,
            bottomNorm = 940,
            centerXNorm = 880,
            centerYNorm = 910,
            leftPx = 800,
            topPx = 1760,
            rightPx = 960,
            bottomPx = 1880
        )
        val snapshot = ScreenSnapshot(
            packageName = "com.whatsapp",
            widthPx = 1000,
            heightPx = 2000,
            screenshotBase64 = null,
            uiTreeSummary = "",
            nodes = listOf(sendNode)
        )

        val tapSend = AgentAction(type = ActionType.TAP, elementId = 3, x = 880, y = 910)
        val risk = SafetyGuard.evaluate(tapSend, snapshot, SafetyPolicy.ASK_HIGH_RISK)
        assertTrue(risk.needsConfirmation)

        val autoRisk = SafetyGuard.evaluate(tapSend, snapshot, SafetyPolicy.AUTO)
        assertFalse(autoRisk.needsConfirmation)
    }

    @Test
    fun resolvesDeepSeekAndProviderEndpoints() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            LlmClient.resolveOpenAiEndpoint("https://api.deepseek.com/v1")
        )
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            LlmClient.resolveOpenAiEndpoint("https://api.deepseek.com/")
        )
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            LlmClient.resolveAnthropicEndpoint("https://api.anthropic.com/v1")
        )
    }

    @Test
    fun parsesDeepSeekAndAnthropicTokenUsageAndCalculatesCost() {
        val dsUsageJson = JSONObject(
            """{"prompt_tokens": 2000, "prompt_cache_hit_tokens": 1000, "completion_tokens": 500}"""
        )
        val dsUsage = LlmClient.parseOpenAiUsage(dsUsageJson)
        assertEquals(2000L, dsUsage.inputTokens)
        assertEquals(1000L, dsUsage.cachedInputTokens)
        assertEquals(1000L, dsUsage.uncachedInputTokens)
        assertEquals(500L, dsUsage.outputTokens)

        // Monday 02:00 UTC -> DeepSeek Peak: uncached $0.30/1M, cached $0.006/1M, output $1.20/1M
        val peakTime = ZonedDateTime.of(2026, 12, 21, 2, 0, 0, 0, ZoneOffset.UTC)
        val peakPricing = ModelPricingCatalog.resolvePricing(ProviderPreset.DEEPSEEK, "deepseek-flash", nowUtc = peakTime)
        val peakCost = ModelPricingCatalog.calculateCostUsd(dsUsage, peakPricing)
        // 1000/1M * 0.30 + 1000/1M * 0.006 + 500/1M * 1.20 = 0.0003 + 0.000006 + 0.0006 = 0.000906
        assertEquals(0.000906, peakCost, 1e-9)

        // Saturday 02:00 UTC -> Off-Peak (50% off)
        val offPeakTime = ZonedDateTime.of(2026, 12, 26, 2, 0, 0, 0, ZoneOffset.UTC)
        val offPeakPricing = ModelPricingCatalog.resolvePricing(ProviderPreset.DEEPSEEK, "deepseek-flash", nowUtc = offPeakTime)
        val offPeakCost = ModelPricingCatalog.calculateCostUsd(dsUsage, offPeakPricing)
        assertEquals(0.000453, offPeakCost, 1e-9)

        val claudeJson = JSONObject(
            """{"input_tokens": 400, "cache_read_input_tokens": 600, "output_tokens": 200}"""
        )
        val claudeUsage = LlmClient.parseAnthropicUsage(claudeJson)
        assertEquals(1000L, claudeUsage.inputTokens)
        assertEquals(600L, claudeUsage.cachedInputTokens)
        assertEquals(200L, claudeUsage.outputTokens)

        val openRouterUsage = TokenUsage(inputTokens = 1000, outputTokens = 100, providerReportedCostUsd = 0.00123)
        assertEquals(0.00123, ModelPricingCatalog.calculateCostUsd(openRouterUsage, peakPricing), 1e-9)
    }

    @Test
    fun computesMicIdleTimeoutCountdownCorrectly() {
        // Paused while agent is running or user is speaking -> returns null
        assertEquals(
            null,
            com.skydive.mobile.overlay.VoiceController.computeRemainingSeconds(
                timeoutSeconds = 15,
                nowElapsedMs = 20_000L,
                idleBaseElapsedMs = 1_000L,
                isPaused = true
            )
        )
        // Manual close mode (timeout = 0) -> returns null
        assertEquals(
            null,
            com.skydive.mobile.overlay.VoiceController.computeRemainingSeconds(
                timeoutSeconds = 0,
                nowElapsedMs = 99_000L,
                idleBaseElapsedMs = 1_000L,
                isPaused = false
            )
        )
        // 4.2s elapsed out of 15s -> 11s remaining
        assertEquals(
            11,
            com.skydive.mobile.overlay.VoiceController.computeRemainingSeconds(
                timeoutSeconds = 15,
                nowElapsedMs = 5_200L,
                idleBaseElapsedMs = 1_000L,
                isPaused = false
            )
        )
        // Elapsed >= 15s -> 0 (auto-close triggers)
        assertEquals(
            0,
            com.skydive.mobile.overlay.VoiceController.computeRemainingSeconds(
                timeoutSeconds = 15,
                nowElapsedMs = 16_000L,
                idleBaseElapsedMs = 1_000L,
                isPaused = false
            )
        )
    }
}
