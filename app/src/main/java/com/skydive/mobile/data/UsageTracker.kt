package com.skydive.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

data class TokenUsage(
    val inputTokens: Long = 0L,
    val cachedInputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val providerReportedCostUsd: Double? = null,
    val isEstimated: Boolean = false
) {
    val totalTokens: Long get() = inputTokens + outputTokens
    val uncachedInputTokens: Long get() = (inputTokens - cachedInputTokens).coerceAtLeast(0L)
}

data class ModelPricing(
    val inputPerMillionUsd: Double,
    val cachedInputPerMillionUsd: Double,
    val outputPerMillionUsd: Double,
    val note: String = ""
)

data class ModelUsageRecord(
    val modelKey: String,
    val providerName: String,
    val modelName: String,
    val calls: Int = 0,
    val inputTokens: Long = 0L,
    val cachedInputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val costUsd: Double = 0.0
) {
    val totalTokens: Long get() = inputTokens + outputTokens
}

data class UsageSummary(
    val sessionCalls: Int = 0,
    val sessionInputTokens: Long = 0L,
    val sessionCachedTokens: Long = 0L,
    val sessionOutputTokens: Long = 0L,
    val sessionCostUsd: Double = 0.0,
    val todayDate: String = "",
    val todayCalls: Int = 0,
    val todayInputTokens: Long = 0L,
    val todayOutputTokens: Long = 0L,
    val todayCostUsd: Double = 0.0,
    val totalCalls: Int = 0,
    val totalInputTokens: Long = 0L,
    val totalCachedTokens: Long = 0L,
    val totalOutputTokens: Long = 0L,
    val totalCostUsd: Double = 0.0,
    val perModel: List<ModelUsageRecord> = emptyList()
) {
    val sessionTotalTokens: Long get() = sessionInputTokens + sessionOutputTokens
    val todayTotalTokens: Long get() = todayInputTokens + todayOutputTokens
    val lifetimeTotalTokens: Long get() = totalInputTokens + totalOutputTokens
}

object ModelPricingCatalog {
    const val USD_TO_HKD = 7.78

    /**
     * Fallback token estimator when a provider omits the `usage` object (FR-11).
     */
    fun estimateFallbackUsage(promptText: String, replyText: String, hasImage: Boolean): TokenUsage {
        val textIn = (promptText.length / 3L).coerceAtLeast(32L)
        val imgIn = if (hasImage) 768L else 0L
        val out = (replyText.length / 3L).coerceAtLeast(16L)
        return TokenUsage(
            inputTokens = textIn + imgIn,
            outputTokens = out,
            isEstimated = true
        )
    }

    /**
     * DeepSeek peak hours: Mon-Fri 01:00-04:00 & 06:00-10:00 UTC.
     * All other hours and weekends are Off-Peak (50% off).
     */
    fun isDeepSeekPeakHour(nowUtc: ZonedDateTime = ZonedDateTime.now(ZoneOffset.UTC)): Boolean {
        val dow = nowUtc.dayOfWeek
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return false
        val hour = nowUtc.hour
        return (hour in 1..3) || (hour in 6..9)
    }

