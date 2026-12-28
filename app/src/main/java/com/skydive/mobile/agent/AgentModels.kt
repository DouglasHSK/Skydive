package com.skydive.mobile.agent

import java.util.UUID

data class UiNodeInfo(
    val id: Int,
    val text: String,
    val contentDesc: String,
    val className: String,
    val resourceId: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean?,
    val leftNorm: Int,
    val topNorm: Int,
    val rightNorm: Int,
    val bottomNorm: Int,
    val centerXNorm: Int,
    val centerYNorm: Int,
    val leftPx: Int,
    val topPx: Int,
    val rightPx: Int,
    val bottomPx: Int
)

data class ScreenSnapshot(
    val packageName: String,
    val widthPx: Int,
    val heightPx: Int,
    val screenshotBase64: String?,
    val uiTreeSummary: String,
    val nodes: List<UiNodeInfo>,
    val timestampMs: Long = System.currentTimeMillis()
)

enum class AnnotationType {
    CIRCLE,
    BOX,
    POINTER,
    NOTE
}

data class OverlayAnnotation(
    val type: AnnotationType,
    val xNorm: Int,
    val yNorm: Int,
    val x2Norm: Int = xNorm,
    val y2Norm: Int = yNorm,
    val label: String = "",
    val colorHex: String = "#38BDF8",
    val stepBadge: Int? = null
)

enum class ActionType(val wireName: String) {
    TAP("tap"),
    DOUBLE_TAP("double_tap"),
    LONG_PRESS("long_press"),
    TYPE("type"),
    SWIPE("swipe"),
    SCROLL("scroll"),
    BACK("back"),
    HOME("home"),
    RECENTS("recents"),
    NOTIFICATIONS("notifications"),
    OPEN_APP("open_app"),
    WAIT("wait"),
    ANNOTATE("annotate"),
    ASK_USER("ask_user"),
    DONE("done");

    companion object {
        fun fromWire(value: String): ActionType {
            val normalized = value.trim().lowercase().replace('-', '_')
            return entries.firstOrNull { it.wireName == normalized } ?: when (normalized) {
                "click", "press" -> TAP
                "input", "enter_text", "set_text" -> TYPE
                "drag" -> SWIPE
                "launch_app", "launch" -> OPEN_APP
                "guide", "highlight", "point", "draw" -> ANNOTATE
                "finish", "complete", "answer" -> DONE
                "sleep", "pause" -> WAIT
                else -> DONE
            }
        }
    }
}

data class AgentAction(
    val type: ActionType,
    val elementId: Int? = null,
    val x: Int? = null,
    val y: Int? = null,
    val x2: Int? = null,
    val y2: Int? = null,
    val text: String? = null,
    val direction: String? = null,
    val appName: String? = null,
    val durationMs: Long? = null,
    val pressEnter: Boolean = false,
    val annotations: List<OverlayAnnotation> = emptyList(),
    val thought: String = "",
    val message: String = "",
    val requiresConfirmation: Boolean = false,
    val riskReason: String? = null
)

data class AgentTurnPlan(
    val status: String,
    val actions: List<AgentAction>,
    val annotations: List<OverlayAnnotation>,
    val thought: String,
    val message: String
)

enum class AgentPhase {
    IDLE,
    OBSERVING,
    THINKING,
    AWAITING_APPROVAL,
    ACTING,
    GUIDING,
    DONE,
    ERROR
}

data class PendingApproval(
    val action: AgentAction,
    val reason: String,
    val targetLabel: String,
    val xNorm: Int?,
    val yNorm: Int?
)

data class StepLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val stepNumber: Int,
    val timestampMs: Long = System.currentTimeMillis(),
    val actionSummary: String,
    val thought: String,
    val message: String,
    val success: Boolean = true,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val costUsd: Double = 0.0
)

data class AgentUiState(
    val phase: AgentPhase = AgentPhase.IDLE,
    val currentGoal: String = "",
    val statusLine: String = "Ready — 點一下圓球說話，長按語音打字",
    val attachedAppName: String = "",
    val stepCount: Int = 0,
    val maxSteps: Int = 20,
    val pendingApproval: PendingApproval? = null,
    val activeAnnotations: List<OverlayAnnotation> = emptyList(),
    val logs: List<StepLogEntry> = emptyList(),
    val lastError: String? = null
) {
    val isRunning: Boolean
        get() = phase == AgentPhase.OBSERVING ||
            phase == AgentPhase.THINKING ||
            phase == AgentPhase.AWAITING_APPROVAL ||
            phase == AgentPhase.ACTING
}
