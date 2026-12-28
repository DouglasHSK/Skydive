package com.skydive.mobile.agent

import com.skydive.mobile.data.ModelPricingCatalog
import com.skydive.mobile.data.OperatingMode
import com.skydive.mobile.data.PerceptionMode
import com.skydive.mobile.data.RedactingLogger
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
 * Abstraction over Android Accessibility / Screen Capture, Text Insertion & Overlay Cursor feedback.
 */
interface DeviceController {
    fun isReady(): Boolean
    fun getForegroundAppPackage(): String
    suspend fun captureScreen(includeScreenshot: Boolean): ScreenSnapshot?
    suspend fun showCursorMove(xNorm: Int, yNorm: Int, durationMs: Long, isTap: Boolean)
    suspend fun executeAction(action: AgentAction, snapshot: ScreenSnapshot): Pair<Boolean, String>
    suspend fun insertTextAtCursor(text: String, pressEnter: Boolean): Pair<Boolean, String>
}

sealed class AgentEvent {
    data class Speak(val text: String) : AgentEvent()
    data class Toast(val text: String) : AgentEvent()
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
    private var autoClearAnnotationsJob: Job? = null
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

        if (isStopCommand(cleanGoal)) {
            stop()
            return
        }

        val settings = settingsStore.settings.value
        if (settings.apiKey.isBlank() && settings.provider.requiresApiKey) {
            val msg = "請先設定 ${settings.provider.displayName} API Key"
            _uiState.update {
                it.copy(
                    phase = AgentPhase.ERROR,
                    statusLine = msg,
                    lastError = "Missing API Key"
                )
            }
            _events.tryEmit(AgentEvent.Toast("⚠ $msg"))
            return
        }

        val controller = deviceController
        if (controller == null || !controller.isReady()) {
            val msg = "請先開啟 Skydive 無障礙服務"
            _uiState.update {
                it.copy(
                    phase = AgentPhase.ERROR,
                    statusLine = msg,
                    lastError = "Accessibility service not connected"
                )
            }
            _events.tryEmit(AgentEvent.Toast("⚠ $msg"))
            return
        }

        // If already running, seamlessly steer the active session (UR FR-03)
        if (_uiState.value.isRunning) {
            steer(cleanGoal)
            return
        }

        stopInternal(resetToIdle = false)
        autoClearAnnotationsJob?.cancel()
        autoClearAnnotationsJob = null
        usageTracker.startNewSession()
        _events.tryEmit(AgentEvent.ClearAnnotations)
        RedactingLogger.log("Agent", "Start (${settings.operatingMode.name}): $cleanGoal")

        _uiState.value = AgentUiState(
            phase = AgentPhase.OBSERVING,
            currentGoal = cleanGoal,
            statusLine = "正在查看畫面…",
            stepCount = 0,
            maxSteps = settings.maxSteps,
            logs = emptyList()
        )
        _events.tryEmit(AgentEvent.Toast("⚡ $cleanGoal"))