    fun resolvePricing(
        provider: ProviderPreset,
        model: String,
        customInputPerMillion: Double? = null,
        customOutputPerMillion: Double? = null,
        nowUtc: ZonedDateTime = ZonedDateTime.now(ZoneOffset.UTC)
    ): ModelPricing {
        if (customInputPerMillion != null && customOutputPerMillion != null &&
            customInputPerMillion >= 0.0 && customOutputPerMillion >= 0.0
        ) {
            return ModelPricing(
                inputPerMillionUsd = customInputPerMillion,
                cachedInputPerMillionUsd = customInputPerMillion * 0.25,
                outputPerMillionUsd = customOutputPerMillion,
                note = "Custom rate"
            )
        }

        val m = model.trim().lowercase()

        // Local Ollama / LAN servers default to $0
        if (provider == ProviderPreset.OLLAMA || provider == ProviderPreset.CUSTOM) {
            return ModelPricing(0.0, 0.0, 0.0, "Local / Custom (\$0 預設，可自訂)")
        }

        // DeepSeek official pricing (Peak vs Off-Peak)
        if (m.contains("deepseek")) {
            val peak = isDeepSeekPeakHour(nowUtc)
            val isPro = m.contains("pro")
            return if (isPro) {
                if (peak) {
                    ModelPricing(1.32, 0.044, 3.96, "DeepSeek Peak")
                } else {
                    ModelPricing(0.66, 0.022, 1.98, "DeepSeek Off-Peak (50% off)")
                }
            } else {
                // deepseek-flash (DeepSeek-V4.1-Flash-1214)
                if (peak) {
                    ModelPricing(0.30, 0.006, 1.20, "DeepSeek Peak")
                } else {
                    ModelPricing(0.15, 0.003, 0.60, "DeepSeek Off-Peak (50% off)")
                }
            }
        }

        // Groq
        if (provider == ProviderPreset.GROQ || m.contains("llama-4")) {
            return ModelPricing(0.11, 0.05, 0.34, "Groq Fast")
        }

        // Zhipu GLM
        if (provider == ProviderPreset.ZHIPU || m.contains("glm")) {
            return if (m.contains("flash")) {
                ModelPricing(0.0, 0.0, 0.0, "Zhipu GLM-4V-Flash")
            } else {
                ModelPricing(0.70, 0.15, 0.70, "Zhipu GLM-4V-Plus")
            }
        }

        // OpenAI
        if (m.contains("gpt-5")) {
            return ModelPricing(2.50, 0.25, 10.00, "OpenAI GPT-5")
        }
        if (m.contains("gpt-4.1-mini") || m.contains("gpt-4o-mini")) {
            return ModelPricing(0.40, 0.10, 1.60, "OpenAI Mini")
        }
        if (m.contains("gpt-4o") || m.contains("gpt-4.1")) {
            return ModelPricing(2.50, 1.25, 10.00, "OpenAI GPT-4")
        }

        // Anthropic Claude
        if (m.contains("claude") && m.contains("opus")) {
            return ModelPricing(15.00, 1.50, 75.00, "Anthropic Opus")
        }
        if (m.contains("claude") && m.contains("haiku")) {
            return ModelPricing(1.00, 0.10, 5.00, "Anthropic Haiku")
        }
        if (m.contains("claude")) {
            return ModelPricing(3.00, 0.30, 15.00, "Anthropic Sonnet")
        }

        // Google Gemini
        if (m.contains("gemini") && m.contains("pro")) {
            return ModelPricing(1.25, 0.31, 10.00, "Gemini Pro")
        }
        if (m.contains("gemini")) {
            return ModelPricing(0.30, 0.075, 2.50, "Gemini Flash")
        }

        // Qwen VL / SiliconFlow
        if (m.contains("qwen")) {
            return ModelPricing(0.40, 0.10, 1.20, "Qwen VL")
        }

        // Fallback generic estimate
        return ModelPricing(0.50, 0.10, 1.50, "Estimated rate")
    }

    fun calculateCostUsd(usage: TokenUsage, pricing: ModelPricing): Double {
        usage.providerReportedCostUsd?.let { reported ->
            if (reported >= 0.0) return reported
        }
        val uncachedInCost = (usage.uncachedInputTokens / 1_000_000.0) * pricing.inputPerMillionUsd
        val cachedInCost = (usage.cachedInputTokens / 1_000_000.0) * pricing.cachedInputPerMillionUsd
        val outCost = (usage.outputTokens / 1_000_000.0) * pricing.outputPerMillionUsd
        return uncachedInCost + cachedInCost + outCost
    }

