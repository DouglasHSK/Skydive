package com.skydive.mobile.llm

import com.skydive.mobile.agent.ActionType
import com.skydive.mobile.agent.AgentAction
import com.skydive.mobile.agent.AnnotationType
import com.skydive.mobile.agent.OverlayAnnotation
import org.json.JSONArray
import org.json.JSONObject

object ActionJsonParser {

    fun parse(rawContent: String): AgentAction {
        val jsonStr = extractJsonObject(rawContent)
            ?: return AgentAction(
                type = ActionType.DONE,
                thought = "Model returned non-JSON text",
                message = rawContent.trim().take(280)
            )

        val obj = JSONObject(jsonStr)
        val rawType = obj.optString("action", obj.optString("type", "done"))
        val actionType = ActionType.fromWire(rawType)

        val elementId = if (obj.has("element_id") && !obj.isNull("element_id")) {
            obj.optInt("element_id", -1).takeIf { it >= 0 }
        } else {
            null
        }

        val x = readCoord(obj, "x")
        val y = readCoord(obj, "y")
        val x2 = readCoord(obj, "x2")
        val y2 = readCoord(obj, "y2")

        val annotations = parseAnnotations(obj.optJSONArray("annotations"))

        return AgentAction(
            type = actionType,
            elementId = elementId,
            x = x,
            y = y,
            x2 = x2,
            y2 = y2,
            text = obj.optString("text", "").takeIf { it.isNotEmpty() },
            direction = obj.optString("direction", "").takeIf { it.isNotEmpty() },
            appName = obj.optString("app_name", obj.optString("app", "")).takeIf { it.isNotEmpty() },
            durationMs = if (obj.has("duration_ms") && !obj.isNull("duration_ms")) {
                obj.optLong("duration_ms", 400L).coerceIn(100L, 5000L)
            } else {
                null
            },
            pressEnter = obj.optBoolean("press_enter", false),
            annotations = annotations,
            thought = obj.optString("thought", "").trim(),
            message = obj.optString("message", obj.optString("reply", "")).trim(),
            requiresConfirmation = obj.optBoolean("requires_confirmation", false),
            riskReason = obj.optString("risk_reason", "").takeIf { it.isNotBlank() }
        )
    }

    private fun readCoord(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.optDouble(key, Double.NaN)
        if (value.isNaN()) return null
        // Support both 0..1 floats and 0..1000 normalized integers
        val norm = if (value > 0.0 && value <= 1.0) (value * 1000.0).toInt() else value.toInt()
        return norm.coerceIn(0, 1000)
    }

    private fun parseAnnotations(array: JSONArray?): List<OverlayAnnotation> {
        if (array == null) return emptyList()
        val result = mutableListOf<OverlayAnnotation>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val typeStr = item.optString("type", "circle").trim().lowercase()
            val type = when (typeStr) {
                "box", "rect", "rectangle" -> AnnotationType.BOX
                "pointer", "arrow" -> AnnotationType.POINTER
                "note", "text", "callout" -> AnnotationType.NOTE
                else -> AnnotationType.CIRCLE
            }
            val x = readCoord(item, "x") ?: 500
            val y = readCoord(item, "y") ?: 500
            val x2 = readCoord(item, "x2") ?: x
            val y2 = readCoord(item, "y2") ?: y
            val label = item.optString("label", item.optString("text", "")).trim()
            val color = item.optString("color", "#38BDF8").trim().ifBlank { "#38BDF8" }
            result.add(
                OverlayAnnotation(
                    type = type,
                    xNorm = x,
                    yNorm = y,
                    x2Norm = x2,
                    y2Norm = y2,
                    label = label,
                    colorHex = color
                )
            )
        }
        return result
    }

    internal fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        // Strip markdown code fence if present
        val fenceRegex = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?\\})\\s*```", RegexOption.IGNORE_CASE)
        fenceRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it.trim() }

        // Find outermost balanced JSON object
        val start = trimmed.indexOf('{')
        if (start == -1) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until trimmed.length) {
            val c = trimmed[i]
            if (escape) {
                escape = false
                continue
            }
            if (c == '\\' && inString) {
                escape = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        return trimmed.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }
}
