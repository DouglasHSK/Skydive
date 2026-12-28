package com.skydive.mobile.llm

import com.skydive.mobile.agent.ActionType
import com.skydive.mobile.agent.AgentAction
import com.skydive.mobile.agent.AgentTurnPlan
import com.skydive.mobile.agent.AnnotationType
import com.skydive.mobile.agent.OverlayAnnotation
import org.json.JSONArray
import org.json.JSONObject

/**
 * Multi-format LLM response parser aligned with UR FR-02:
 * - Strips `<think>...</think>` blocks
 * - Supports standard single `"action"` AND batched `"actions": [...]` arrays
 * - Parses DeepSeek native DSML `<｜DSML｜invoke name="...">` tags
 * - Parses Qwen / Hermes `<tool_call>{...}</tool_call>` blocks
 * - Normalizes both `0..1` fractions and `0..1000` coordinates
 */
object ActionJsonParser {

    private val thinkBlockRegex = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    private val dsmlInvokeRegex = Regex(
        "<[|｜]DSML[|｜]invoke\\s+name=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</[|｜]DSML[|｜]invoke>",
        RegexOption.IGNORE_CASE
    )
    private val dsmlParamRegex = Regex(
        "<[|｜]DSML[|｜]parameter\\s+name=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</[|｜]DSML[|｜]parameter>",
        RegexOption.IGNORE_CASE
    )
    private val toolCallRegex = Regex("<tool_call>\\s*(\\{[\\s\\S]*?\\})\\s*</tool_call>", RegexOption.IGNORE_CASE)

    fun parseTurnPlan(rawContent: String): AgentTurnPlan {
        val cleaned = thinkBlockRegex.replace(rawContent, "").trim()

        // 1. Check for DeepSeek DSML tool invocations
        val dsmlActions = parseDsmlInvokes(cleaned)
        if (dsmlActions.isNotEmpty()) {
            return AgentTurnPlan(
                status = "acting",
                actions = dsmlActions,
                annotations = emptyList(),
                thought = "Parsed DeepSeek DSML invocation",
                message = dsmlActions.first().message.ifBlank { "執行動作中…" }
            )
        }

        // 2. Check for Qwen / Hermes <tool_call> blocks
        val toolCallActions = parseToolCallBlocks(cleaned)
        if (toolCallActions.isNotEmpty()) {
            return AgentTurnPlan(
                status = "acting",
                actions = toolCallActions,
                annotations = emptyList(),
                thought = "Parsed <tool_call> block",
                message = toolCallActions.first().message.ifBlank { "執行動作中…" }
            )
        }

        // 3. Standard JSON object (single action OR batched actions)
        val jsonStr = extractJsonObject(cleaned)
            ?: return AgentTurnPlan(
                status = "done",
                actions = listOf(
                    AgentAction(
                        type = ActionType.DONE,
                        thought = "Model returned plain text",
                        message = cleaned.take(280)
                    )
                ),
                annotations = emptyList(),
                thought = "Model returned plain text",
                message = cleaned.take(280)
            )

        val obj = JSONObject(jsonStr)
        val thought = obj.optString("thought", "").trim()
        val message = obj.optString("message", obj.optString("reply", "")).trim()
        val annotations = parseAnnotations(obj.optJSONArray("annotations"))
        val explicitStatus = obj.optString("status", "").trim().lowercase()

        val actionsArray = obj.optJSONArray("actions")
        if (actionsArray != null) {
            val batch = mutableListOf<AgentAction>()
            for (i in 0 until actionsArray.length()) {
                val item = actionsArray.optJSONObject(i) ?: continue
                batch.add(parseSingleAction(item, thought, message, annotations))
            }
            val inferredStatus = when {
                explicitStatus.isNotEmpty() -> explicitStatus
                annotations.isNotEmpty() && batch.isEmpty() -> "guide"
                batch.isEmpty() -> "done"
                else -> "acting"
            }
            return AgentTurnPlan(
                status = inferredStatus,
                actions = batch,
                annotations = annotations,
                thought = thought,
                message = message
            )
        }

        // Backward-compatible single-action JSON
        val single = parseSingleAction(obj, thought, message, annotations)
        val inferredStatus = when {
            explicitStatus.isNotEmpty() -> explicitStatus
            single.type == ActionType.DONE -> "done"
            single.type == ActionType.ASK_USER -> "need_user"
            single.type == ActionType.ANNOTATE -> "guide"
            else -> "acting"
        }
        return AgentTurnPlan(
            status = inferredStatus,
            actions = listOf(single),
            annotations = annotations,
            thought = thought,
            message = message
        )
    }

    /**
     * Backward-compatible helper returning the primary action from a turn.
     */
    fun parse(rawContent: String): AgentAction {
        val plan = parseTurnPlan(rawContent)
        return plan.actions.firstOrNull() ?: AgentAction(
            type = if (plan.annotations.isNotEmpty()) ActionType.ANNOTATE else ActionType.DONE,
            annotations = plan.annotations,
            thought = plan.thought,
            message = plan.message
        )
    }

