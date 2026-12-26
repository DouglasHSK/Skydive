package com.skydive.mobile.overlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.ceil

class VoiceController(
    private val context: Context,
    private val getLanguageTag: () -> String,
    private val getIdleTimeoutSeconds: () -> Int,
    private val onPartialTranscript: (String) -> Unit,
    private val onFinalTranscript: (String) -> Unit,
    private val onSessionStateChanged: (active: Boolean, remainingSeconds: Int?) -> Unit,
    private val onAutoClosed: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    @Volatile
    var isSessionActive: Boolean = false
        private set

    private var isAgentRunning = false
    private var isUserSpeaking = false
    private var isTtsSpeaking = false
    private var idleBaseElapsedMs = 0L
    private var consecutiveFatalErrors = 0

    private val restartRunnable = Runnable {
        if (isSessionActive && !isTtsSpeaking) {
            startSinglePass()
        }
    }

    private val countdownTicker = object : Runnable {
        override fun run() {
            if (!isSessionActive) return
            val now = SystemClock.elapsedRealtime()
            val timeoutSec = getIdleTimeoutSeconds()

            val remaining = computeRemainingSeconds(
                timeoutSeconds = timeoutSec,
                nowElapsedMs = now,
                idleBaseElapsedMs = idleBaseElapsedMs,
                isPaused = isAgentRunning || isUserSpeaking || isTtsSpeaking
            )

            if (isAgentRunning || isUserSpeaking || isTtsSpeaking) {
                idleBaseElapsedMs = now
            }

            if (remaining != null && remaining <= 0) {
                stopSessionInternal(autoClosed = true)
                return
            }

            onSessionStateChanged(true, remaining)
            mainHandler.postDelayed(this, 500L)
        }
    }

    init {
        tts = TextToSpeech(context) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        mainHandler.post {
                            isTtsSpeaking = true
                            // Pause recognition briefly so Skydive does not transcribe its own TTS
                            destroyRecognizerOnly()
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post { resumeAfterTts() }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post { resumeAfterTts() }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post { resumeAfterTts() }
                    }
                })
            }
        }
    }

    /**
     * Starts a continuous Skydive voice session. It stays armed across multiple commands
     * and only shuts off automatically after [getIdleTimeoutSeconds] of silence once
     * task execution finishes (or stays on until manually stopped if timeout == 0).
     */
    fun startSession() {
        mainHandler.post {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                onError("尚未授予麥克風權限")
                return@post
            }

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onError("此裝置不支援系統語音辨識")
                return@post
            }

            consecutiveFatalErrors = 0
            isSessionActive = true
            isUserSpeaking = false
            idleBaseElapsedMs = SystemClock.elapsedRealtime()

            val timeoutSec = getIdleTimeoutSeconds()
            val initialRemaining = if (timeoutSec > 0 && !isAgentRunning) timeoutSec else null
            onSessionStateChanged(true, initialRemaining)

            mainHandler.removeCallbacks(countdownTicker)
            mainHandler.postDelayed(countdownTicker, 500L)

            if (!isTtsSpeaking) {
                startSinglePass()
            }
        }
    }

    /**
     * Updates whether the Skydive agent is actively executing a task.
     * While running, the idle auto-off timer is paused so live voice steering/stop works.
     * The moment execution finishes, the idle countdown resets to the full configured seconds.
     */
    fun setAgentRunning(running: Boolean) {
        mainHandler.post {
            val wasRunning = isAgentRunning
            isAgentRunning = running
            if (isSessionActive) {
                val now = SystemClock.elapsedRealtime()
                if (running || wasRunning) {
                    // Reset idle base both while running and right when execution finishes
                    idleBaseElapsedMs = now
                }
                val timeoutSec = getIdleTimeoutSeconds()
                val rem = computeRemainingSeconds(
                    timeoutSeconds = timeoutSec,
                    nowElapsedMs = now,
                    idleBaseElapsedMs = idleBaseElapsedMs,
                    isPaused = isAgentRunning || isUserSpeaking || isTtsSpeaking
                )
                onSessionStateChanged(true, rem)
            }
        }
    }

    fun stopListening() {
        mainHandler.post { stopSessionInternal(autoClosed = false) }
    }

    private fun resumeAfterTts() {
        isTtsSpeaking = false
        if (isSessionActive) {
            idleBaseElapsedMs = SystemClock.elapsedRealtime()
            scheduleNextPass(250L)
        }
    }

    private fun startSinglePass() {
        if (!isSessionActive || isTtsSpeaking) return

        destroyRecognizerOnly()

        val recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: Exception) {
            stopSessionInternal(autoClosed = false)
            onError(e.message ?: "無法啟動語音辨識")
            return
        }
        speechRecognizer = recognizer

        val languageTag = getLanguageTag()
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                consecutiveFatalErrors = 0
            }

            override fun onBeginningOfSpeech() {
                isUserSpeaking = true
                idleBaseElapsedMs = SystemClock.elapsedRealtime()
            }

            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                isUserSpeaking = false
                idleBaseElapsedMs = SystemClock.elapsedRealtime()
            }

            override fun onError(error: Int) {
                isUserSpeaking = false
                if (!isSessionActive) return

                val now = SystemClock.elapsedRealtime()
                val timeoutSec = getIdleTimeoutSeconds()
                val remaining = computeRemainingSeconds(
                    timeoutSeconds = timeoutSec,
                    nowElapsedMs = now,
                    idleBaseElapsedMs = idleBaseElapsedMs,
                    isPaused = isAgentRunning || isTtsSpeaking
                )
                if (remaining != null && remaining <= 0) {
                    stopSessionInternal(autoClosed = true)
                    return
                }

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    SpeechRecognizer.ERROR_CLIENT -> {
                        // Normal silence window ended — seamlessly re-arm recognizer
                        scheduleNextPass(260L)
                    }

                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        scheduleNextPass(600L)
                    }

                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        stopSessionInternal(autoClosed = false)
                        onError("缺少麥克風權限")
                    }

                    else -> {
                        consecutiveFatalErrors++
                        if (consecutiveFatalErrors <= 2) {
                            scheduleNextPass(700L)
                        } else {
                            stopSessionInternal(autoClosed = false)
                            onError("語音辨識中斷 ($error)")
                        }
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                isUserSpeaking = false
                if (!isSessionActive) return

                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim()
                if (!best.isNullOrEmpty()) {
                    idleBaseElapsedMs = SystemClock.elapsedRealtime()
                    consecutiveFatalErrors = 0
                    onFinalTranscript(best)
                }

                // Keep mic armed after executing a command!
                if (isSessionActive && !isTtsSpeaking) {
                    scheduleNextPass(380L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partial = matches?.firstOrNull()?.trim()
                if (!partial.isNullOrEmpty()) {
                    idleBaseElapsedMs = SystemClock.elapsedRealtime()
                    onPartialTranscript(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        }

        try {
            recognizer.startListening(intent)
        } catch (e: Exception) {
            consecutiveFatalErrors++
            if (consecutiveFatalErrors <= 2 && isSessionActive) {
                scheduleNextPass(600L)
            } else {
                stopSessionInternal(autoClosed = false)
                onError(e.message ?: "啟動語音失敗")
            }
        }
    }

    private fun scheduleNextPass(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (isSessionActive && !isTtsSpeaking) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun destroyRecognizerOnly() {
        mainHandler.removeCallbacks(restartRunnable)
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun stopSessionInternal(autoClosed: Boolean) {
        val wasActive = isSessionActive
        isSessionActive = false
        isUserSpeaking = false
        mainHandler.removeCallbacks(countdownTicker)
        destroyRecognizerOnly()
        onSessionStateChanged(false, null)
        if (wasActive && autoClosed) {
            onAutoClosed()
        }
    }

    fun speak(text: String, languageTag: String) {
        if (!ttsReady || text.isBlank()) return
        mainHandler.post {
            runCatching {
                tts?.language = Locale.forLanguageTag(languageTag)
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "skydive_tts")
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            runCatching { tts?.stop() }
            if (isTtsSpeaking) {
                resumeAfterTts()
            }
        }
    }

    fun release() {
        mainHandler.post {
            stopSessionInternal(autoClosed = false)
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
        }
    }

    companion object {
        /**
         * Pure helper for computing remaining idle seconds before auto-closing the mic.
         * Returns null when auto-off is disabled (timeoutSeconds <= 0) or paused (agent executing / speaking).
         */
        fun computeRemainingSeconds(
            timeoutSeconds: Int,
            nowElapsedMs: Long,
            idleBaseElapsedMs: Long,
            isPaused: Boolean
        ): Int? {
            if (timeoutSeconds <= 0 || isPaused) return null
            val elapsedMs = (nowElapsedMs - idleBaseElapsedMs).coerceAtLeast(0L)
            val remainingMs = (timeoutSeconds * 1000L) - elapsedMs
            if (remainingMs <= 0L) return 0
            return ceil(remainingMs / 1000.0).toInt()
        }
    }
}
