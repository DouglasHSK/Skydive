package com.skydive.mobile.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.skydive.mobile.MainActivity
import com.skydive.mobile.SkydiveApp
import com.skydive.mobile.agent.AgentEvent
import com.skydive.mobile.agent.AgentPhase
import com.skydive.mobile.agent.AgentUiState
import com.skydive.mobile.data.ModelPricingCatalog
import com.skydive.mobile.data.OperatingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

class SkydiveOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var annotationView: AnnotationOverlayView
    private lateinit var panelRoot: LinearLayout
    private lateinit var panelParams: WindowManager.LayoutParams

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var usageMeterText: TextView
    private lateinit var modeBadge: TextView
    private lateinit var micButton: TextView
    private lateinit var ttsButton: TextView
    private lateinit var stopButton: TextView
    private lateinit var clearButton: TextView
    private lateinit var expandButton: TextView

    private lateinit var inputSection: LinearLayout
    private lateinit var commandInput: EditText
    private lateinit var sendButton: TextView

    private lateinit var approvalSection: LinearLayout
    private lateinit var approvalTitle: TextView
    private lateinit var approvalReason: TextView
    private lateinit var approveBtn: TextView
    private lateinit var rejectBtn: TextView

    private lateinit var voiceController: VoiceController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var isExpanded = false
    private var isVoiceListening = false
    private var micRemainingSeconds: Int? = null

    private val dp get() = resources.displayMetrics.density

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        _isRunning.value = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        voiceController = VoiceController(
            context = this,
            getLanguageTag = { SkydiveApp.instance.settingsStore.settings.value.voiceLanguage },
            getIdleTimeoutSeconds = { SkydiveApp.instance.settingsStore.settings.value.micIdleTimeoutSeconds },
            onPartialTranscript = { partial ->
                statusText.text = "🎤 $partial"
                if (isExpanded) {
                    commandInput.setText(partial)
                    commandInput.setSelection(partial.length)
                }
            },
            onFinalTranscript = { transcript ->
                commandInput.setText("")
                SkydiveApp.instance.agentEngine.startGoal(transcript)
                if (isExpanded) setExpanded(false)
            },
            onSessionStateChanged = { active, remaining ->
                isVoiceListening = active
                micRemainingSeconds = remaining
                refreshMicVisual()
            },
            onAutoClosed = {
                val state = SkydiveApp.instance.agentEngine.uiState.value
                if (!state.isRunning) {
                    statusText.text = "🎤 無輸入已自動關閉"
                }
            },
            onError = { err ->
                statusText.text = err
            }
        )

        setupAnnotationCanvas()
        setupFloatingPanel()
        observeEngine()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                voiceController.stopListening()
                voiceController.stopSpeaking()
                SkydiveApp.instance.agentEngine.stop()
                SkydiveApp.instance.agentEngine.clearAnnotations()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_AGENT -> {
                SkydiveApp.instance.agentEngine.stop()
            }
            ACTION_START_VOICE -> {
                voiceController.startSession()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        CursorAnimatorBridge.attach(null)
        voiceController.release()
        serviceScope.cancel()
        runCatching { windowManager.removeView(panelRoot) }
        runCatching { windowManager.removeView(annotationView) }
        super.onDestroy()
    }

    private fun setupAnnotationCanvas() {
        annotationView = AnnotationOverlayView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(annotationView, params)
        CursorAnimatorBridge.attach { xNorm, yNorm, durationMs, isTap ->
            annotationView.animateCursorTo(xNorm, yNorm, durationMs, isTap)
        }
    }

    private fun setupFloatingPanel() {
        panelRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable("#EA0B1224", "#4D38BDF8", 22f)
            setPadding(dpInt(12), dpInt(8), dpInt(12), dpInt(8))
            elevation = 14f * dp
        }

        // Top compact Skydive pill bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        statusDot = View(this).apply {
            background = circleDrawable("#38BDF8")
        }
        topBar.addView(statusDot, LinearLayout.LayoutParams(dpInt(10), dpInt(10)).apply {
            marginEnd = dpInt(8)
        })

        statusText = TextView(this).apply {
            text = "Skydive ready"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topBar.addView(statusText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpInt(6)
        })

        modeBadge = createChip("ACT", "#1E3A5F", "#7DD3FC") {
            val store = SkydiveApp.instance.settingsStore
            val next = if (store.settings.value.operatingMode == OperatingMode.ACT) {
                OperatingMode.GUIDE
            } else {
                OperatingMode.ACT
            }
            store.update { it.copy(operatingMode = next) }
        }
        topBar.addView(modeBadge, chipLp())

        micButton = createChip("🎤", "#1E293B", "#F8FAFC") {
            if (isVoiceListening) {
                voiceController.stopListening()
            } else {
                voiceController.startSession()
            }
        }
        topBar.addView(micButton, chipLp())

        ttsButton = createChip("🔇", "#1E293B", "#94A3B8") {
            val store = SkydiveApp.instance.settingsStore
            val nextSpeak = !store.settings.value.speakReplies
            store.update { it.copy(speakReplies = nextSpeak) }
            if (!nextSpeak) {
                voiceController.stopSpeaking()
            }
        }
        topBar.addView(ttsButton, chipLp())

        clearButton = createChip("Clear", "#1E293B", "#FDE68A") {
            SkydiveApp.instance.agentEngine.clearAnnotations()
        }.apply { visibility = View.GONE }
        topBar.addView(clearButton, chipLp())

        stopButton = createChip("STOP", "#991B1B", "#FFFFFF") {
            voiceController.stopListening()
            SkydiveApp.instance.agentEngine.stop()
        }.apply { visibility = View.GONE }
        topBar.addView(stopButton, chipLp())

        expandButton = createChip("⌨", "#1E293B", "#E2E8F0") {
            setExpanded(!isExpanded)
        }
        topBar.addView(expandButton, chipLp(endMargin = 0))

        panelRoot.addView(topBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        usageMeterText = TextView(this).apply {
            setTextColor(Color.parseColor("#7DD3FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dpInt(18), dpInt(3), dpInt(4), 0)
            visibility = View.GONE
        }
        panelRoot.addView(usageMeterText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // Expandable text command row (Voice + Text in one session)
        inputSection = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(0, dpInt(8), 0, dpInt(2))
        }

        commandInput = EditText(this).apply {
            hint = "告訴 Skydive 你想做什麼…"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = roundedDrawable("#172036", "#334155", 14f)
            setPadding(dpInt(12), dpInt(8), dpInt(12), dpInt(8))
            maxLines = 2
            imeOptions = EditorInfo.IME_ACTION_SEND
            isSingleLine = true
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitTypedCommand()
                    true
                } else {
                    false
                }
            }
        }
        inputSection.addView(commandInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpInt(8)
        })

        sendButton = createChip("Go", "#0284C7", "#FFFFFF") {
            submitTypedCommand()
        }
        inputSection.addView(sendButton, chipLp(endMargin = 0))

        panelRoot.addView(inputSection, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // High-risk review & approval banner
        approvalSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = roundedDrawable("#2D1E0B", "#F59E0B", 14f)
            setPadding(dpInt(10), dpInt(8), dpInt(10), dpInt(8))
        }

        approvalTitle = TextView(this).apply {
            setTextColor(Color.parseColor("#FDE68A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        approvalReason = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        }
        approvalSection.addView(approvalTitle)
        approvalSection.addView(approvalReason)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dpInt(6), 0, 0)
        }
        rejectBtn = createChip("Cancel", "#334155", "#F8FAFC") {
            SkydiveApp.instance.agentEngine.rejectPendingAction()
        }
        approveBtn = createChip("Approve", "#059669", "#FFFFFF") {
            SkydiveApp.instance.agentEngine.approvePendingAction()
        }
        btnRow.addView(rejectBtn, chipLp())
        btnRow.addView(approveBtn, chipLp(endMargin = 0))
        approvalSection.addView(btnRow)

        panelRoot.addView(approvalSection, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dpInt(8)
        })

        // Allow dragging the floating bar smoothly by touching statusText
        attachDragHandler(statusText)

        val panelWidth = (resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(dpInt(420))
        panelParams = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dpInt(42)
        }

        windowManager.addView(panelRoot, panelParams)
    }

    private fun attachDragHandler(handle: View) {
        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = panelParams.x
                    initialY = panelParams.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > dpInt(4) || abs(dy) > dpInt(4)) moved = true
                    panelParams.x = initialX + dx
                    panelParams.y = (initialY + dy).coerceAtLeast(dpInt(24))
                    windowManager.updateViewLayout(panelRoot, panelParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        setExpanded(!isExpanded)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        inputSection.visibility = if (expanded) View.VISIBLE else View.GONE
        expandButton.text = if (expanded) "✕" else "⌨"

        panelParams.flags = if (expanded) {
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        windowManager.updateViewLayout(panelRoot, panelParams)

        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (expanded) {
            commandInput.requestFocus()
            commandInput.postDelayed({
                imm.showSoftInput(commandInput, InputMethodManager.SHOW_IMPLICIT)
            }, 120L)
        } else {
            imm.hideSoftInputFromWindow(commandInput.windowToken, 0)
        }
    }

    private fun submitTypedCommand() {
        val text = commandInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        commandInput.setText("")
        setExpanded(false)
        SkydiveApp.instance.agentEngine.startGoal(text)
    }

    private fun observeEngine() {
        serviceScope.launch {
            SkydiveApp.instance.agentEngine.uiState.collect { state ->
                renderAgentState(state)
            }
        }

        serviceScope.launch {
            SkydiveApp.instance.settingsStore.settings.collect { settings ->
                if (settings.operatingMode == OperatingMode.GUIDE) {
                    modeBadge.text = "GUIDE"
                    modeBadge.background = roundedDrawable("#3B2563", "#C084FC", 12f)
                    modeBadge.setTextColor(Color.parseColor("#E9D5FF"))
                } else {
                    modeBadge.text = "ACT"
                    modeBadge.background = roundedDrawable("#12304A", "#38BDF8", 12f)
                    modeBadge.setTextColor(Color.parseColor("#7DD3FC"))
                }

                if (settings.speakReplies) {
                    ttsButton.text = "🔊"
                    ttsButton.background = roundedDrawable("#0E3A4A", "#38BDF8", 12f)
                    ttsButton.setTextColor(Color.parseColor("#7DD3FC"))
                } else {
                    ttsButton.text = "🔇"
                    ttsButton.background = roundedDrawable("#1E293B", "#334155", 12f)
                    ttsButton.setTextColor(Color.parseColor("#94A3B8"))
                }
            }
        }

        serviceScope.launch {
            SkydiveApp.instance.usageTracker.summary.collect { u ->
                if (u.sessionCalls == 0 && u.todayCalls == 0) {
                    usageMeterText.visibility = View.GONE
                } else {
                    usageMeterText.visibility = View.VISIBLE
                    val sessionStr = "今次 ${ModelPricingCatalog.formatTokens(u.sessionTotalTokens)} tok · ${ModelPricingCatalog.formatUsd(u.sessionCostUsd)}"
                    val todayStr = "今日 ${ModelPricingCatalog.formatTokens(u.todayTotalTokens)} · ${ModelPricingCatalog.formatHkd(u.todayCostUsd)}"
                    usageMeterText.text = "$sessionStr  |  $todayStr"
                }
            }
        }

        serviceScope.launch {
            SkydiveApp.instance.agentEngine.events.collect { event ->
                when (event) {
                    is AgentEvent.ShowAnnotations -> annotationView.setAnnotations(event.annotations)
                    AgentEvent.ClearAnnotations -> annotationView.clearAnnotations()
                    is AgentEvent.Speak -> {
                        val lang = SkydiveApp.instance.settingsStore.settings.value.voiceLanguage
                        voiceController.speak(event.text, lang)
                    }
                }
            }
        }
    }

    private fun renderAgentState(state: AgentUiState) {
        voiceController.setAgentRunning(state.isRunning)
        statusText.text = state.statusLine

        val dotColor = when (state.phase) {
            AgentPhase.IDLE -> "#64748B"
            AgentPhase.OBSERVING, AgentPhase.THINKING -> "#38BDF8"
            AgentPhase.ACTING -> "#22C55E"
            AgentPhase.GUIDING -> "#A855F7"
            AgentPhase.AWAITING_APPROVAL -> "#F59E0B"
            AgentPhase.DONE -> "#10B981"
            AgentPhase.ERROR -> "#EF4444"
        }
        statusDot.background = circleDrawable(dotColor)

        stopButton.visibility = if (state.isRunning) View.VISIBLE else View.GONE
        clearButton.visibility = if (state.activeAnnotations.isNotEmpty()) View.VISIBLE else View.GONE

        val pending = state.pendingApproval
        if (pending != null) {
            approvalSection.visibility = View.VISIBLE
            approvalTitle.text = "⚠ ${pending.targetLabel}"
            approvalReason.text = pending.reason
        } else {
            approvalSection.visibility = View.GONE
        }
    }

    private fun refreshMicVisual() {
        if (isVoiceListening) {
            micButton.background = roundedDrawable("#DC2626", "#FCA5A5", 12f)
            val rem = micRemainingSeconds
            micButton.text = if (rem != null) "● ${rem}s" else "●"
        } else {
            micButton.background = roundedDrawable("#1E293B", "#334155", 12f)
            micButton.text = "🎤"
        }
    }

    private fun createChip(
        label: String,
        bgHex: String,
        textHex: String,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedDrawable(bgHex, "#334155", 12f)
            setPadding(dpInt(8), dpInt(5), dpInt(8), dpInt(5))
            setOnClickListener { onClick() }
        }
    }

    private fun chipLp(endMargin: Int = 5) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply {
        marginEnd = dpInt(endMargin)
    }

    private fun roundedDrawable(fillHex: String, strokeHex: String, radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * dp
            setColor(Color.parseColor(fillHex))
            setStroke((1.2f * dp).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    private fun circleDrawable(fillHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
        }
    }

    private fun dpInt(value: Int): Int = (value * dp).toInt()

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Skydive Mobile Floating Bar",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the Skydive floating screen assistant active over apps"
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SkydiveOverlayService::class.java).setAction(ACTION_STOP_SERVICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val dismissStopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, SkydiveOverlayService::class.java).setAction(ACTION_STOP_SERVICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Skydive Mobile Active")
            .setContentText("滑走此通知即自動停止 Skydive 並關閉懸浮列")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(false)
            .setAutoCancel(false)
            .setContentIntent(openIntent)
            .setDeleteIntent(dismissStopIntent)
            .addAction(android.R.drawable.ic_media_pause, "關閉懸浮列", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "skydive_overlay_channel"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_STOP_SERVICE = "com.skydive.mobile.STOP_OVERLAY"
        const val ACTION_STOP_AGENT = "com.skydive.mobile.STOP_AGENT"
        const val ACTION_START_VOICE = "com.skydive.mobile.START_VOICE"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, SkydiveOverlayService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SkydiveOverlayService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            context.startService(intent)
        }
    }
}
