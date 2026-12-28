package com.skydive.mobile

import com.skydive.mobile.agent.ActionType
import com.skydive.mobile.agent.AgentAction
import com.skydive.mobile.agent.AnnotationType
import com.skydive.mobile.agent.SafetyGuard
import com.skydive.mobile.agent.ScreenSnapshot
import com.skydive.mobile.agent.SkydiveAgentEngine
import com.skydive.mobile.agent.UiNodeInfo
import com.skydive.mobile.data.ModelPricingCatalog
import com.skydive.mobile.data.ProviderPreset
import com.skydive.mobile.data.RedactingLogger
import com.skydive.mobile.data.SafetyPolicy
import com.skydive.mobile.data.TokenUsage
import com.skydive.mobile.llm.ActionJsonParser
import com.skydive.mobile.llm.LlmClient
import com.skydive.mobile.overlay.VoiceController
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class SkydiveCoreUnitTest {

    @Test
    fun hasAllTwelveUrProviderPresets() {
        assertEquals(12, ProviderPreset.entries.size)
        assertFalse(ProviderPreset.OLLAMA.requiresApiKey)
        assertTrue(ProviderPreset.DEEPSEEK.requiresApiKey)
        val ollamaPrice = ModelPricingCatalog.resolvePricing(ProviderPreset.OLLAMA, "qwen2.5vl:7b")
        assertEquals(0.0, ollamaPrice.inputPerMillionUsd, 1e-9)
        assertEquals(0.0, ollamaPrice.outputPerMillionUsd, 1e-9)
    }

    @Test
    fun parsesBatchedActionsThinkTagsAndStepBadges() {
        val raw = """
            <think>First tap the search field, then type Lo-fi and press enter.</think>
            ```json
            {
              "thought": "Search YouTube",
              "status": "acting",
              "message": "搜尋 Lo-fi 音樂",
              "annotations": [
                {"type": "circle", "x": 812, "y": 140, "step": 1, "label": "搜尋掣", "color": "#C084FC"}
              ],
              "actions": [
                {"type": "tap", "element_id": 7, "x": 0.45, "y": 0.12},
                {"type": "type", "text": "Lo-fi", "press_enter": true}
              ]
            }
            ```
        """.trimIndent()

        val plan = ActionJsonParser.parseTurnPlan(raw)
        assertEquals("acting", plan.status)
        assertEquals(2, plan.actions.size)
        assertEquals(ActionType.TAP, plan.actions[0].type)
        assertEquals(7, plan.actions[0].elementId)
        assertEquals(450, plan.actions[0].x)
        assertEquals(120, plan.actions[0].y)
        assertEquals(ActionType.TYPE, plan.actions[1].type)
        assertEquals("Lo-fi", plan.actions[1].text)
        assertTrue(plan.actions[1].pressEnter)
        assertEquals(1, plan.annotations.size)
        assertEquals(1, plan.annotations[0].stepBadge)
        assertEquals(AnnotationType.CIRCLE, plan.annotations[0].type)
    }

    @Test
    fun parsesDeepSeekDsmlAndQwenToolCalls() {
        val dsml = """
            <｜DSML｜invoke name="tap">
              <｜DSML｜parameter name="element_id">4</｜DSML｜parameter>
              <｜DSML｜parameter name="x">510</｜DSML｜parameter>
              <｜DSML｜parameter name="y">620</｜DSML｜parameter>
            </｜DSML｜invoke>
        """.trimIndent()

        val dsmlPlan = ActionJsonParser.parseTurnPlan(dsml)
        assertEquals(1, dsmlPlan.actions.size)
        assertEquals(ActionType.TAP, dsmlPlan.actions[0].type)
        assertEquals(4, dsmlPlan.actions[0].elementId)
        assertEquals(510, dsmlPlan.actions[0].x)

        val qwenTool = """
            <tool_call>
            {"name": "open_app", "arguments": {"app_name": "YouTube"}}
            </tool_call>
        """.trimIndent()
        val qwenPlan = ActionJsonParser.parseTurnPlan(qwenTool)
        assertEquals(1, qwenPlan.actions.size)
        assertEquals(ActionType.OPEN_APP, qwenPlan.actions[0].type)
        assertEquals("YouTube", qwenPlan.actions[0].appName)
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
    fun resolvesEndpointsAndRedactsSecrets() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            LlmClient.resolveOpenAiEndpoint("https://api.deepseek.com/v1")
        )
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            LlmClient.resolveOpenAiEndpoint("https://open.bigmodel.cn/api/paas/v4")
        )
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            LlmClient.resolveAnthropicEndpoint("https://api.anthropic.com/v1")
        )

        val masked = RedactingLogger.redact("Authorization: Bearer sk-1234567890abcdef and key sk-ant-9876543210xyz")
        assertFalse(masked.contains("sk-1234567890abcdef"))
        assertFalse(masked.contains("sk-ant-9876543210xyz"))
        assertTrue(masked.contains("***REDACTED***"))
    }

    @Test
    fun parsesDeepSeekAnthropicUsageAndFallbackEstimation() {
        val dsUsageJson = JSONObject(
            """{"prompt_tokens": 2000, "prompt_cache_hit_tokens": 1000, "completion_tokens": 500}"""
        )
        val dsUsage = LlmClient.parseOpenAiUsage(dsUsageJson)
        assertEquals(2000L, dsUsage.inputTokens)
        assertEquals(1000L, dsUsage.cachedInputTokens)
        assertEquals(500L, dsUsage.outputTokens)

        val peakTime = ZonedDateTime.of(2026, 12, 21, 2, 0, 0, 0, ZoneOffset.UTC)
        val peakPricing = ModelPricingCatalog.resolvePricing(ProviderPreset.DEEPSEEK, "deepseek-flash", nowUtc = peakTime)
        assertEquals(0.000906, ModelPricingCatalog.calculateCostUsd(dsUsage, peakPricing), 1e-9)

        val offPeakTime = ZonedDateTime.of(2026, 12, 26, 2, 0, 0, 0, ZoneOffset.UTC)
        val offPeakPricing = ModelPricingCatalog.resolvePricing(ProviderPreset.DEEPSEEK, "deepseek-flash", nowUtc = offPeakTime)
        assertEquals(0.000453, ModelPricingCatalog.calculateCostUsd(dsUsage, offPeakPricing), 1e-9)

        val claudeJson = JSONObject(
            """{"input_tokens": 400, "cache_read_input_tokens": 600, "output_tokens": 200}"""
        )
        val claudeUsage = LlmClient.parseAnthropicUsage(claudeJson)
        assertEquals(1000L, claudeUsage.inputTokens)
        assertEquals(600L, claudeUsage.cachedInputTokens)

        val est = ModelPricingCatalog.estimateFallbackUsage("Hello screen", "Done", hasImage = true)
        assertTrue(est.isEstimated)
        assertTrue(est.inputTokens >= 768L)
    }

    @Test
    fun detectsCantoneseStopWordsSanitizesTtsAndComputesMicCountdown() {
        assertTrue(SkydiveAgentEngine.isStopCommand("唔好郁！"))
        assertTrue(SkydiveAgentEngine.isStopCommand("停手"))
        assertTrue(SkydiveAgentEngine.isStopCommand("咪郁"))
        assertTrue(SkydiveAgentEngine.isStopCommand("stop"))
        assertFalse(SkydiveAgentEngine.isStopCommand("幫我打開設定"))

        val cleanedTts = VoiceController.sanitizeForTts("**完成！** 請睇 [呢度](https://example.com) ```code``` https://abc.xyz")
        assertFalse(cleanedTts.contains("https://"))
        assertFalse(cleanedTts.contains("**"))
        assertTrue(cleanedTts.contains("完成"))
        assertTrue(cleanedTts.contains("呢度"))

        assertEquals(1000L, SkydiveAgentEngine.AUTO_CLEAR_ANNOTATIONS_DELAY_MS)
        assertEquals(null, VoiceController.computeRemainingSeconds(15, 20_000L, 1_000L, isPaused = true))
        assertEquals(null, VoiceController.computeRemainingSeconds(0, 99_000L, 1_000L, isPaused = false))
        assertEquals(11, VoiceController.computeRemainingSeconds(15, 5_200L, 1_000L, isPaused = false))
        assertEquals(0, VoiceController.computeRemainingSeconds(15, 16_000L, 1_000L, isPaused = false))
    }
}
