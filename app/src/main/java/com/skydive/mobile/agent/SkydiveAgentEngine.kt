package com.skydive.mobile.agent

import com.skydive.mobile.data.OperatingMode
import com.skydive.mobile.data.PerceptionMode
import com.skydive.mobile.data.SettingsStore
import com.skydive.mobile.data.TokenUsage
import com.skydive.mobile.data.UsageTracker
import com.skydive.mobile.llm.LlmClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Abstraction over Android Accessibility / Screen Capture & Overlay Cursor feedback
 * so the agent engine stays cleanly testable and decoupled from Android framework services.
 */
interface DeviceController {
    fun isReady(): Boolean
    suspend fun captureScreen(includeScreenshot: Boolean): ScreenSnapshot?
    suspend fun showCursorMove(xNorm: Int, yNorm: Int, durationMs: Long, isTap: Boolean)
    suspend fun executeAction(action: AgentAction, snapshot: ScreenSnapshot): Pair<Boolean, String>
}

sealed class AgentEvent {
    data class Speak(val text: String) : AgentEvent()
    data class ShowAnnotations(val annotations: List<OverlayAnnotation>) : AgentEvent()
    data object ClearAnnotations : AgentEvent()
}

class SkydiveAgentEngine(
    private val settingsStore: SettingsStore,
    private val usageTracker: UsageTracker,
    private val llmClient: LlmClient = LlmClient()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AgentEvent> = _events.asSharedFlow()

    @Volatile
    private var deviceController: DeviceController? = null

    private var activeJob: Job? = null
    private var approvalDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var pendingSteering: String? = null

    fun attachController(controller: DeviceController?) {
        deviceController = controller
    }

    fun hasController(): Boolean = deviceController?.isReady() == true

    fun startGoal(goal: String) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return

        val settings = settingsStore.settings.value
        if (settings.apiKey.isBlank() && settings.provider.name != "CUSTOM") {
            _uiState.update {
                it.copy(
                    phase = AgentPhase.ERROR,
                    statusLine = "Please set your ${settings.provider.displayName} API key first",
                    lastError = "Missing API Key"
                )
            }
            return
        }

        val controller = deviceController
        if (controller == null || !controller.isReady()) {
            _uiState.update {
                it.copy(
                    phase = AgentPhase.ERROR,
                    statusLine = "Enable Skydive Accessibility Service first",
                    lastError = "Accessibility service not connected"
                )
            }
            return
        }

        // If already running, steer the active session instead of tearing it down
        if (_uiState.value.isRunning) {
            steer(cleanGoal)
            return
        }

        stopInternal(resetToIdle = false)
        usageTracker.startNewSession()
        _events.tryEmit(AgentEvent.ClearAnnotations)

        _uiState.value = AgentUiState(
            phase = AgentPhase.OBSERVING,
            currentGoal = cleanGoal,
            statusLine = "Looking at screen…",
            stepCount = 0,
            maxSteps = settings.maxSteps,
            logs = emptyList()
        )

        activeJob = scope.launch {
            runLoop(cleanGoal, controller)
        }
    }

    /**
     * Skydive-style live steering: redirect the agent mid-task via voice or text.
     */
    fun steer(newInstruction: String) {
        val text = newInstruction.trim()
        if (text.isEmpty()) return
        if (isStopCommand(text)) {
            stop()
            return
        }
        pendingSteering = text
        _uiState.update {
            it.copy(statusLine = "Steering: $text")
        }
    }

    fun approvePendingAction() {
        approvalDeferred?.complete(true)
    }

    fun rejectPendingAction() {
        approvalDeferred?.complete(false)
    }

    fun clearAnnotations() {
        _uiState.update { it.copy(activeAnnotations = emptyList()) }
        _events.tryEmit(AgentEvent.ClearAnnotations)
    }

    fun stop() {
        stopInternal(resetToIdle = true)
    }

    private fun stopInternal(resetToIdle: Boolean) {
        approvalDeferred?.complete(false)
        approvalDeferred = null
        pendingSteering = null
        activeJob?.cancel()
        activeJob = null
        if (resetToIdle) {
            _uiState.update {
                it.copy(
                    phase = AgentPhase.IDLE,
                    statusLine = "Stopped — you have control",
                    pendingApproval = null
                )
            }
        }
    }

    private suspend fun runLoop(initialGoal: String, controller: DeviceController) {
        val history = mutableListOf<String>()
        var currentGoal = initialGoal
        var step = 0

        try {
            while (scope.isActive) {
                val settings = settingsStore.settings.value
                if (step >= settings.maxSteps) {
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.DONE,
                            statusLine = "Reached step limit (${settings.maxSteps})",
                            pendingApproval = null
                        )
                    }
                    return
                }
                step++

                // Consume any mid-task steering instruction
                val steering = pendingSteering?.also {
                    pendingSteering = null
                    currentGoal = "$currentGoal (Updated: $it)"
                }

                // 1. OBSERVE
                _uiState.update {
                    it.copy(
                        phase = AgentPhase.OBSERVING,
                        stepCount = step,
                        maxSteps = settings.maxSteps,
                        statusLine = "Step $step · Watching screen…"
                    )
                }

                val includeScreenshot = settings.perceptionMode == PerceptionMode.VISION_AND_TREE
                val snapshot = controller.captureScreen(includeScreenshot)
                if (snapshot == null) {
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.ERROR,
                            statusLine = "Couldn't read screen — check Accessibility",
                            lastError = "Screen snapshot returned null"
                        )
                    }
                    return
                }

                // 2. THINK
                _uiState.update {
                    it.copy(
                        phase = AgentPhase.THINKING,
                        statusLine = "Step $step · ${settings.provider.displayName} thinking…"
                    )
                }

                val llmResp = llmClient.requestNextAction(
                    settings = settings,
                    goal = currentGoal,
                    historyLines = history,
                    snapshot = snapshot,
                    steeringNote = steering
                )
                val action = llmResp.action
                val stepUsage = llmResp.usage
                val stepCostUsd = usageTracker.recordCall(settings, stepUsage)

                // Handle GUIDE mode or explicit annotations
                if (action.type == ActionType.ANNOTATE || settings.operatingMode == OperatingMode.GUIDE) {
                    val annotations = if (action.annotations.isNotEmpty()) {
                        action.annotations
                    } else {
                        // Synthesize a pointer annotation if model returned tap coordinates in Guide mode
                        val target = resolveCoordinates(action, snapshot)
                        if (target != null) {
                            listOf(
                                OverlayAnnotation(
                                    type = AnnotationType.CIRCLE,
                                    xNorm = target.first,
                                    yNorm = target.second,
                                    label = action.message.ifBlank { "Tap here" }
                                )
                            )
                        } else {
                            emptyList()
                        }
                    }

                    if (annotations.isNotEmpty()) {
                        _events.tryEmit(AgentEvent.ShowAnnotations(annotations))
                    }
                    val caption = action.message.ifBlank { "Highlighted on screen" }
                    if (settings.speakReplies && caption.isNotBlank()) {
                        _events.tryEmit(AgentEvent.Speak(caption))
                    }
                    appendLog(step, "Guide", action.thought, caption, true, stepUsage, stepCostUsd)
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.GUIDING,
                            statusLine = caption,
                            activeAnnotations = annotations,
                            pendingApproval = null
                        )
                    }
                    return
                }

                // Handle DONE / ASK_USER
                if (action.type == ActionType.DONE || action.type == ActionType.ASK_USER) {
                    val msg = action.message.ifBlank {
                        if (action.type == ActionType.DONE) "Task complete" else "Waiting for your input"
                    }
                    appendLog(step, action.type.wireName, action.thought, msg, true, stepUsage, stepCostUsd)
                    if (settings.speakReplies) {
                        _events.tryEmit(AgentEvent.Speak(msg))
                    }
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.DONE,
                            statusLine = msg,
                            pendingApproval = null
                        )
                    }
                    return
                }

                // 3. SAFEGUARD REVIEW
                val risk = SafetyGuard.evaluate(action, snapshot, settings.safetyPolicy)
                val resolvedCoords = resolveCoordinates(action, snapshot)
                if (risk.needsConfirmation) {
                    val deferred = CompletableDeferred<Boolean>()
                    approvalDeferred = deferred

                    // Highlight the pending action target on overlay so user sees exactly what will be touched
                    if (resolvedCoords != null) {
                        _events.tryEmit(
                            AgentEvent.ShowAnnotations(
                                listOf(
                                    OverlayAnnotation(
                                        type = AnnotationType.CIRCLE,
                                        xNorm = resolvedCoords.first,
                                        yNorm = resolvedCoords.second,
                                        label = risk.targetLabel,
                                        colorHex = "#F59E0B"
                                    )
                                )
                            )
                        )
                    }

                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.AWAITING_APPROVAL,
                            statusLine = "Review: ${risk.targetLabel}",
                            pendingApproval = PendingApproval(
                                action = action,
                                reason = risk.reason,
                                targetLabel = risk.targetLabel,
                                xNorm = resolvedCoords?.first,
                                yNorm = resolvedCoords?.second
                            )
                        )
                    }

                    val approved = deferred.await()
                    approvalDeferred = null
                    _events.tryEmit(AgentEvent.ClearAnnotations)
                    _uiState.update { it.copy(pendingApproval = null) }

                    if (!approved) {
                        appendLog(step, "Rejected: ${risk.targetLabel}", action.thought, "Cancelled by user", false, stepUsage, stepCostUsd)
                        _uiState.update {
                            it.copy(
                                phase = AgentPhase.IDLE,
                                statusLine = "Action declined — stopped"
                            )
                        }
                        return
                    }
                }

                // 4. ACT (with Skydive animated cursor + configured ActionSpeed)
                val statusMsg = action.message.ifBlank { "${action.type.wireName}…" }
                _uiState.update {
                    it.copy(
                        phase = AgentPhase.ACTING,
                        statusLine = "Step $step · $statusMsg"
                    )
                }

                if (resolvedCoords != null) {
                    controller.showCursorMove(
                        xNorm = resolvedCoords.first,
                        yNorm = resolvedCoords.second,
                        durationMs = settings.actionSpeed.cursorDurationMs,
                        isTap = action.type in setOf(ActionType.TAP, ActionType.DOUBLE_TAP, ActionType.LONG_PRESS, ActionType.TYPE)
                    )
                }

                val (ok, execDetail) = controller.executeAction(action, snapshot)
                val summary = "${action.type.wireName}: $execDetail"
                history.add("Step $step -> $summary (ok=$ok)")
                appendLog(step, summary, action.thought, statusMsg, ok, stepUsage, stepCostUsd)

                if (settings.speakReplies && action.message.isNotBlank()) {
                    _events.tryEmit(AgentEvent.Speak(action.message))
                }

                // Pace according to user's Action Speed setting
                delay(settings.actionSpeed.stepDelayMs)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = e.message ?: e.javaClass.simpleName
            appendLog(step.coerceAtLeast(1), "Error", "", errMsg, false)
            _uiState.update {
                it.copy(
                    phase = AgentPhase.ERROR,
                    statusLine = "Error: ${errMsg.take(90)}",
                    lastError = errMsg,
                    pendingApproval = null
                )
            }
        }
    }

    private fun appendLog(
        step: Int,
        actionSummary: String,
        thought: String,
        message: String,
        success: Boolean,
        usage: TokenUsage = TokenUsage(),
        costUsd: Double = 0.0
    ) {
        val entry = StepLogEntry(
            stepNumber = step,
            actionSummary = actionSummary,
            thought = thought,
            message = message,
            success = success,
            inputTokens = usage.inputTokens,
            outputTokens = usage.outputTokens,
            costUsd = costUsd
        )
        _uiState.update { state ->
            state.copy(logs = (state.logs + entry).takeLast(60))
        }
    }

    private fun resolveCoordinates(action: AgentAction, snapshot: ScreenSnapshot): Pair<Int, Int>? {
        action.elementId?.let { id ->
            snapshot.nodes.firstOrNull { it.id == id }?.let { node ->
                return node.centerXNorm to node.centerYNorm
            }
        }
        val x = action.x
        val y = action.y
        if (x != null && y != null) return x to y
        return null
    }

    private fun isStopCommand(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower in setOf("stop", "cancel", "abort", "停", "停止", "停低", "取消", "暫停")
    }
}