    private fun parseSingleAction(
        obj: JSONObject,
        defaultThought: String,
        defaultMessage: String,
        defaultAnnotations: List<OverlayAnnotation>
    ): AgentAction {
        val rawType = obj.optString("action", obj.optString("type", "done"))
        val actionType = ActionType.fromWire(rawType)

        val elementId = if (obj.has("element_id") && !obj.isNull("element_id")) {
            obj.optInt("element_id", -1).takeIf { it >= 0 }
        } else {
            null
        }

        val x = readCoord(obj, "x") ?: readCoord(obj, "x1")
        val y = readCoord(obj, "y") ?: readCoord(obj, "y1")
        val x2 = readCoord(obj, "x2")
        val y2 = readCoord(obj, "y2")

        val itemAnnotations = parseAnnotations(obj.optJSONArray("annotations")).ifEmpty { defaultAnnotations }

        return AgentAction(
            type = actionType,
            elementId = elementId,
            x = x,
            y = y,
            x2 = x2,
            y2 = y2,
            text = obj.optString("text", "").takeIf { it.isNotEmpty() },
            direction = obj.optString("direction", "").takeIf { it.isNotEmpty() },
            appName = obj.optString("app_name", obj.optString("target", obj.optString("app", "")))
                .takeIf { it.isNotEmpty() },
            durationMs = if (obj.has("duration_ms") && !obj.isNull("duration_ms")) {
                obj.optLong("duration_ms", 400L).coerceIn(100L, 5000L)
            } else if (obj.has("ms") && !obj.isNull("ms")) {
                obj.optLong("ms", 400L).coerceIn(100L, 5000L)
            } else {
                null
            },
            pressEnter = obj.optBoolean("press_enter", false),
            annotations = itemAnnotations,
            thought = obj.optString("thought", defaultThought).trim(),
            message = obj.optString("message", obj.optString("reply", defaultMessage)).trim(),
            requiresConfirmation = obj.optBoolean("requires_confirmation", false),
            riskReason = obj.optString("risk_reason", "").takeIf { it.isNotBlank() }
        )
    }

    private fun parseDsmlInvokes(text: String): List<AgentAction> {
        val matches = dsmlInvokeRegex.findAll(text).toList()
        if (matches.isEmpty()) return emptyList()
        return matches.map { match ->
            val name = match.groupValues[1].trim()
            val body = match.groupValues[2]
            val json = JSONObject().put("type", name)
            for (pm in dsmlParamRegex.findAll(body)) {
                val k = pm.groupValues[1].trim()
                val v = pm.groupValues[2].trim()
                when {
                    v.equals("true", true) -> json.put(k, true)
                    v.equals("false", true) -> json.put(k, false)
                    v.toIntOrNull() != null -> json.put(k, v.toInt())
                    v.toDoubleOrNull() != null -> json.put(k, v.toDouble())
                    else -> json.put(k, v)
                }
            }
            parseSingleAction(json, "", "", emptyList())
        }
    }

    private fun parseToolCallBlocks(text: String): List<AgentAction> {
        val matches = toolCallRegex.findAll(text).toList()
        if (matches.isEmpty()) return emptyList()
        val list = mutableListOf<AgentAction>()
        for (m in matches) {
            runCatching {
                val root = JSONObject(m.groupValues[1])
                val name = root.optString("name", root.optString("action", root.optString("type", "")))
                val args = root.optJSONObject("arguments") ?: root
                if (name.isNotBlank() && !args.has("type") && !args.has("action")) {
                    args.put("type", name)
                }
                list.add(parseSingleAction(args, "", "", emptyList()))
            }
        }
        return list
    }

    private fun readCoord(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.optDouble(key, Double.NaN)
        if (value.isNaN()) return null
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
                "box", "rect", "rectangle", "highlight" -> AnnotationType.BOX
                "pointer", "arrow" -> AnnotationType.POINTER
                "note", "text", "callout", "label" -> AnnotationType.NOTE
                else -> AnnotationType.CIRCLE
            }
            val x = readCoord(item, "x") ?: 500
            val y = readCoord(item, "y") ?: 500
            val w = readCoord(item, "w")
            val h = readCoord(item, "h")
            val x2 = readCoord(item, "x2") ?: if (w != null) (x + w).coerceIn(0, 1000) else x
            val y2 = readCoord(item, "y2") ?: if (h != null) (y + h).coerceIn(0, 1000) else y
            val label = item.optString("label", item.optString("text", "")).trim()
            val color = item.optString("color", "#38BDF8").trim().ifBlank { "#38BDF8" }
            val stepBadge = if (item.has("step") && !item.isNull("step")) {
                item.optInt("step", -1).takeIf { it > 0 }
            } else {
                null
            }
            result.add(
                OverlayAnnotation(
                    type = type,
                    xNorm = x,
                    yNorm = y,
                    x2Norm = x2,
                    y2Norm = y2,
                    label = label,
                    colorHex = color,
                    stepBadge = stepBadge
                )
            )
        }
        return result
    }

    internal fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        val fenceRegex = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?\\})\\s*```", RegexOption.IGNORE_CASE)
        fenceRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it.trim() }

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