        activeJob = scope.launch {
            runLoop(cleanGoal, controller)
        }
    }

    /**
     * Skydive-style live steering: redirect the agent mid-task via voice or text (FR-03).
     */
    fun steer(newInstruction: String) {
        val text = newInstruction.trim()
        if (text.isEmpty()) return
        if (isStopCommand(text)) {
            stop()
            return
        }
        pendingSteering = text
        RedactingLogger.log("Agent", "Steer: $text")
        _uiState.update {
            it.copy(statusLine = "↪ 改向：$text")
        }
        _events.tryEmit(AgentEvent.Toast("↪ 插話改向：$text"))
    }

    fun approvePendingAction() {
        approvalDeferred?.complete(true)
    }

    fun rejectPendingAction() {
        approvalDeferred?.complete(false)
    }

    fun clearAnnotations() {
        autoClearAnnotationsJob?.cancel()
        autoClearAnnotationsJob = null
        _uiState.update { it.copy(activeAnnotations = emptyList()) }
        _events.tryEmit(AgentEvent.ClearAnnotations)
    }

    /**
     * Automatically clears all on-screen annotations and cursor 1 second after a task
     * completes or is stopped so nothing lingers over the user's apps.
     */
    internal fun scheduleAutoClearAnnotations(delayMs: Long = AUTO_CLEAR_ANNOTATIONS_DELAY_MS) {
        autoClearAnnotationsJob?.cancel()
        autoClearAnnotationsJob = scope.launch {
            delay(delayMs)
            _uiState.update { it.copy(activeAnnotations = emptyList()) }
            _events.tryEmit(AgentEvent.ClearAnnotations)
        }
    }

    fun stop() {
        val wasRunning = _uiState.value.isRunning
        stopInternal(resetToIdle = true)
        scheduleAutoClearAnnotations()
        if (wasRunning) {
            RedactingLogger.log("Agent", "Stopped by user")
            _events.tryEmit(AgentEvent.Toast("⏹ 已停止，控制權交還給你"))
        }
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
                    statusLine = "已停止 — 控制權已交還",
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
                // maxSteps == 0 means unlimited (UR FR-02)
                if (settings.maxSteps > 0 && step >= settings.maxSteps) {
                    val msg = "已達最大步數上限 (${settings.maxSteps})"
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.DONE,
                            statusLine = msg,
                            pendingApproval = null
                        )
                    }
                    _events.tryEmit(AgentEvent.Toast(msg))
                    return
                }
                step++

                // Consume any mid-task steering instruction
                val steering = pendingSteering?.also {
                    pendingSteering = null
                    currentGoal = "$currentGoal (最新插話指令: $it)"
                }

                // 1. OBSERVE
                _uiState.update {
                    it.copy(
                        phase = AgentPhase.OBSERVING,
                        stepCount = step,
                        maxSteps = settings.maxSteps,
                        statusLine = "Step $step · 查看畫面…"
                    )
                }

                val includeScreenshot = settings.perceptionMode == PerceptionMode.VISION_AND_TREE
                val snapshot = controller.captureScreen(includeScreenshot)
                if (snapshot == null) {
                    val msg = "無法擷取畫面 — 請檢查無障礙服務"
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.ERROR,
                            statusLine = msg,
                            lastError = "Screen snapshot returned null"
                        )
                    }
                    _events.tryEmit(AgentEvent.Toast("⚠ $msg"))
                    return
                }

                val shortApp = snapshot.packageName.substringAfterLast('.')
                _uiState.update { it.copy(attachedAppName = shortApp) }

                // 2. THINK
                _uiState.update {
                    it.copy(
                        phase = AgentPhase.THINKING,
                        statusLine = "Step $step · ${settings.provider.displayName} 思考中…"
                    )
                }

                val llmResp = llmClient.requestNextTurn(
                    settings = settings,
                    goal = currentGoal,
                    historyLines = history,
                    snapshot = snapshot,
                    steeringNote = steering
                )
                val plan = llmResp.plan
                val stepUsage = llmResp.usage
                val stepCostUsd = usageTracker.recordCall(settings, stepUsage)

                RedactingLogger.log(
                    "Step$step",
                    "status=${plan.status} actions=${plan.actions.size} tok=${stepUsage.totalTokens} ${ModelPricingCatalog.formatUsd(stepCostUsd)}"
                )

                // Handle ASK Mode (FR-03: answer screen question directly without touching screen)
                if (settings.operatingMode == OperatingMode.ASK) {
                    val answer = plan.message.ifBlank { "已完成畫面分析" }
                    if (plan.annotations.isNotEmpty()) {
                        _events.tryEmit(AgentEvent.ShowAnnotations(plan.annotations))
                    }
                    appendLog(step, "Ask", plan.thought, answer, true, stepUsage, stepCostUsd)
                    _events.tryEmit(AgentEvent.Toast("💬 $answer"))
                    if (settings.speakReplies) {
                        _events.tryEmit(AgentEvent.Speak(answer))
                    }
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.DONE,
                            statusLine = answer,
                            activeAnnotations = plan.annotations,
                            pendingApproval = null
                        )
                    }
                    return
                }

                // Handle GUIDE Mode (FR-03: glass annotations only, never touch screen)
                if (settings.operatingMode == OperatingMode.GUIDE || plan.status == "guide") {
                    val annotations = if (plan.annotations.isNotEmpty()) {
                        plan.annotations
                    } else {
                        val firstAct = plan.actions.firstOrNull()
                        val target = firstAct?.let { resolveCoordinates(it, snapshot) }
                        if (target != null) {
                            listOf(
                                OverlayAnnotation(
                                    type = AnnotationType.CIRCLE,
                                    xNorm = target.first,
                                    yNorm = target.second,
                                    label = plan.message.ifBlank { "點這裡" },
                                    stepBadge = 1
                                )
                            )
                        } else {
                            emptyList()
                        }
                    }

                    if (annotations.isNotEmpty()) {
                        _events.tryEmit(AgentEvent.ShowAnnotations(annotations))
                    }
                    val caption = plan.message.ifBlank { "已在畫面上標示位置" }
                    appendLog(step, "Guide", plan.thought, caption, true, stepUsage, stepCostUsd)
                    _events.tryEmit(AgentEvent.Toast("✨ $caption"))
                    if (settings.speakReplies && caption.isNotBlank()) {
                        _events.tryEmit(AgentEvent.Speak(caption))
                    }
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

                // Filter executable actions
                val executableActions = plan.actions.filter {
                    it.type !in setOf(ActionType.DONE, ActionType.ASK_USER, ActionType.ANNOTATE)
                }

                if (executableActions.isEmpty() || plan.status == "need_user") {
                    val msg = plan.message.ifBlank {
                        if (plan.status == "need_user") "等待你的進一步指示" else "任務已完成"
                    }
                    if (plan.annotations.isNotEmpty()) {
                        _events.tryEmit(AgentEvent.ShowAnnotations(plan.annotations))
                    }
                    appendLog(step, plan.status.ifBlank { "done" }, plan.thought, msg, true, stepUsage, stepCostUsd)
                    _events.tryEmit(AgentEvent.Toast("✓ $msg"))
                    if (settings.speakReplies) {
                        _events.tryEmit(AgentEvent.Speak(msg))
                    }
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.DONE,
                            statusLine = msg,
                            activeAnnotations = plan.annotations,
                            pendingApproval = null
                        )
                    }
                    return
                }

                // 3. EXECUTE ACTION BATCH (with SafetyGuard & Skydive animated cursor per action)
                var launchedNewAppThisTurn = false
                val batchSummaries = mutableListOf<String>()

                for ((idx, action) in executableActions.withIndex()) {
                    // Check if user steered mid-batch
                    if (pendingSteering != null) break

                    val risk = SafetyGuard.evaluate(action, snapshot, settings.safetyPolicy)
                    val resolvedCoords = resolveCoordinates(action, snapshot)
                    if (risk.needsConfirmation) {
                        val deferred = CompletableDeferred<Boolean>()
                        approvalDeferred = deferred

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
                                statusLine = "確認操作：${risk.targetLabel}",
                                pendingApproval = PendingApproval(
                                    action = action,
                                    reason = risk.reason,
                                    targetLabel = risk.targetLabel,
                                    xNorm = resolvedCoords?.first,
                                    yNorm = resolvedCoords?.second
                                )
                            )
                        }
                        _events.tryEmit(AgentEvent.Toast("⚠ 請確認：${risk.targetLabel}"))

                        val approved = deferred.await()
                        approvalDeferred = null
                        _events.tryEmit(AgentEvent.ClearAnnotations)
                        _uiState.update { it.copy(pendingApproval = null) }

                        if (!approved) {
                            appendLog(
                                step,
                                "Rejected: ${risk.targetLabel}",
                                plan.thought,
                                "已由用戶取消",
                                false,
                                if (idx == 0) stepUsage else TokenUsage(),
                                if (idx == 0) stepCostUsd else 0.0
                            )
                            _uiState.update {
                                it.copy(
                                    phase = AgentPhase.IDLE,
                                    statusLine = "已取消動作並停止"
                                )
                            }
                            _events.tryEmit(AgentEvent.Toast("⏹ 已取消該操作"))
                            return
                        }
                    }

                    val statusMsg = action.message.ifBlank { plan.message.ifBlank { "${action.type.wireName}…" } }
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
                            isTap = action.type in setOf(
                                ActionType.TAP,
                                ActionType.DOUBLE_TAP,
                                ActionType.LONG_PRESS,
                                ActionType.TYPE
                            )
                        )
                    }

                    val (ok, execDetail) = controller.executeAction(action, snapshot)
                    if (action.type == ActionType.OPEN_APP && ok) {
                        launchedNewAppThisTurn = true
                    }

                    // Strict normalized 0..1000 coordinate logging (UR Invariant #4)
                    val normCoordTag = resolvedCoords?.let { " @(${it.first},${it.second})" } ?: ""
                    val entryText = "${action.type.wireName}$normCoordTag: $execDetail"
                    batchSummaries.add(entryText)
                    history.add("Step $step -> $entryText (ok=$ok)")

                    if (idx < executableActions.lastIndex) {
                        delay(220L)
                    }
                }

                val combinedSummary = batchSummaries.joinToString(" → ")
                val caption = plan.message.ifBlank { combinedSummary }
                appendLog(step, combinedSummary, plan.thought, caption, true, stepUsage, stepCostUsd)

                // Continuation Guard (UR FR-03): if we just launched an app, wait for it to open and continue
                // even if the LLM mistakenly marked status == "done" on the launch turn!
                if (launchedNewAppThisTurn) {
                    _events.tryEmit(AgentEvent.Toast("🚀 等待目標 App 開啟…"))
                    delay(950L)
                    continue
                }

                // If LLM signaled done AFTER executing this final action batch, finish cleanly
                if (plan.status == "done" && pendingSteering == null) {
                    val doneMsg = plan.message.ifBlank { "任務已完成" }
                    _events.tryEmit(AgentEvent.Toast("✓ $doneMsg"))
                    if (settings.speakReplies) {
                        _events.tryEmit(AgentEvent.Speak(doneMsg))
                    }
                    _uiState.update {
                        it.copy(
                            phase = AgentPhase.DONE,
                            statusLine = doneMsg,
                            pendingApproval = null
                        )
                    }
                    return
                }

                delay(settings.actionSpeed.stepDelayMs)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = RedactingLogger.redact(e.message ?: e.javaClass.simpleName)
            RedactingLogger.log("Error", errMsg)
            appendLog(step.coerceAtLeast(1), "Error", "", errMsg, false)
            _events.tryEmit(AgentEvent.Toast("⚠ ${errMsg.take(65)}"))
            _uiState.update {
                it.copy(
                    phase = AgentPhase.ERROR,
                    statusLine = "Error: ${errMsg.take(90)}",
                    lastError = errMsg,
                    pendingApproval = null
                )
            }
        } finally {
            // Auto-clear all on-screen annotations & cursor 1s after task finishes or stops
            if (!_uiState.value.isRunning) {
                scheduleAutoClearAnnotations()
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

    companion object {
        const val AUTO_CLEAR_ANNOTATIONS_DELAY_MS = 1000L

        private val stopKeywords = setOf(
            "stop", "cancel", "abort", "halt",
            "停", "停止", "停低", "停手", "唔好郁", "咪郁", "收手", "取消", "暫停"
        )

        fun isStopCommand(text: String): Boolean {
            val lower = text.trim().lowercase().trimEnd('!', '！', '。', '.')
            return lower in stopKeywords
        }
    }
}
