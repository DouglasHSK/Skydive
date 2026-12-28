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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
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
import com.skydive.mobile.typless.TyplessEvent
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

    // Floating Animated Waveform Orb + Non-blocking Toast Bubble (UR FR-09)
    private lateinit var orbView: FloatingOrbView
    private lateinit var orbParams: WindowManager.LayoutParams
    private lateinit var toastView: TextView
    private lateinit var toastParams: WindowManager.LayoutParams

    // Expanded Command Bar
    private lateinit var panelRoot: LinearLayout
    private lateinit var panelParams: WindowManager.LayoutParams
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var usageMeterText: TextView
    private lateinit var modeBadge: TextView
    private lateinit var micButton: TextView
    private lateinit var typlessButton: TextView
    private lateinit var ttsButton: TextView
    private lateinit var stopButton: TextView
    private lateinit var clearButton: TextView
    private lateinit var expandButton: TextView
    private lateinit var collapseButton: TextView

    private lateinit var inputSection: LinearLayout
    private lateinit var commandInput: EditText
    private lateinit var sendButton: TextView

    private lateinit var approvalSection: LinearLayout
    private lateinit var approvalTitle: TextView
    private lateinit var approvalReason: TextView
    private lateinit var approveBtn: TextView
    private lateinit var rejectBtn: TextView

    private lateinit var voiceController: VoiceController

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var isCollapsedToOrb = false
    private var isInputExpanded = false
    private var isVoiceActive = false
    private var activeVoiceMode = VoiceSessionMode.SKYDIVE
    private var isUserSpeaking = false
    private var isTtsSpeaking = false
    private var isTyplessProcessing = false
    private var micRemainingSeconds: Int? = null
    private var attachedAppShort: String = ""

    private val hideToastRunnable = Runnable {
        toastView.visibility = View.GONE
    }

    private val autoCollapseRunnable = Runnable {
        val settings = SkydiveApp.instance.settingsStore.settings.value
        val state = SkydiveApp.instance.agentEngine.uiState.value
        if (!isCollapsedToOrb &&
            settings.orbAutoCollapseEnabled &&
            !isInputExpanded &&
            state.pendingApproval == null &&
            !state.isRunning
        ) {
            setCollapsedToOrb(true)
        }
    }

    private val dp get() = resources.displayMetrics.density
    private val screenW get() = resources.displayMetrics.widthPixels
    private val screenH get() = resources.displayMetrics.heightPixels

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
            getTtsRatePercent = { SkydiveApp.instance.settingsStore.settings.value.ttsRatePercent },
            getTtsVoiceName = { SkydiveApp.instance.settingsStore.settings.value.ttsVoiceName },
            onPartialTranscript = { mode, partial ->
                val prefix = if (mode == VoiceSessionMode.TYPLESS) "✍ " else "🎤 "
                statusText.text = "$prefix$partial"
                showOrbToast("$prefix$partial", durationMs = 2600L)
                if (isInputExpanded && mode == VoiceSessionMode.SKYDIVE) {
                    commandInput.setText(partial)
                    commandInput.setSelection(partial.length)
                }
            },
            onFinalTranscript = { mode, transcript ->
                commandInput.setText("")
                if (isInputExpanded) setInputExpanded(false)
                if (mode == VoiceSessionMode.TYPLESS) {
                    if (SkydiveApp.instance.settingsStore.settings.value.orbCollapseOnExecute) {
                        setCollapsedToOrb(true)
                    }
                    serviceScope.launch {
                        SkydiveApp.instance.typlessEngine.processTranscript(transcript, insertIntoScreen = true)
                    }
                } else {
                    if (SkydiveApp.instance.settingsStore.settings.value.orbCollapseOnExecute) {
                        setCollapsedToOrb(true)
                    }
                    SkydiveApp.instance.agentEngine.startGoal(transcript)
                }
            },
            onSessionStateChanged = { active, mode, remaining ->
                isVoiceActive = active
                activeVoiceMode = mode
                micRemainingSeconds = remaining
                refreshMicAndOrbVisuals()
            },
            onSpeechActivityChanged = { speaking ->
                isUserSpeaking = speaking
                refreshMicAndOrbVisuals()
            },
            onAudioLevel = { level ->
                orbView.updateAudioLevel(level)
            },
            onTtsSpeakingChanged = { speaking ->
                isTtsSpeaking = speaking
                refreshMicAndOrbVisuals()
            },
            onAutoClosed = {
                val state = SkydiveApp.instance.agentEngine.uiState.value
                if (!state.isRunning) {
                    statusText.text = "🎤 無輸入已自動關閉"
                    showOrbToast("🎤 無輸入已自動關閉", durationMs = 2200L)
                }
            },
            onError = { err ->
                statusText.text = err
                showOrbToast("⚠ $err", durationMs = 3000L)
            }
        )

        setupAnnotationCanvas()
        setupFloatingOrbAndToast()
        setupFloatingPanel()
        observeEngines()
        resetAutoCollapseTimer()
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
                voiceController.stopListening()
                voiceController.stopSpeaking()
                SkydiveApp.instance.agentEngine.stop()
            }
            ACTION_START_VOICE -> {
                startVoiceWithOptionalCollapse(VoiceSessionMode.SKYDIVE)
            }
            ACTION_START_TYPLESS -> {
                startVoiceWithOptionalCollapse(VoiceSessionMode.TYPLESS)
            }
            ACTION_TEST_TTS -> {
                val settings = SkydiveApp.instance.settingsStore.settings.value
                voiceController.speak("你好，我係 Skydive 廣東話語音助手，已經準備好幫你操作手機！", settings.voiceLanguage)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        mainHandler.removeCallbacks(hideToastRunnable)
        mainHandler.removeCallbacks(autoCollapseRunnable)
        CursorAnimatorBridge.attach(null)
        voiceController.release()
        serviceScope.cancel()
        runCatching { windowManager.removeView(panelRoot) }
        runCatching { windowManager.removeView(orbView) }
        runCatching { windowManager.removeView(toastView) }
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

    private fun setupFloatingOrbAndToast() {
        val orbSizePx = dpInt(58)
        orbView = FloatingOrbView(this).apply {
            visibility = View.GONE
        }
        orbParams = WindowManager.LayoutParams(
            orbSizePx,
            orbSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpInt(14)
            y = (screenH * 0.28f).toInt()
        }

        attachOrbGestures()
        windowManager.addView(orbView, orbParams)

        // Non-touchable floating toast bubble anchored beside the orb (UR FR-09)
        toastView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = roundedDrawable("#EE0F172A", "#6638BDF8", 16f)
            setPadding(dpInt(12), dpInt(8), dpInt(12), dpInt(8))
            maxWidth = (screenW * 0.64f).toInt().coerceAtMost(dpInt(270))
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            elevation = 10f * dp
            visibility = View.GONE
        }
        toastParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = orbParams.x + orbSizePx + dpInt(8)
            y = orbParams.y + dpInt(6)
        }
        windowManager.addView(toastView, toastParams)
    }

    private fun attachOrbGestures() {
        var initX = 0
        var initY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false
        var longPressed = false
        var lastTapTime = 0L

        val longPressRunnable = Runnable {
            if (!moved) {
                longPressed = true
                orbView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                toggleVoiceMode(VoiceSessionMode.TYPLESS)
            }
        }
        val singleTapRunnable = Runnable {
            // Single Tap: toggle SkyDive Voice (or stop active task/voice)
            val state = SkydiveApp.instance.agentEngine.uiState.value
            if (state.isRunning) {
                voiceController.stopListening()
                voiceController.stopSpeaking()
                SkydiveApp.instance.agentEngine.stop()
            } else {
                toggleVoiceMode(VoiceSessionMode.SKYDIVE)
            }
        }

        orbView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = orbParams.x
                    initY = orbParams.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    longPressed = false
                    mainHandler.postDelayed(longPressRunnable, 460L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > dpInt(6) || abs(dy) > dpInt(6)) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    orbParams.x = (initX + dx).coerceIn(0, (screenW - orbParams.width).coerceAtLeast(0))
                    orbParams.y = (initY + dy).coerceIn(dpInt(24), (screenH - orbParams.height - dpInt(24)).coerceAtLeast(dpInt(24)))
                    windowManager.updateViewLayout(orbView, orbParams)
                    repositionToastBesideOrb()
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (!moved && !longPressed && event.action == MotionEvent.ACTION_UP) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 280L) {
                            // Double Tap: expand full SkyDive Command Bar
                            mainHandler.removeCallbacks(singleTapRunnable)
                            lastTapTime = 0L
                            setCollapsedToOrb(false)
                        } else {
                            lastTapTime = now
                            mainHandler.postDelayed(singleTapRunnable, 270L)
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun repositionToastBesideOrb() {
        val orbSize = orbParams.width
        val isLeftHalf = (orbParams.x + orbSize / 2) < (screenW / 2)
        if (isLeftHalf) {
            toastParams.gravity = Gravity.TOP or Gravity.START
            toastParams.x = (orbParams.x + orbSize + dpInt(8)).coerceAtMost(screenW - dpInt(80))
        } else {
            toastParams.gravity = Gravity.TOP or Gravity.END
            toastParams.x = (screenW - orbParams.x + dpInt(8)).coerceAtLeast(dpInt(8))
        }
        toastParams.y = (orbParams.y + dpInt(6)).coerceIn(dpInt(32), (screenH - dpInt(90)).coerceAtLeast(dpInt(32)))
        runCatching { windowManager.updateViewLayout(toastView, toastParams) }
    }

    private fun showOrbToast(text: String, durationMs: Long = 3400L) {
        if (!isCollapsedToOrb) return
        mainHandler.post {
            mainHandler.removeCallbacks(hideToastRunnable)
            toastView.text = text.take(140)
            toastView.visibility = View.VISIBLE
            repositionToastBesideOrb()
            mainHandler.postDelayed(hideToastRunnable, durationMs)
        }
    }

    private fun setCollapsedToOrb(collapsed: Boolean) {
        if (isCollapsedToOrb == collapsed) return
        isCollapsedToOrb = collapsed
        if (collapsed) {
            if (isInputExpanded) setInputExpanded(false)
            panelRoot.visibility = View.GONE
            orbView.visibility = View.VISIBLE
            mainHandler.removeCallbacks(autoCollapseRunnable)
            refreshMicAndOrbVisuals()
        } else {
            toastView.visibility = View.GONE
            orbView.visibility = View.GONE
            panelRoot.visibility = View.VISIBLE
            resetAutoCollapseTimer()
        }
    }

    private fun resetAutoCollapseTimer() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        val settings = SkydiveApp.instance.settingsStore.settings.value
        if (!isCollapsedToOrb && settings.orbAutoCollapseEnabled) {
            mainHandler.postDelayed(autoCollapseRunnable, settings.orbAutoCollapseSeconds * 1000L)
        }
    }

    private fun setupFloatingPanel() {
        panelRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable("#EA0B1224", "#4D38BDF8", 22f)
            setPadding(dpInt(10), dpInt(8), dpInt(10), dpInt(8))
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
        topBar.addView(statusDot, LinearLayout.LayoutParams(dpInt(9), dpInt(9)).apply {
            marginEnd = dpInt(6)
        })

        statusText = TextView(this).apply {
            text = "Skydive ready"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topBar.addView(statusText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpInt(5)
        })

        // Cycle ACT -> GUIDE -> ASK (UR FR-03)
        modeBadge = createChip("ACT", "#12304A", "#7DD3FC") {
            resetAutoCollapseTimer()
            val store = SkydiveApp.instance.settingsStore
            val next = when (store.settings.value.operatingMode) {
                OperatingMode.ACT -> OperatingMode.GUIDE
                OperatingMode.GUIDE -> OperatingMode.ASK
                OperatingMode.ASK -> OperatingMode.ACT
            }
            store.update { it.copy(operatingMode = next) }
        }
        topBar.addView(modeBadge, chipLp())

        micButton = createChip("🎤", "#1E293B", "#F8FAFC") {
            toggleVoiceMode(VoiceSessionMode.SKYDIVE)
        }
        topBar.addView(micButton, chipLp())

        typlessButton = createChip("✍", "#1E293B", "#6EE7B7") {
            toggleVoiceMode(VoiceSessionMode.TYPLESS)
        }
        topBar.addView(typlessButton, chipLp())

        ttsButton = createChip("🔇", "#1E293B", "#94A3B8") {
            resetAutoCollapseTimer()
            val store = SkydiveApp.instance.settingsStore
            val nextSpeak = !store.settings.value.speakReplies
            store.update { it.copy(speakReplies = nextSpeak) }
            if (!nextSpeak) {
                voiceController.stopSpeaking()
            }
        }
        topBar.addView(ttsButton, chipLp())

        clearButton = createChip("Clear", "#1E293B", "#FDE68A") {
            resetAutoCollapseTimer()
            SkydiveApp.instance.agentEngine.clearAnnotations()
        }.apply { visibility = View.GONE }
        topBar.addView(clearButton, chipLp())

        stopButton = createChip("STOP", "#991B1B", "#FFFFFF") {
            voiceController.stopListening()
            voiceController.stopSpeaking()
            SkydiveApp.instance.agentEngine.stop()
        }.apply { visibility = View.GONE }
        topBar.addView(stopButton, chipLp())

        expandButton = createChip("⌨", "#1E293B", "#E2E8F0") {
            setInputExpanded(!isInputExpanded)
        }
        topBar.addView(expandButton, chipLp())

        collapseButton = createChip("●", "#172036", "#94A3B8") {
            setCollapsedToOrb(true)
        }
        topBar.addView(collapseButton, chipLp(endMargin = 0))

        panelRoot.addView(topBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        usageMeterText = TextView(this).apply {
            setTextColor(Color.parseColor("#7DD3FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dpInt(14), dpInt(3), dpInt(4), 0)
            visibility = View.GONE
        }
        panelRoot.addView(usageMeterText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // Expandable text command row (stays enabled during execution for mid-task steering!)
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

        attachDragHandler(statusText)

        val panelWidth = (screenW * 0.94f).toInt().coerceAtMost(dpInt(430))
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
            y = dpInt(40)
        }

        windowManager.addView(panelRoot, panelParams)
    }

    private fun toggleVoiceMode(targetMode: VoiceSessionMode) {
        if (isVoiceActive && activeVoiceMode == targetMode) {
            voiceController.stopListening()
            showOrbToast("🎤 已停止收音", durationMs = 1500L)
        } else {
            startVoiceWithOptionalCollapse(targetMode)
        }
    }

    private fun startVoiceWithOptionalCollapse(mode: VoiceSessionMode) {
        val settings = SkydiveApp.instance.settingsStore.settings.value
        if (settings.orbCollapseOnExecute) {
            setCollapsedToOrb(true)
        }
        voiceController.startSession(mode)
        val prompt = if (mode == VoiceSessionMode.TYPLESS) {
            "✍ Typless 語音打字聆聽中…"
        } else {
            "🎤 SkyDive 聆聽中，請說話…"
        }
        showOrbToast(prompt, durationMs = 2400L)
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
                        setInputExpanded(!isInputExpanded)
                    } else {
                        resetAutoCollapseTimer()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun setInputExpanded(expanded: Boolean) {
        isInputExpanded = expanded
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
            mainHandler.removeCallbacks(autoCollapseRunnable)
            commandInput.requestFocus()
            commandInput.postDelayed({
                imm.showSoftInput(commandInput, InputMethodManager.SHOW_IMPLICIT)
            }, 120L)
        } else {
            imm.hideSoftInputFromWindow(commandInput.windowToken, 0)
            resetAutoCollapseTimer()
        }
    }

    private fun submitTypedCommand() {
        val text = commandInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        commandInput.setText("")
        setInputExpanded(false)
        if (SkydiveApp.instance.settingsStore.settings.value.orbCollapseOnExecute) {
            setCollapsedToOrb(true)
        }
        SkydiveApp.instance.agentEngine.startGoal(text)
    }

    private fun observeEngines() {
        serviceScope.launch {
            SkydiveApp.instance.agentEngine.uiState.collect { state ->
                renderAgentState(state)
            }
        }

        serviceScope.launch {
            SkydiveApp.instance.typlessEngine.state.collect { tState ->
                isTyplessProcessing = tState.isProcessing
                refreshMicAndOrbVisuals()
            }
        }

        serviceScope.launch {
            SkydiveApp.instance.settingsStore.settings.collect { settings ->
                when (settings.operatingMode) {
                    OperatingMode.GUIDE -> {
                        modeBadge.text = "GUIDE"
                        modeBadge.background = roundedDrawable("#3B2563", "#C084FC", 12f)
                        modeBadge.setTextColor(Color.parseColor("#E9D5FF"))
                    }
                    OperatingMode.ASK -> {
                        modeBadge.text = "ASK"
                        modeBadge.background = roundedDrawable("#0F3B36", "#10B981", 12f)
                        modeBadge.setTextColor(Color.parseColor("#6EE7B7"))
                    }
                    OperatingMode.ACT -> {
                        modeBadge.text = "ACT"
                        modeBadge.background = roundedDrawable("#12304A", "#38BDF8", 12f)
                        modeBadge.setTextColor(Color.parseColor("#7DD3FC"))
                    }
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
                renderUsageStrip(u.sessionCalls, u.todayCalls, u.sessionTotalTokens, u.sessionCostUsd, u.todayTotalTokens, u.todayCostUsd)
            }
        }

        serviceScope.launch {
            SkydiveApp.instance.agentEngine.events.collect { event ->
                when (event) {
                    is AgentEvent.ShowAnnotations -> annotationView.setAnnotations(event.annotations)
                    AgentEvent.ClearAnnotations -> annotationView.clearAnnotations()
                    is AgentEvent.Toast -> showOrbToast(event.text, durationMs = 3600L)
                    is AgentEvent.Speak -> {
                        val lang = SkydiveApp.instance.settingsStore.settings.value.voiceLanguage
                        voiceController.speak(event.text, lang)
                    }
                }
            }
        }

        serviceScope.launch {
            SkydiveApp.instance.typlessEngine.events.collect { event ->
                when (event) {
                    is TyplessEvent.Toast -> showOrbToast(event.message, durationMs = 3400L)
                    is TyplessEvent.Speak -> {
                        val lang = SkydiveApp.instance.settingsStore.settings.value.voiceLanguage
                        voiceController.speak(event.text, lang)
                    }
                }
            }
        }
    }

    private fun renderUsageStrip(
        sessionCalls: Int,
        todayCalls: Int,
        sessionTokens: Long,
        sessionCostUsd: Double,
        todayTokens: Long,
        todayCostUsd: Double
    ) {
        if (sessionCalls == 0 && todayCalls == 0 && attachedAppShort.isBlank()) {
            usageMeterText.visibility = View.GONE
            return
        }
        usageMeterText.visibility = View.VISIBLE
        val appTag = if (attachedAppShort.isNotBlank()) "🟢 $attachedAppShort  ·  " else ""
        val sessionStr = "今次 ${ModelPricingCatalog.formatTokens(sessionTokens)}t ${ModelPricingCatalog.formatUsd(sessionCostUsd)}"
        val todayStr = "今日 ${ModelPricingCatalog.formatTokens(todayTokens)}t ${ModelPricingCatalog.formatHkd(todayCostUsd)}"
        usageMeterText.text = "$appTag$sessionStr | $todayStr"
    }

    private fun renderAgentState(state: AgentUiState) {
        voiceController.setAgentRunning(state.isRunning)
        statusText.text = state.statusLine
        attachedAppShort = state.attachedAppName

        // Mid-task steering button label (UR FR-03)
        sendButton.text = if (state.isRunning) "↪ 插話" else "Go"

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
            // Auto-expand from Orb when user approval is needed so they can tap Approve/Cancel immediately
            if (isCollapsedToOrb) setCollapsedToOrb(false)
            approvalSection.visibility = View.VISIBLE
            approvalTitle.text = "⚠ ${pending.targetLabel}"
            approvalReason.text = pending.reason
        } else {
            approvalSection.visibility = View.GONE
            if (!state.isRunning && !isCollapsedToOrb) {
                resetAutoCollapseTimer()
            }
        }

        val u = SkydiveApp.instance.usageTracker.summary.value
        renderUsageStrip(u.sessionCalls, u.todayCalls, u.sessionTotalTokens, u.sessionCostUsd, u.todayTotalTokens, u.todayCostUsd)
        refreshMicAndOrbVisuals()
    }

    private fun refreshMicAndOrbVisuals() {
        val agentRunning = SkydiveApp.instance.agentEngine.uiState.value.isRunning

        // Bar mic / Typless chip visuals
        if (isVoiceActive && activeVoiceMode == VoiceSessionMode.SKYDIVE) {
            micButton.background = roundedDrawable("#DC2626", "#FCA5A5", 12f)
            val rem = micRemainingSeconds
            micButton.text = if (rem != null) "● ${rem}s" else "●"
        } else {
            micButton.background = roundedDrawable("#1E293B", "#334155", 12f)
            micButton.text = "🎤"
        }

        if (isVoiceActive && activeVoiceMode == VoiceSessionMode.TYPLESS) {
            typlessButton.background = roundedDrawable("#059669", "#6EE7B7", 12f)
            val rem = micRemainingSeconds
            typlessButton.text = if (rem != null) "✍ ${rem}s" else "✍"
            typlessButton.setTextColor(Color.WHITE)
        } else {
            typlessButton.background = roundedDrawable("#1E293B", "#334155", 12f)
            typlessButton.text = "✍"
            typlessButton.setTextColor(Color.parseColor("#6EE7B7"))
        }

        // Dual-contrast 5-state Floating Orb visual (UR FR-09)
        val orbState = when {
            isTtsSpeaking -> OrbVisualState.SPEAKING
            agentRunning || isTyplessProcessing -> OrbVisualState.WORKING
            isVoiceActive && activeVoiceMode == VoiceSessionMode.TYPLESS -> OrbVisualState.TYPLESS_LISTEN
            isVoiceActive && isUserSpeaking -> OrbVisualState.SKYDIVE_SPEAKING
            isVoiceActive -> OrbVisualState.SKYDIVE_LISTEN
            else -> OrbVisualState.IDLE
        }
        val orbCountdown = if (isVoiceActive && !agentRunning && !isTyplessProcessing && !isTtsSpeaking) {
            micRemainingSeconds
        } else {
            null
        }
        orbView.setState(orbState, orbCountdown)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedDrawable(bgHex, "#334155", 12f)
            setPadding(dpInt(7), dpInt(5), dpInt(7), dpInt(5))
            setOnClickListener { onClick() }
        }
    }

    private fun chipLp(endMargin: Int = 4) = LinearLayout.LayoutParams(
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
        val typlessIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, SkydiveOverlayService::class.java).setAction(ACTION_START_TYPLESS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Skydive & Typless Active")
            .setContentText("滑走此通知自動關閉；點圓球說話、長按 ✍ 語音打字")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(false)
            .setAutoCancel(false)
            .setContentIntent(openIntent)
            .setDeleteIntent(dismissStopIntent)
            .addAction(android.R.drawable.ic_btn_speak_now, "✍ Typless", typlessIntent)
            .addAction(android.R.drawable.ic_media_pause, "關閉懸浮", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "skydive_overlay_channel"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_STOP_SERVICE = "com.skydive.mobile.STOP_OVERLAY"
        const val ACTION_STOP_AGENT = "com.skydive.mobile.STOP_AGENT"
        const val ACTION_START_VOICE = "com.skydive.mobile.START_VOICE"
        const val ACTION_START_TYPLESS = "com.skydive.mobile.START_TYPLESS"
        const val ACTION_TEST_TTS = "com.skydive.mobile.TEST_TTS"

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

        fun startTypless(context: Context) {
            val intent = Intent(context, SkydiveOverlayService::class.java).apply {
                action = ACTION_START_TYPLESS
            }
            context.startForegroundService(intent)
        }

        fun testTts(context: Context) {
            val intent = Intent(context, SkydiveOverlayService::class.java).apply {
                action = ACTION_TEST_TTS
            }
            context.startForegroundService(intent)
        }
    }
}