    fun formatTokens(count: Long): String {
        return when {
            count >= 1_000_000L -> String.format(Locale.US, "%.2fM", count / 1_000_000.0)
            count >= 10_000L -> String.format(Locale.US, "%.1fk", count / 1_000.0)
            count >= 1_000L -> String.format(Locale.US, "%.2fk", count / 1_000.0)
            else -> count.toString()
        }
    }

    fun formatUsd(usd: Double): String {
        return when {
            usd <= 0.0 -> "\$0.0000"
            usd < 0.01 -> String.format(Locale.US, "\$%.5f", usd)
            usd < 1.0 -> String.format(Locale.US, "\$%.4f", usd)
            else -> String.format(Locale.US, "\$%.2f", usd)
        }
    }

    fun formatHkd(usd: Double): String {
        val hkd = usd * USD_TO_HKD
        return when {
            hkd <= 0.0 -> "HK\$0.00"
            hkd < 0.1 -> String.format(Locale.US, "HK\$%.4f", hkd)
            else -> String.format(Locale.US, "HK\$%.2f", hkd)
        }
    }
}

class UsageTracker(context: Context) {
    private val prefs = context.getSharedPreferences("skydive_usage_stats", Context.MODE_PRIVATE)
    private val _summary = MutableStateFlow(loadPersisted())
    val summary: StateFlow<UsageSummary> = _summary.asStateFlow()

    private fun todayKey(): String = LocalDate.now().toString()

    private fun loadPersisted(): UsageSummary {
        val today = todayKey()
        val savedDay = prefs.getString("today_date", today) ?: today
        val isSameDay = savedDay == today

        val modelList = parseModelRecords(prefs.getString("per_model_json", "[]") ?: "[]")

        return UsageSummary(
            todayDate = today,
            todayCalls = if (isSameDay) prefs.getInt("today_calls", 0) else 0,
            todayInputTokens = if (isSameDay) prefs.getLong("today_in", 0L) else 0L,
            todayOutputTokens = if (isSameDay) prefs.getLong("today_out", 0L) else 0L,
            todayCostUsd = if (isSameDay) java.lang.Double.longBitsToDouble(prefs.getLong("today_cost_bits", 0L)) else 0.0,
            totalCalls = prefs.getInt("total_calls", 0),
            totalInputTokens = prefs.getLong("total_in", 0L),
            totalCachedTokens = prefs.getLong("total_cached", 0L),
            totalOutputTokens = prefs.getLong("total_out", 0L),
            totalCostUsd = java.lang.Double.longBitsToDouble(prefs.getLong("total_cost_bits", 0L)),
            perModel = modelList
        )
    }

    @Synchronized
    fun startNewSession() {
        val cur = _summary.value
        _summary.value = cur.copy(
            sessionCalls = 0,
            sessionInputTokens = 0L,
            sessionCachedTokens = 0L,
            sessionOutputTokens = 0L,
            sessionCostUsd = 0.0
        )
    }

    @Synchronized
    fun recordCall(
        settings: SkydiveSettings,
        usage: TokenUsage
    ): Double {
        val pricing = ModelPricingCatalog.resolvePricing(
            provider = settings.provider,
            model = settings.model,
            customInputPerMillion = settings.customInputPricePerMillion,
            customOutputPerMillion = settings.customOutputPricePerMillion
        )
        val costUsd = ModelPricingCatalog.calculateCostUsd(usage, pricing)

        val today = todayKey()
        val cur = _summary.value
        val sameDay = cur.todayDate == today

        val key = "${settings.provider.displayName}::${settings.model.trim()}"
        val updatedModels = cur.perModel.toMutableList()
        val idx = updatedModels.indexOfFirst { it.modelKey == key }
        if (idx >= 0) {
            val prev = updatedModels[idx]
            updatedModels[idx] = prev.copy(
                calls = prev.calls + 1,
                inputTokens = prev.inputTokens + usage.inputTokens,
                cachedInputTokens = prev.cachedInputTokens + usage.cachedInputTokens,
                outputTokens = prev.outputTokens + usage.outputTokens,
                costUsd = prev.costUsd + costUsd
            )
        } else {
            updatedModels.add(
                ModelUsageRecord(
                    modelKey = key,
                    providerName = settings.provider.displayName,
                    modelName = settings.model.trim(),
                    calls = 1,
                    inputTokens = usage.inputTokens,
                    cachedInputTokens = usage.cachedInputTokens,
                    outputTokens = usage.outputTokens,
                    costUsd = costUsd
                )
            )
        }
        updatedModels.sortByDescending { it.costUsd }

        val next = UsageSummary(
            sessionCalls = cur.sessionCalls + 1,
            sessionInputTokens = cur.sessionInputTokens + usage.inputTokens,
            sessionCachedTokens = cur.sessionCachedTokens + usage.cachedInputTokens,
            sessionOutputTokens = cur.sessionOutputTokens + usage.outputTokens,
            sessionCostUsd = cur.sessionCostUsd + costUsd,
            todayDate = today,
            todayCalls = (if (sameDay) cur.todayCalls else 0) + 1,
            todayInputTokens = (if (sameDay) cur.todayInputTokens else 0L) + usage.inputTokens,
            todayOutputTokens = (if (sameDay) cur.todayOutputTokens else 0L) + usage.outputTokens,
            todayCostUsd = (if (sameDay) cur.todayCostUsd else 0.0) + costUsd,
            totalCalls = cur.totalCalls + 1,
            totalInputTokens = cur.totalInputTokens + usage.inputTokens,
            totalCachedTokens = cur.totalCachedTokens + usage.cachedInputTokens,
            totalOutputTokens = cur.totalOutputTokens + usage.outputTokens,
            totalCostUsd = cur.totalCostUsd + costUsd,
            perModel = updatedModels
        )

        _summary.value = next
        persist(next)
        return costUsd
    }

    @Synchronized
    fun resetAll() {
        val empty = UsageSummary(todayDate = todayKey())
        _summary.value = empty
        prefs.edit().clear().apply()
    }

    private fun persist(s: UsageSummary) {
        val arr = JSONArray()
        for (rec in s.perModel) {
            arr.put(
                JSONObject()
                    .put("k", rec.modelKey)
                    .put("p", rec.providerName)
                    .put("m", rec.modelName)
                    .put("c", rec.calls)
                    .put("i", rec.inputTokens)
                    .put("ch", rec.cachedInputTokens)
                    .put("o", rec.outputTokens)
                    .put("u", rec.costUsd)
            )
        }
        prefs.edit()
            .putString("today_date", s.todayDate)
            .putInt("today_calls", s.todayCalls)
            .putLong("today_in", s.todayInputTokens)
            .putLong("today_out", s.todayOutputTokens)
            .putLong("today_cost_bits", java.lang.Double.doubleToRawLongBits(s.todayCostUsd))
            .putInt("total_calls", s.totalCalls)
            .putLong("total_in", s.totalInputTokens)
            .putLong("total_cached", s.totalCachedTokens)
            .putLong("total_out", s.totalOutputTokens)
            .putLong("total_cost_bits", java.lang.Double.doubleToRawLongBits(s.totalCostUsd))
            .putString("per_model_json", arr.toString())
            .apply()
    }

    private fun parseModelRecords(raw: String): List<ModelUsageRecord> {
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        ModelUsageRecord(
                            modelKey = o.optString("k"),
                            providerName = o.optString("p"),
                            modelName = o.optString("m"),
                            calls = o.optInt("c", 0),
                            inputTokens = o.optLong("i", 0L),
                            cachedInputTokens = o.optLong("ch", 0L),
                            outputTokens = o.optLong("o", 0L),
                            costUsd = o.optDouble("u", 0.0)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
